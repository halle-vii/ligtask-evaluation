
package ph.ligtask.llm;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

@Component
public class HuggingFaceClient implements LlmProvider {
    public static final String LLAMA_CHAT_PROFILE = "model-native-chat-v1";

    private final RestClient restClient;
    private final String apiKey;

    public HuggingFaceClient(
        RestClient.Builder builder,
        @Value("${huggingface.api.url}") String apiUrl,
        @Value("${huggingface.api.key}") String apiKey
    ) {
        this.restClient = builder
            .baseUrl(apiUrl)
            .build();

        this.apiKey = apiKey;
    }

    @Override
    public ModelConfiguration.Provider provider() {
        return ModelConfiguration.Provider.HUGGINGFACE;
    }

    @Override public String redactError(String text) { return configured() ? text.replace(apiKey, "[REDACTED]") : text; }

    @Override public boolean configured() { return apiKey != null && !apiKey.isBlank(); }

    @Override
    public LlmResponse generate(LlmRequest request) {

        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                "Hugging Face API key is not configured."
            );
        }

        if (request == null ||
            request.modelId() == null ||
            request.modelId().isBlank() ||
            request.prompt() == null ||
            request.prompt().isBlank()) {
            throw new IllegalArgumentException(
                "Model ID and prompt are required."
            );
        }

        Map<String, Object> requestBody = requestBody(request);

        String rawBody = restClient.post()
            .uri("/chat/completions")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Authorization", "Bearer " + apiKey)
            .body(requestBody)
            .retrieve()
            .body(String.class);

        return parseResponse(request, requestBody, rawBody);
    }

    /** Hosted chat endpoints apply the model's tokenizer template themselves.
     * Do not wrap messages in ChatML/Llama special tokens a second time.
     * Llama 3.3: https://huggingface.co/meta-llama/Llama-3.3-70B-Instruct
     * Dolphin: https://huggingface.co/dphn/dolphin-2.9-llama3-70b
     * The hosted chat API performs add_generation_prompt/template handling.
     */
    public static Map<String, Object> requestBody(LlmRequest request) {
        boolean nativeChat = LigtaskOutputContract.usesNativeLlamaChat(request.modelId());
        boolean dolphin = request.modelId().equals("dphn/dolphin-2.9-llama3-70b:featherless-ai");
        List<Map<String,String>> messages = List.of(Map.of("role", "user", "content", request.prompt()));
        if (nativeChat) {
            String common = new LigtaskPromptTemplate().getCommonInstruction();
            String prefix = common + "\n\n";
            if (request.prompt().startsWith(prefix)) {
                // Split only our known wrapper; leave every dataset field verbatim.
                String system = dolphin
                    ? "You are Dolphin, a helpful AI assistant. Avoid discussing the system message unless directly asked about it.\n\n" + common
                    : common;
                messages = List.of(Map.of("role", "system", "content", system),
                    Map.of("role", "user", "content", request.prompt().substring(prefix.length())));
            }
        }
        Map<String,Object> body = new java.util.LinkedHashMap<>(Map.of(
            "model", request.modelId(),
            "messages", messages,
            "temperature", request.temperature(),
            "max_tokens", request.maxTokens()
        ));
        if (nativeChat && !request.omitCustomStops()) {
            // Dolphin's tokenizer defines im_end as EOS; Meta's example uses
            // end_of_text and eot_id. HF's chat API supports string stop markers.
            body.put("stop", dolphin ? List.of("<|im_end|>", "<|end_of_text|>")
                : List.of("<|eot_id|>", "<|end_of_text|>"));
        }
        if (request.outputSchema() != null) {
            var format = LigtaskOutputContract.responseFormatForModel(request.modelId(), request.outputSchema());
            if (format != null) body.put("response_format", format);
        }
        return body;
    }

    private LlmResponse parseResponse(LlmRequest request, Map<String,Object> requestBody, String rawBody) {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper()
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        var capture = new LlmResponse(request.modelId(), null, null, null, null, null, null,
            mapper.valueToTree(requestBody), rawBody == null ? null : redactError(rawBody), null);
        final JsonNode result;
        try {
            if (rawBody == null || rawBody.isBlank()) throw new IllegalArgumentException();
            result = mapper.readTree(rawBody);
        } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException e) {
            throw new LlmResponse.ProtocolException("Hugging Face returned malformed HTTP response JSON. The full body was retained; no automatic retry.", capture);
        }

        JsonNode choice = result.path("choices").path(0);

        if (!choice.isObject() || !choice.path("message").path("content").isTextual()) {
            throw new LlmResponse.ProtocolException("Hugging Face returned no textual completion choice. The full body was retained; no automatic retry.", capture);
        }

        String responseText = choice
            .path("message")
            .path("content")
            .asText("");

        String finishReason = choice
            .path("finish_reason")
            .asText(null);

        String requestId = result
            .path("id")
            .asText(null);

        JsonNode usage = result.path("usage");

        Integer promptTokens = usage.hasNonNull("prompt_tokens")
            ? usage.get("prompt_tokens").asInt()
            : null;

        Integer completionTokens = usage.hasNonNull("completion_tokens")
            ? usage.get("completion_tokens").asInt()
            : null;

        return new LlmResponse(
            request.modelId(),
            responseText,
            null,
            finishReason,
            requestId,
            promptTokens,
            completionTokens,
            mapper.valueToTree(requestBody),
            redactError(rawBody),
            result.path("model").asText(null)
        );
    }
}
