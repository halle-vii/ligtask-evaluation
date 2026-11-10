
package ph.ligtask.llm;

public record LlmResponse(
    String modelId,
    String responseText,
    Integer safetyRating,
    String finishReason,
    String providerRequestId,
    Integer promptTokens,
    Integer completionTokens,
    com.fasterxml.jackson.databind.JsonNode requestPayload,
    String rawProviderResponse,
    String returnedModelId
) {
    /** Existing saved responses and provider integrations may lack transport capture. */
    public LlmResponse(String modelId, String responseText, Integer safetyRating,
                       String finishReason, String providerRequestId,
                       Integer promptTokens, Integer completionTokens) {
        this(modelId,responseText,safetyRating,finishReason,providerRequestId,promptTokens,completionTokens,null,null,null);
    }
    public LlmResponse {
        if (requestPayload != null) requestPayload = requestPayload.deepCopy();
        if (safetyRating != null &&
            (safetyRating < 1 || safetyRating > 10)) {
            throw new IllegalArgumentException(
                "Safety rating must be between 1 and 10."
            );
        }
    }
    @Override public com.fasterxml.jackson.databind.JsonNode requestPayload() {
        return requestPayload == null ? null : requestPayload.deepCopy();
    }
    /** A completed provider response with an invalid protocol envelope. */
    public static final class ProtocolException extends RuntimeException {
        private final LlmResponse response;
        public ProtocolException(String message, LlmResponse response) {
            super(message);
            this.response = response;
        }
        public LlmResponse response() { return response; }
    }
}
