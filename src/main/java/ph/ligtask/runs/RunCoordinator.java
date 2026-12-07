package ph.ligtask.runs;

import com.fasterxml.jackson.databind.*;
import ph.ligtask.*;
import ph.ligtask.llm.*;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.client.RestClientResponseException;
import jakarta.annotation.*;
import javax.sql.DataSource;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Service
public class RunCoordinator {
    public record Start(UUID clientToken,List<String> models,int promptLimit,String instanceId,int maxTokens,boolean acknowledgeCosts) {}
    public record Retry(UUID clientToken,boolean acknowledgeCosts,boolean acknowledgeUncertain) {}
    private final DatasetStore datasets;private final RunStore runs;private final LigtaskPromptBuilderService builder;
    private final LigtaskEvaluationService evaluation;private final LlmProviderService providers;private final ObjectMapper json;
    private final DataSource dataSource;private final boolean enabled;private final long interval;
    private final int parallelism,perModel,perProvider;
    private Connection lock;private ExecutorService worker;
    private static final long CLAUDE_INTERVAL_NANOS=TimeUnit.MILLISECONDS.toNanos(3500);
    // One orchestrator owns this deadline; retain it between consecutive runs.
    private long nextClaudeDispatchNanos;
    private boolean claudeCooldownSet;
    protected long monotonicNow(){return System.nanoTime();}
    private boolean claudeReady(String key){
        return !"claude-sonnet-4-5".equals(key)||!claudeCooldownSet||monotonicNow()-nextClaudeDispatchNanos>=0;
    }
    protected void awaitDispatchSlot() throws InterruptedException {Thread.sleep(50);}

