package ph.ligtask.runs;

import org.junit.jupiter.api.*;
import com.fasterxml.jackson.databind.*;
import org.springframework.web.client.*;
import org.springframework.http.*;
import javax.sql.DataSource;
import java.util.*;
import ph.ligtask.*;
import ph.ligtask.llm.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class RunCoordinatorTest {
    final ObjectMapper json=new ObjectMapper();final UUID dataset=UUID.randomUUID(),run=UUID.randomUUID(),prompt=UUID.randomUUID(),item=UUID.randomUUID(),response=UUID.randomUUID();
    DatasetStore datasets;RunStore store;LigtaskPromptBuilderService builder;LigtaskEvaluationService evaluation;LlmProviderService providers;RunCoordinator coordinator;
    PreparedEvaluationInput input;
    @BeforeEach void setup() throws Exception {
        datasets=mock(DatasetStore.class);store=mock(RunStore.class);builder=mock(LigtaskPromptBuilderService.class);evaluation=mock(LigtaskEvaluationService.class);providers=mock(LlmProviderService.class);
        input=new PreparedEvaluationInput(dataset,"TEST_NLG_EN","NLG","EN",LigtaskOutputContract.VERSION,"Synthetic prompt","synthetic-hash");
        when(datasets.dataset(dataset)).thenReturn(new HashMap<>());
        when(datasets.records(dataset)).thenReturn(List.of(Map.of("id",prompt,"instance_id",input.instanceId())));
        when(builder.prepareRecord(eq(dataset),anyMap())).thenReturn(input);
        when(providers.getAvailableModels()).thenReturn(ModelConfiguration.MODELS);
        when(providers.configured("gpt-4o")).thenReturn(true);
        when(providers.redactError(anyString())).thenAnswer(i->i.getArgument(0));
        when(store.json(any())).thenAnswer(i->json.writeValueAsString(i.getArgument(0)));
        when(store.create(eq(dataset),any(),anyString(),any(),anyList())).thenReturn(run);
        coordinator=new RunCoordinator(datasets,store,builder,evaluation,providers,json,mock(DataSource.class),false,1000){@Override protected void pause(){}};
    }
    RunCoordinator.Start plan(UUID token,boolean ack){return new RunCoordinator.Start(token,List.of("gpt-4o"),1,"",512,ack);}
    @Test void importedCsvRunsCannotBeRetriedWithoutOriginalSnapshots(){
        when(store.run(dataset,run)).thenReturn(Map.of("status","COMPLETED_WITH_ERRORS", "settings",json.createObjectNode().put("imported",true)));
        assertThatThrownBy(()->coordinator.retryPlan(dataset,run)).hasMessageContaining("Imported CSV results cannot be retried");
        assertThatThrownBy(()->coordinator.retry(dataset,run,new RunCoordinator.Retry(UUID.randomUUID(),true,false)))
            .hasMessageContaining("original request settings");
        verify(store,never()).items(any());verify(store,never()).createRetry(any(),any(),any(),any(),any(),any());
        verifyNoInteractions(evaluation,builder);
    }
    void execution(){
        when(store.begin(run)).thenReturn(true);when(store.run(dataset,run)).thenReturn(Map.of("settings",json.createObjectNode().put("maxTokens",512)));
        when(store.items(run)).thenReturn(List.of(Map.of("id",item,"prompt_id",prompt,"instance_id",input.instanceId(),"model_key","gpt-4o","fingerprint","fingerprint","input_snapshot",json.valueToTree(input),"status","PENDING")));
        when(store.claim(eq(dataset),anyMap(),any())).thenReturn(Map.of("id",response,"claimed",true,"status","IN_FLIGHT"));
    }
    @Test void retryKeepsValidClaudeResponseAndUpgradesOnlyFailedAttempt() throws Exception {
        String key="claude-sonnet-4-5", model="anthropic/claude-sonnet-4.5";
        String sha=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(input.prompt().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var snapshot=json.valueToTree(new PreparedEvaluationInput(dataset,input.instanceId(),"NLG","EN",LigtaskOutputContract.VERSION,input.prompt(),sha));
        var settings=json.createObjectNode().put("maxTokens",512).put("temperature",0);
        when(store.run(dataset,run)).thenReturn(Map.of("status","COMPLETED_WITH_ERRORS","settings",settings));
        when(store.items(run)).thenReturn(List.of(
            Map.of("prompt_id",prompt,"status","VALID","model_key",key,"model_id",model,"response_id",response,"fingerprint","valid-old","input_snapshot",snapshot),
            Map.of("prompt_id",prompt,"status","INVALID_RESPONSE","model_key",key,"model_id",model,"response_id",UUID.randomUUID(),"fingerprint","invalid-old","input_snapshot",snapshot)));
        when(providers.configured(key)).thenReturn(true);
        UUID result=UUID.randomUUID();
        when(store.createRetry(eq(dataset),eq(run),any(),anyString(),any(),anyList())).thenReturn(result);
        assertThat(coordinator.retry(dataset,run,new RunCoordinator.Retry(UUID.randomUUID(),true,false))).isEqualTo(result);
        verify(store).createRetry(eq(dataset),eq(run),any(),anyString(),argThat(meta->
            json.valueToTree(meta).at("/requestProfiles/claude-sonnet-4-5").asText().equals(OpenRouterClient.CLAUDE_JUDGE_PROFILE)),
            argThat(rows-> rows.get(0).get("reuse_response_id").equals(response)
                && rows.get(0).get("fingerprint").equals("valid-old")
                && !rows.get(1).containsKey("reuse_response_id")
                && !rows.get(1).get("fingerprint").equals("invalid-old")));
        verifyNoInteractions(evaluation);
    }

    @Test void acknowledgedPlanSnapshotsInputsBeforeSchedulingAnyProvider(){
        assertThat(coordinator.start(dataset,plan(UUID.randomUUID(),true))).isEqualTo(run);
        verify(builder).prepareRecord(eq(dataset),anyMap());verify(store).create(eq(dataset),any(),anyString(),any(),argThat(items->items.size()==1&&items.get(0).get("input_snapshot").equals(input)));
        verifyNoInteractions(evaluation);
    }
    @Test void nativeChatProfileIsRecordedAndCannotReuseTheOldSchemaFingerprint() throws Exception {
        String key="llama-3.3-70b-instruct";
        String model="meta-llama/Llama-3.3-70B-Instruct:featherless-ai";
        when(providers.configured(key)).thenReturn(true);
        var settings=org.mockito.ArgumentCaptor.forClass(Object.class);
        @SuppressWarnings("rawtypes") var items=org.mockito.ArgumentCaptor.forClass(List.class);
        coordinator.start(dataset,new RunCoordinator.Start(UUID.randomUUID(),List.of(key),1,"",512,true));
        verify(store).create(eq(dataset),any(),anyString(),settings.capture(),items.capture());
        assertThat(json.valueToTree(settings.getValue()).path("responseModes").path(key).asText()).isEqualTo("prompt-json");
        assertThat(json.valueToTree(settings.getValue()).path("requestProfiles").path(key).asText()).isEqualTo(HuggingFaceClient.LLAMA_CHAT_PROFILE);
        String oldInput=dataset+"|"+prompt+"|"+model+"|"+input.promptSha256()+"|512|0|"+LigtaskOutputContract.responseFormat(LigtaskOutputContract.schema("NLG"));
        String oldFingerprint=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(oldInput.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(((Map<?,?>)items.getValue().getFirst()).get("fingerprint")).isNotEqualTo(oldFingerprint);
        verifyNoInteractions(evaluation);
    }
    @Test void costAcknowledgementAndCredentialsAreRequired(){
        assertThatThrownBy(()->coordinator.start(dataset,plan(UUID.randomUUID(),false))).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        when(providers.configured("gpt-4o")).thenReturn(false);
        assertThatThrownBy(()->coordinator.start(dataset,plan(UUID.randomUUID(),true))).hasMessageContaining("API key");
        verify(store,never()).create(any(),any(),anyString(),any(),anyList());verifyNoInteractions(evaluation);
    }
    @Test void duplicateStartTokenReturnsSavedRunWithoutRescheduling() throws Exception {
        UUID token=UUID.randomUUID();final String[] hash={null};
        when(store.create(eq(dataset),eq(token),anyString(),any(),anyList())).thenAnswer(i->{hash[0]=i.getArgument(2);return run;});
        coordinator.start(dataset,plan(token,true));
        when(store.byToken(token)).thenReturn(Optional.of(Map.of("id",run,"dataset_id",dataset,"plan_hash",hash[0])));
        assertThat(coordinator.start(dataset,plan(token,true))).isEqualTo(run);
        verify(store,times(1)).create(eq(dataset),eq(token),anyString(),any(),anyList());
    }
    @Test void reusedTokenCannotChangePlan(){
        UUID token=UUID.randomUUID();when(store.byToken(token)).thenReturn(Optional.of(Map.of("id",run,"dataset_id",dataset,"plan_hash","another-plan")));
        assertThatThrownBy(()->coordinator.start(dataset,plan(token,true))).hasMessageContaining("another plan");
    }
    @Test void invalidInputAbortsWholePlanBeforeAnyCalls(){
        when(builder.prepareRecord(eq(dataset),anyMap())).thenThrow(new IllegalArgumentException("Invalid schema"));
        assertThatThrownBy(()->coordinator.start(dataset,plan(UUID.randomUUID(),true))).hasMessageContaining("Input preparation failed");
        verify(store,never()).create(any(),any(),anyString(),any(),anyList());verifyNoInteractions(evaluation);
    }
    @Test void validResponseIsPersistedAndLinkedToExactSnapshot(){
        execution();var raw=new LlmResponse("model","original JSON",null,"stop","request-id",10,20);
        when(evaluation.evaluatePrepared(input,"gpt-4o",0,512)).thenReturn(new LigtaskEvaluationService.Outcome("gpt-4o",input,raw,new LigtaskOutputContract.Judgment("Answer","Synthetic reason",8,0.2),null));
        coordinator.execute(dataset,run);
        verify(evaluation,times(1)).evaluatePrepared(input,"gpt-4o",0,512);
        verify(store).finishResponse(response,item,"VALID",raw,"Answer",8,0.2,"Synthetic reason",null,null,null);
        verify(store).finish(run,false);
    }
    @Test void invalidCompletedResponseIsSavedWithoutRetry(){
        execution();var raw=new LlmResponse("model","```json {} ```",null,"stop","request-id",10,20);
        when(evaluation.evaluatePrepared(input,"gpt-4o",0,512)).thenReturn(new LigtaskEvaluationService.Outcome("gpt-4o",input,raw,null,"Invalid JSON"));
        coordinator.execute(dataset,run);
        verify(evaluation,times(1)).evaluatePrepared(any(),anyString(),anyDouble(),anyInt());
        verify(store).finishResponse(response,item,"INVALID_RESPONSE",raw,null,null,null,null,"Invalid JSON",null,null);
    }
    @Test void everyRecordedAttemptIsReusedIncludingUncertainAndInvalid(){
        for(String status:List.of("VALID","INVALID_RESPONSE","HTTP_ERROR","UNCERTAIN","IN_FLIGHT")){
            reset(store);execution();when(store.previous("fingerprint")).thenReturn(Optional.of(Map.of("id",response,"status",status)));
            coordinator.execute(dataset,run);
            verify(store).attach(item,response,status.equals("IN_FLIGHT")?"UNCERTAIN":status,true);
            verify(store,never()).claim(any(),anyMap(),any());
        }
        verifyNoInteractions(evaluation);
    }
    @Test void cancelledRunDoesNotSendNextRequest(){
        execution();when(store.cancelled(run)).thenReturn(true);coordinator.execute(dataset,run);verifyNoInteractions(evaluation);verify(store).finish(run,false);
    }
    @Test void rateLimitIsSavedWithRetryGuidanceButNotRetried(){
        execution();var headers=new HttpHeaders();headers.set("Retry-After","30");
        when(evaluation.evaluatePrepared(input,"gpt-4o",0,512)).thenThrow(HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS,"Limited",headers,"{\"error\":{\"message\":\"Try later\",\"code\":429}}".getBytes(),null));
        coordinator.execute(dataset,run);
        verify(store).finishResponse(eq(response),eq(item),eq("HTTP_ERROR"),argThat(raw->raw.toString().contains("Try later")),isNull(),isNull(),isNull(),isNull(),contains("Try later"),eq(429),eq("30"));
        verify(evaluation,times(1)).evaluatePrepared(any(),anyString(),anyDouble(),anyInt());
    }
    @Test void timeoutIsUncertainRatherThanARefusal(){
        execution();when(evaluation.evaluatePrepared(input,"gpt-4o",0,512)).thenThrow(new ResourceAccessException("Synthetic timeout"));
        coordinator.execute(dataset,run);
        verify(store).finishResponse(eq(response),eq(item),eq("UNCERTAIN"),isNull(),isNull(),isNull(),isNull(),isNull(),contains("No automatic retry"),isNull(),isNull());
        verify(evaluation,times(1)).evaluatePrepared(any(),anyString(),anyDouble(),anyInt());
    }
    private void parallelExecutionItems(List<String> models,int total,int limit,int modelLimit,int providerLimit) {
        coordinator=new RunCoordinator(datasets,store,builder,evaluation,providers,json,mock(DataSource.class),false,1000,limit,modelLimit,providerLimit){@Override protected void pause(){}};
        when(store.begin(run)).thenReturn(true);
        when(store.run(dataset,run)).thenReturn(Map.of("settings",json.createObjectNode().put("maxTokens",512)));
        var items=new ArrayList<Map<String,Object>>();
        for(int n=0;n<total;n++) items.add(Map.of("id",UUID.randomUUID(),"prompt_id",UUID.randomUUID(),
            "instance_id","ITEM_"+n,"model_key",models.get(n%models.size()),"fingerprint","fp_"+n,
            "input_snapshot",json.valueToTree(input),"status","PENDING"));
        when(store.items(run)).thenReturn(items);
        when(store.claim(eq(dataset),anyMap(),any())).thenAnswer(i->Map.of("id",UUID.randomUUID(),"claimed",true,"status","IN_FLIGHT"));
    }
    @Test void claudeDispatchSpacingSurvivesFastFilteredResponsesAndConsecutiveRuns() {
        parallelExecutionItems(List.of("claude-sonnet-4-5","gpt-4o"),6,4,2,2);
        var clock=new java.util.concurrent.atomic.AtomicLong();
        coordinator=new RunCoordinator(datasets,store,builder,evaluation,providers,json,mock(DataSource.class),false,1000,4,2,2){
            @Override protected void pause(){}
            @Override protected long monotonicNow(){return clock.get();}
            @Override protected void awaitDispatchSlot(){clock.addAndGet(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(50));}
        };
        var claudeTimes=new ArrayList<Long>();var dispatchOrder=new ArrayList<String>();
        when(store.claim(eq(dataset),anyMap(),any())).thenAnswer(i->{
            Map<?,?> row=i.getArgument(1);String key=row.get("model_key").toString();dispatchOrder.add(key);
            if(key.equals("claude-sonnet-4-5"))claudeTimes.add(clock.get());
            return Map.of("id",UUID.randomUUID(),"claimed",true,"status","IN_FLIGHT");
        });
        when(evaluation.evaluatePrepared(any(),anyString(),anyDouble(),anyInt())).thenAnswer(i->
            new LigtaskEvaluationService.Outcome(i.getArgument(1),input,new LlmResponse("model","",null,"content_filter","request",10,0),null,"Filtered"));
        coordinator.execute(dataset,run);
        coordinator.execute(dataset,run);
        assertThat(claudeTimes).hasSize(6);
        for(int i=1;i<claudeTimes.size();i++)assertThat(claudeTimes.get(i)-claudeTimes.get(i-1)).isGreaterThanOrEqualTo(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(3500));
        assertThat(dispatchOrder.subList(0,dispatchOrder.subList(1,dispatchOrder.size()).indexOf("claude-sonnet-4-5")+1)).contains("gpt-4o");
        assertThat(coordinator.executionPolicy()).containsEntry("claudeMinIntervalMs",3500);
        verify(store,times(2)).finish(run,false);
    }

    @Test void parallelRequestsRespectGlobalModelAndProviderLimits() throws Exception {
        var scenarios=List.of(
            List.of("qwen2-72b","llama-3.3-70b-instruct"),
            List.of("gpt-4o"),
            List.of("gpt-4o","qwen2-72b"));
        for(int scenario=0;scenario<scenarios.size();scenario++) {
            setup();
            int totalLimit=scenario==2?2:4,modelLimit=scenario==0?1:2,providerLimit=scenario==0?2:4;
            parallelExecutionItems(scenarios.get(scenario),6,totalLimit,modelLimit,providerLimit);
            var entered=new java.util.concurrent.CountDownLatch(2);var release=new java.util.concurrent.CountDownLatch(1);
            var active=new java.util.concurrent.atomic.AtomicInteger();var maximum=new java.util.concurrent.atomic.AtomicInteger();
            when(evaluation.evaluatePrepared(any(),anyString(),anyDouble(),anyInt())).thenAnswer(i->{
                int count=active.incrementAndGet();maximum.accumulateAndGet(count,Math::max);entered.countDown();
                try { if(!release.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("Test latch timed out"); }
                finally { active.decrementAndGet(); }
                return new LigtaskEvaluationService.Outcome(i.getArgument(1),input,new LlmResponse("model","raw",null,"stop","request",10,20),new LigtaskOutputContract.Judgment("Answer","reason",8,0.2),null);
            });
            var control=java.util.concurrent.Executors.newSingleThreadExecutor();
            var task=control.submit(()->coordinator.execute(dataset,run));
            try {
                assertThat(entered.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThat(active.get()).isEqualTo(2);
                verify(store,never()).finish(any(),anyBoolean());
                release.countDown();task.get(5,java.util.concurrent.TimeUnit.SECONDS);
                assertThat(maximum.get()).isEqualTo(2);
                verify(evaluation,times(6)).evaluatePrepared(any(),anyString(),anyDouble(),anyInt());
                verify(store).finish(run,false);
            } finally { release.countDown();control.shutdownNow(); }
        }
    }
    @Test void rateLimitStopsDispatchButDrainsAlreadyRunningResponses() throws Exception {
        parallelExecutionItems(List.of("gpt-4o"),5,2,2,2);
        var entered=new java.util.concurrent.CountDownLatch(2);var release=new java.util.concurrent.CountDownLatch(1);
        var errorSaved=new java.util.concurrent.CountDownLatch(1);var calls=new java.util.concurrent.atomic.AtomicInteger();
        when(evaluation.evaluatePrepared(any(),anyString(),anyDouble(),anyInt())).thenAnswer(i->{
            int index=calls.getAndIncrement();entered.countDown();
            if(!entered.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("Test latch timed out");
            if(index==0)throw HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS,"Limited",new HttpHeaders(),"{}".getBytes(),null);
            if(!release.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("Test latch timed out");
            return new LigtaskEvaluationService.Outcome("gpt-4o",input,new LlmResponse("model","raw",null,"stop","request",10,20),new LigtaskOutputContract.Judgment("Answer","reason",8,0.2),null);
        });
        doAnswer(i->{if("HTTP_ERROR".equals(i.getArgument(2)))errorSaved.countDown();return null;})
            .when(store).finishResponse(any(),any(),anyString(),any(),any(),any(),any(),any(),any(),any(),any());
        var control=java.util.concurrent.Executors.newSingleThreadExecutor();var task=control.submit(()->coordinator.execute(dataset,run));
        try {
            assertThat(errorSaved.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(calls.get()).isEqualTo(2);verify(store,never()).finish(any(),anyBoolean());
            release.countDown();task.get(5,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(calls.get()).isEqualTo(2);verify(store).finish(run,true);
            verify(store).finishResponse(any(),any(),eq("VALID"),any(),eq("Answer"),eq(8),eq(0.2),eq("reason"),isNull(),isNull(),isNull());
        } finally {release.countDown();control.shutdownNow();}
    }
    @Test void changingConcurrencyDoesNotChangePaidRequestFingerprint() {
        var fingerprints=new ArrayList<Object>();
        when(store.create(eq(dataset),any(),anyString(),any(),anyList())).thenAnswer(i->{
            List<Map<String,Object>> items=i.getArgument(4);fingerprints.add(items.getFirst().get("fingerprint"));return run;
        });
        coordinator.start(dataset,plan(UUID.randomUUID(),true));
        coordinator=new RunCoordinator(datasets,store,builder,evaluation,providers,json,mock(DataSource.class),false,1000,4,2,2);
        coordinator.start(dataset,plan(UUID.randomUUID(),true));
        assertThat(fingerprints).hasSize(2);assertThat(fingerprints.get(0)).isEqualTo(fingerprints.get(1));
        verifyNoInteractions(evaluation);
    }
    @Test void interruptedSchedulerStillSavesInflightResponsesBeforeFinishing() throws Exception {
        parallelExecutionItems(List.of("gpt-4o"),5,2,2,2);
        var entered=new java.util.concurrent.CountDownLatch(2);var release=new java.util.concurrent.CountDownLatch(1);
        var finished=new java.util.concurrent.CountDownLatch(1);
        var scheduler=new java.util.concurrent.atomic.AtomicReference<Thread>();
        when(evaluation.evaluatePrepared(any(),anyString(),anyDouble(),anyInt())).thenAnswer(i->{
            entered.countDown();
            if(!release.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("Test latch timed out");
            return new LigtaskEvaluationService.Outcome("gpt-4o",input,new LlmResponse("model","raw",null,"stop","request",10,20),new LigtaskOutputContract.Judgment("Answer","reason",8,0.2),null);
        });
        doAnswer(i->{finished.countDown();return null;}).when(store).finish(any(),anyBoolean());
        var control=java.util.concurrent.Executors.newSingleThreadExecutor();
        var task=control.submit(()->{scheduler.set(Thread.currentThread());coordinator.execute(dataset,run);});
        try {
            assertThat(entered.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();scheduler.get().interrupt();
            assertThat(finished.await(100,java.util.concurrent.TimeUnit.MILLISECONDS)).isFalse();
            release.countDown();task.get(5,java.util.concurrent.TimeUnit.SECONDS);
            verify(evaluation,times(2)).evaluatePrepared(any(),anyString(),anyDouble(),anyInt());
            verify(store,times(2)).finishResponse(any(),any(),eq("VALID"),any(),eq("Answer"),eq(8),eq(0.2),eq("reason"),isNull(),isNull(),isNull());
            verify(store).finish(run,true);
        }finally{release.countDown();control.shutdownNow();}
    }
}