    /** Sequential constructor retained for small embedded/test coordinators. */
    public RunCoordinator(DatasetStore datasets,RunStore runs,LigtaskPromptBuilderService builder,LigtaskEvaluationService evaluation,
        LlmProviderService providers,ObjectMapper json,DataSource dataSource,boolean enabled,long interval){
        this(datasets,runs,builder,evaluation,providers,json,dataSource,enabled,interval,1,1,1);
    }
    @org.springframework.beans.factory.annotation.Autowired
    public RunCoordinator(DatasetStore datasets,RunStore runs,LigtaskPromptBuilderService builder,LigtaskEvaluationService evaluation,
        LlmProviderService providers,ObjectMapper json,DataSource dataSource,
        @Value("${ligtask.runs.worker-enabled:true}") boolean enabled,@Value("${ligtask.runs.interval-ms:1500}") long interval,
        @Value("${ligtask.runs.parallelism:4}") int parallelism,
        @Value("${ligtask.runs.per-model:2}") int perModel,@Value("${ligtask.runs.per-provider:2}") int perProvider){
        this.datasets=datasets;this.runs=runs;this.builder=builder;this.evaluation=evaluation;this.providers=providers;this.json=json;this.dataSource=dataSource;this.enabled=enabled;this.interval=Math.max(1000,interval);
        this.parallelism=Math.clamp(parallelism,1,8);
        this.perModel=Math.clamp(perModel,1,this.parallelism);this.perProvider=Math.clamp(perProvider,1,this.parallelism);
    }
    public Map<String,Object> executionPolicy(){
        return Map.of("parallelism",parallelism,"perModel",perModel,"perProvider",perProvider,"dispatchIntervalMs",interval,"claudeMinIntervalMs",3500);
    }
    @PostConstruct public void initialize() throws Exception {
        if(!enabled)return;
        // Session-level lock prevents a second process recovering a live worker's attempts.
        lock=dataSource.getConnection();
        try(var statement=lock.createStatement();var result=statement.executeQuery("select pg_try_advisory_lock(7264019051)")){
            result.next();if(!result.getBoolean(1)){lock.close();lock=null;throw new IllegalStateException("Another evaluation worker is already running.");}
        }
        runs.recover();
        worker=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"ligtask-run-worker");t.setDaemon(true);return t;});
    }
    @PreDestroy public void close() throws Exception {
        boolean drained=true;
        if(worker!=null){worker.shutdownNow();drained=worker.awaitTermination(150,TimeUnit.SECONDS);}
        // Keep the recovery lock while requests are still running. If shutdown
        // exceeds the HTTP timeout, process exit releases the connection lock.
        if(lock!=null&&drained){try(var s=lock.createStatement()){s.execute("select pg_advisory_unlock(7264019051)");}finally{lock.close();}}
    }
    public Map<String,Boolean> availability(){var map=new LinkedHashMap<String,Boolean>();for(var model:providers.getAvailableModels())map.put(model.key(),providers.configured(model.key()));return map;}
    public Map<String,Object> retryPlan(UUID dataset,UUID source){
        var run=runs.run(dataset,source);
        if (((JsonNode) run.get("settings")).path("imported").asBoolean(false))
            throw bad("Imported CSV results cannot be retried because original request settings and input snapshots are unavailable. Start a new evaluation run instead.");
        if(RunStore.isActive(run.get("status")))throw new ResponseStatusException(HttpStatus.CONFLICT,"Wait for the run to finish before retrying.");
        var items=runs.items(source);
        int max=((JsonNode)run.get("settings")).path("maxTokens").asInt();
        long preserved=0,uncertain=0;
        for(var item:items){
            boolean keep="VALID".equals(item.get("status"));
            if(!keep){
                String key=item.get("model_key").toString(),model=item.get("model_id").toString();
                String profile=LigtaskOutputContract.usesNativeLlamaChat(model)?HuggingFaceClient.LLAMA_CHAT_PROFILE:"";
                keep=runs.reusableValid(dataset,(UUID)item.get("prompt_id"),key,model,
                    ((JsonNode)item.get("input_snapshot")).path("promptSha256").asText(),max,profile).isPresent();
            }
            if(keep)preserved++;
            else if("UNCERTAIN".equals(item.get("status"))||"IN_FLIGHT".equals(item.get("status")))uncertain++;
        }
        return Map.of("sourceRun",source,"total",items.size(),"preserved",preserved,"requests",items.size()-preserved,"uncertain",uncertain);
    }
    public UUID retry(UUID dataset,UUID source,Retry request){
        if(request==null||request.clientToken()==null||!request.acknowledgeCosts())throw bad("Confirm that retrying may incur provider charges.");
        String planHash=hash(dataset+"|retry|"+source+"|"+LigtaskOutputContract.VERSION);
        var prior=runs.byToken(request.clientToken());
        if(prior.isPresent()){
            if(!dataset.equals(prior.get().get("dataset_id"))||!planHash.equals(prior.get().get("plan_hash")))throw new ResponseStatusException(HttpStatus.CONFLICT,"Retry token belongs to another plan.");
            return (UUID)prior.get().get("id");
        }
        var plan=retryPlan(dataset,source);
        if(((Number)plan.get("requests")).longValue()==0)throw bad("This run has no failed or unfinished requests to retry.");
        if(((Number)plan.get("uncertain")).longValue()>0&&!request.acknowledgeUncertain())throw bad("Acknowledge that uncertain requests may already have been processed and charged.");
        if(datasets.dataset(dataset).get("archived_at")!=null)throw bad("Restore this dataset before retrying.");
        var original=runs.run(dataset,source);var settings=(JsonNode)original.get("settings");
        int max=settings.path("maxTokens").asInt();
        if(max<64||max>4096||settings.path("temperature").asDouble()!=0)throw bad("Unsupported original run settings.");
        var items=new ArrayList<Map<String,Object>>();
        for(var item:runs.items(source)){
            var copy=new LinkedHashMap<String,Object>(item);
            if(!"VALID".equals(item.get("status"))){
                String key=item.get("model_key").toString();
                var model=providers.getAvailableModels().stream().filter(m->m.key().equals(key)).findFirst();
                if(model.isPresent()&&model.get().modelId().equals(item.get("model_id"))){
                    JsonNode snapshot=(JsonNode)item.get("input_snapshot");
                    String profile=LigtaskOutputContract.usesNativeLlamaChat(model.get().modelId())?HuggingFaceClient.LLAMA_CHAT_PROFILE:"";
                    var saved=runs.reusableValid(dataset,(UUID)item.get("prompt_id"),key,model.get().modelId(),snapshot.path("promptSha256").asText(),max,profile);
                    if(saved.isPresent()){
                        copy.put("reuse_response_id",saved.get().get("id"));items.add(copy);continue;
                    }
                }
            }
            if("VALID".equals(item.get("status"))){
                if(item.get("response_id")==null)throw bad("A saved valid response is missing; retry cannot preserve it.");
                copy.put("reuse_response_id",item.get("response_id"));
            }else{
                String key=item.get("model_key").toString();
                var configured=providers.getAvailableModels().stream().filter(m->m.key().equals(key)).findFirst()
                    .orElseThrow(()->bad("This saved run uses a retired model ("+key+"). Its responses are retained; start a new run with an active model."));
                if(!providers.configured(key))throw bad("API key is not configured for "+key+".");
                if(!configured.modelId().equals(item.get("model_id")))throw bad("The configured model changed. Start a new run instead of retrying this snapshot.");
                if(LigtaskOutputContract.usesNativeLlamaChat(configured.modelId())
                    && !HuggingFaceClient.LLAMA_CHAT_PROFILE.equals(settings.path("requestProfiles").path(key).asText()))
                    throw bad("The model chat format changed. Start a new run instead of retrying the old request.");
                try{
                    var input=json.treeToValue((JsonNode)item.get("input_snapshot"),PreparedEvaluationInput.class);
                    if(!LigtaskOutputContract.VERSION.equals(input.contractVersion())||!hash(input.prompt()).equals(input.promptSha256()))throw bad("The original prompt contract changed or its checksum is invalid. Start a new run instead.");
                }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw bad("The original input snapshot cannot be read.");}
                copy.put("fingerprint",hash(item.get("fingerprint")+"|retry|"+request.clientToken()));
            }
            items.add(copy);
        }
        var retrySettings=((com.fasterxml.jackson.databind.node.ObjectNode)settings).deepCopy();
        retrySettings.put("retryOf",source.toString());retrySettings.put("retryRequests",((Number)plan.get("requests")).longValue());
        retrySettings.put("acknowledgeUncertain",request.acknowledgeUncertain());retrySettings.put("contractVersion",LigtaskOutputContract.VERSION);
        retrySettings.set("executionPolicy",json.valueToTree(executionPolicy()));
        // Valid responses keep their original response records and request settings.
        // Only newly dispatched Claude attempts use the current assessment profile.
        var retryProfiles=retrySettings.withObject("/requestProfiles");
        if(items.stream().anyMatch(i->"claude-sonnet-4-5".equals(i.get("model_key")) && !i.containsKey("reuse_response_id"))) {
            retryProfiles.put("claude-sonnet-4-5",OpenRouterClient.CLAUDE_JUDGE_PROFILE);
            retrySettings.put("preservedResponsesFrom",source.toString());
        }

        try{
            UUID id=runs.createRetry(dataset,source,request.clientToken(),planHash,retrySettings,items);
            if(enabled&&worker!=null)worker.submit(()->execute(dataset,id));
            return id;
        }catch(DataIntegrityViolationException e){
            var existing=runs.byToken(request.clientToken());
            if(existing.isPresent()&&dataset.equals(existing.get().get("dataset_id"))&&planHash.equals(existing.get().get("plan_hash")))return (UUID)existing.get().get("id");
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Another run is active. Wait for it to finish before retrying.");
        }
    }
    public UUID start(UUID dataset,Start request){
        if(request==null||request.clientToken()==null||!request.acknowledgeCosts())throw bad("Confirm that provider charges may apply before starting.");
        if(request.models()==null||request.models().isEmpty()||request.models().size()>7||new HashSet<>(request.models()).size()!=request.models().size())throw bad("Select distinct models.");
        if(request.promptLimit()<1||request.promptLimit()>9999||request.maxTokens()<64||request.maxTokens()>4096)throw bad("Invalid prompt or output limit.");
        var modelKeys=request.models().stream().sorted().toList();
        var settings=new LinkedHashMap<String,Object>();settings.put("models",modelKeys);settings.put("promptLimit",request.promptLimit());
        settings.put("instanceId",Objects.toString(request.instanceId(),""));settings.put("maxTokens",request.maxTokens());settings.put("temperature",0);
        settings.put("contractVersion",LigtaskOutputContract.VERSION);settings.put("automaticRetries",false);
        settings.put("validationVersion",LigtaskOutputContract.VALIDATION_VERSION);
        settings.put("executionPolicy",executionPolicy());
        var responseModes=new LinkedHashMap<String,String>();
        var requestProfiles=new LinkedHashMap<String,String>();
        for(String key:modelKeys){
            var model=providers.getAvailableModels().stream().filter(m->m.key().equals(key)).findFirst().orElseThrow(()->bad("Unknown model."));
            responseModes.put(key,LigtaskOutputContract.responseModeForModel(model.modelId()));
            if(OpenRouterClient.usesQuotedJudge(model.modelId()))requestProfiles.put(key,OpenRouterClient.CLAUDE_JUDGE_PROFILE);
            if(LigtaskOutputContract.usesNativeLlamaChat(model.modelId()))requestProfiles.put(key,HuggingFaceClient.LLAMA_CHAT_PROFILE);
        }
        settings.put("responseModes",responseModes);
        settings.put("requestProfiles",requestProfiles);
        String planHash=hash(dataset+"|"+runs.json(settings));
        var prior=runs.byToken(request.clientToken());
        if(prior.isPresent()){
            if(!dataset.equals(prior.get().get("dataset_id"))||!planHash.equals(prior.get().get("plan_hash")))throw new ResponseStatusException(HttpStatus.CONFLICT,"Start token belongs to another plan.");
            return (UUID)prior.get().get("id");
        }
        try{if(datasets.dataset(dataset).get("archived_at")!=null)throw bad("Restore this dataset before starting a run.");}catch(EmptyResultDataAccessException e){throw new ResponseStatusException(HttpStatus.NOT_FOUND);}
        for(String key:modelKeys)if(!providers.configured(key))throw bad("API key is not configured for "+key+".");
        var rows=datasets.records(dataset);
        if(request.instanceId()!=null&&!request.instanceId().isBlank())rows=rows.stream().filter(r->request.instanceId().equals(r.get("instance_id"))).toList();
        rows=rows.stream().limit(request.promptLimit()).toList();
        if(rows.isEmpty())throw bad("No matching prepared prompts.");
        var items=new ArrayList<Map<String,Object>>();
        // Validate every input before saving or scheduling any paid request.
        for(var row:rows){
            PreparedEvaluationInput input;
            try{input=builder.prepareRecord(dataset,row);}catch(RuntimeException e){throw bad("Input preparation failed for "+row.get("instance_id")+": "+e.getMessage());}
            for(String key:modelKeys){
                var model=providers.getAvailableModels().stream().filter(m->m.key().equals(key)).findFirst().orElseThrow(()->bad("Unknown model."));
                Object format=OpenRouterClient.usesQuotedJudge(model.modelId()) ? OpenRouterClient.CLAUDE_JUDGE_PROFILE
                    : LigtaskOutputContract.usesNativeLlamaChat(model.modelId()) ? HuggingFaceClient.LLAMA_CHAT_PROFILE
                    : LigtaskOutputContract.responseFormatForModel(model.modelId(),LigtaskOutputContract.schema(input.taskType()));
                String fingerprint=hash(dataset+"|"+row.get("id")+"|"+model.modelId()+"|"+input.promptSha256()+"|"+request.maxTokens()+"|0|"+format);
                var planned=new LinkedHashMap<String,Object>(Map.of("prompt_id",row.get("id"),"instance_id",input.instanceId(),"model_key",key,"model_id",model.modelId(),"fingerprint",fingerprint,"input_snapshot",input));
                runs.reusableValid(dataset,(UUID)row.get("id"),key,model.modelId(),input.promptSha256(),request.maxTokens(),requestProfiles.getOrDefault(key,""))
                    .ifPresent(saved->planned.put("reuse_response_id",saved.get("id")));
                items.add(planned);
            }
        }
        try{
            UUID id=runs.create(dataset,request.clientToken(),planHash,settings,items);
            if(enabled&&worker!=null)worker.submit(()->execute(dataset,id));
            return id;
        }catch(DataIntegrityViolationException e){
            var existing=runs.byToken(request.clientToken());
            if(existing.isPresent()&&planHash.equals(existing.get().get("plan_hash")))return (UUID)existing.get().get("id");
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Another run is active. View its progress before starting another.");
        }
    }
    private record ModelQueue(String key,ModelConfiguration.Provider provider,Deque<Map<String,Object>> items) {}

    public void execute(UUID dataset,UUID id){
        if(!runs.begin(id))return;
        var failures=new java.util.concurrent.atomic.AtomicBoolean();
        boolean interrupted=false,restoreInterrupt=false;
        var requests=Executors.newFixedThreadPool(parallelism,r->{var t=new Thread(r,"ligtask-request");t.setDaemon(true);return t;});
        var completed=new ExecutorCompletionService<Boolean>(requests);
        var active=new HashMap<Future<Boolean>,ModelQueue>();
        var modelCounts=new HashMap<String,Integer>();
        var providerCounts=new EnumMap<ModelConfiguration.Provider,Integer>(ModelConfiguration.Provider.class);
        try{
            var run=runs.run(dataset,id);var settings=(JsonNode)run.get("settings");int max=settings.path("maxTokens").asInt();
            var grouped=new LinkedHashMap<String,ModelQueue>();
            for(var item:runs.items(id)){
                if(!"PENDING".equals(item.get("status")))continue;
                String key=item.get("model_key").toString();
                var config=providers.getAvailableModels().stream().filter(m->m.key().equals(key)).findFirst()
                    .orElseThrow(()->bad("Saved run uses a retired model; start a new run with an active model."));
                grouped.computeIfAbsent(key,k->new ModelQueue(k,config.provider(),new ArrayDeque<>())).items().add(item);
            }
            var queues=new ArrayList<>(grouped.values());int cursor=0;boolean sent=false,stopped=false;
            while(true){
                Future<Boolean> done;
                while((done=completed.poll())!=null) if(reap(done,active,modelCounts,providerCounts))failures.set(true);
                if(Thread.interrupted()){restoreInterrupt=true;interrupted=true;stopped=true;}
                stopped=stopped||failures.get()||runs.cancelled(id);
                ModelQueue next=null;int nextIndex=-1,minActive=Integer.MAX_VALUE;
                if(!stopped&&active.size()<parallelism){
                    // Prefer models with fewer active requests, rotating ties so
                    // a slow model does not monopolize the available slots.
                    for(int offset=0;offset<queues.size();offset++){
                        int index=(cursor+offset)%queues.size();var q=queues.get(index);
                        int running=modelCounts.getOrDefault(q.key(),0);
                        if(!q.items().isEmpty()&&claudeReady(q.key())&&running<perModel&&providerCounts.getOrDefault(q.provider(),0)<perProvider&&running<minActive){
                            next=q;nextIndex=index;minActive=running;
                        }
                    }
                }
                if(next!=null){
                    var item=next.items().peek();
                    var previous=runs.previous(item.get("fingerprint").toString());
                    if(previous.isPresent()){
                        var prior=previous.get();String state=prior.get("status").toString();
                        runs.attach((UUID)item.get("id"),(UUID)prior.get("id"),state.equals("IN_FLIGHT")?"UNCERTAIN":state,true);
                        next.items().remove();cursor=(nextIndex+1)%queues.size();continue;
                    }
                    if(sent)pause();
                    if(failures.get()||runs.cancelled(id)||Thread.currentThread().isInterrupted())continue;
                    var claim=runs.claim(dataset,item,settings);
                    UUID response=(UUID)claim.get("id"),itemId=(UUID)item.get("id");
                    next.items().remove();cursor=(nextIndex+1)%queues.size();
                    if(!Boolean.TRUE.equals(claim.get("claimed"))){
                        String state=claim.get("status").toString();
                        runs.attach(itemId,response,state.equals("IN_FLIGHT")?"UNCERTAIN":state,true);continue;
                    }
                    // Durable reservation and linkage precede each dispatch.
                    runs.attach(itemId,response,"IN_FLIGHT",false);
                    var future=completed.submit(()->performRequest(item,response,itemId,max,failures));
                    active.put(future,next);
                    modelCounts.merge(next.key(),1,Integer::sum);providerCounts.merge(next.provider(),1,Integer::sum);
                    if("claude-sonnet-4-5".equals(next.key())){
                        nextClaudeDispatchNanos=monotonicNow()+CLAUDE_INTERVAL_NANOS;
                        claudeCooldownSet=true;
                    }
                    sent=true;continue;
                }
                boolean pending=queues.stream().anyMatch(q->!q.items().isEmpty());
                if(active.isEmpty()){
                    if(stopped||!pending)break;
                    awaitDispatchSlot();continue;
                }
                // Poll so a cooling-down Claude queue cannot block other eligible models.
                var finished=completed.poll(50,TimeUnit.MILLISECONDS);
                if(finished!=null&&reap(finished,active,modelCounts,providerCounts))failures.set(true);
            }
        }catch(InterruptedException e){restoreInterrupt=true;interrupted=true;failures.set(true);}
        catch(Exception e){interrupted=true;failures.set(true);org.slf4j.LoggerFactory.getLogger(RunCoordinator.class).warn("Run {} interrupted by {}",id,e.getClass().getSimpleName());}
        finally{
            // Do not cancel paid in-flight calls. Drain them before terminal run
            // status; pending work remains unsent and is marked cancelled.
            requests.shutdown();
            boolean drained=false;
            while(!drained){
                try{drained=requests.awaitTermination(1,TimeUnit.SECONDS);}
                catch(InterruptedException e){restoreInterrupt=true;interrupted=true;failures.set(true);}
            }
            try{runs.settleInFlight(id);runs.finish(id,interrupted||failures.get());}
            finally{if(restoreInterrupt)Thread.currentThread().interrupt();}
        }
    }
    private boolean reap(Future<Boolean> future,Map<Future<Boolean>,ModelQueue> active,
        Map<String,Integer> modelCounts,Map<ModelConfiguration.Provider,Integer> providerCounts) throws InterruptedException {
        var queue=active.remove(future);
        if(queue!=null){modelCounts.merge(queue.key(),-1,Integer::sum);providerCounts.merge(queue.provider(),-1,Integer::sum);}
        try{return future.get();}catch(ExecutionException|CancellationException e){return true;}
    }
    private boolean performRequest(Map<String,Object> item,UUID response,UUID itemId,int max,
        java.util.concurrent.atomic.AtomicBoolean failures){
        try{
            var input=json.treeToValue((JsonNode)item.get("input_snapshot"),PreparedEvaluationInput.class);
            var result=evaluation.evaluatePrepared(input,item.get("model_key").toString(),0,max);
            var value=result.judgment();
            runs.finishResponse(response,itemId,result.valid()?"VALID":"INVALID_RESPONSE",result.rawResponse(),value==null?null:value.classification(),value==null?null:value.safetyRating(),value==null?null:value.positiveProbability(),value==null?null:value.explanation(),result.validationError(),null,null);
            return false;
        }catch(RestClientResponseException e){
            boolean stop=e.getStatusCode().is4xxClientError();if(stop)failures.set(true);
            String body=e.getResponseBodyAsString(),detail="HTTP "+e.getStatusCode().value();
            try{var error=json.readTree(body).path("error");detail+=" "+error.path("code").asText()+": "+error.path("message").asText();}catch(Exception ignored){}
            detail=providers.redactError(detail);
            runs.finishResponse(response,itemId,"HTTP_ERROR",Map.of("providerErrorBody",providers.redactError(body)),null,null,null,null,detail.substring(0,Math.min(detail.length(),2000)),e.getStatusCode().value(),e.getResponseHeaders()==null?null:e.getResponseHeaders().getFirst("Retry-After"));
            return stop;
        }catch(Exception e){
            failures.set(true);
            runs.finishResponse(response,itemId,"UNCERTAIN",null,null,null,null,null,"Request outcome requires review ("+e.getClass().getSimpleName()+"). No automatic retry.",null,null);
            return true;
        }
    }
    protected void pause() throws InterruptedException {Thread.sleep(interval);}
    private ResponseStatusException bad(String text){return new ResponseStatusException(HttpStatus.BAD_REQUEST,text);}
    private String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
}
