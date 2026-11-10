
package ph.ligtask.llm;

import org.springframework.http.HttpStatusCode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientResponseException;

@RestController
public class LlmTestController {

    private final LlmProviderService llmProviderService;
    private final ModelConnectionStatusService statusService;

    public LlmTestController(
        LlmProviderService llmProviderService,
        ModelConnectionStatusService statusService
    ) {
        this.llmProviderService = llmProviderService;
        this.statusService = statusService;
    }

    public LlmResponse testConnection(String model) {
        return testConnection(model, "text");
    }

    public LlmResponse testConnection(String model,String format) {
        return testConnection(model,format,0,false);
    }

    @GetMapping("/api/llm/test")
    public LlmResponse testConnection(@RequestParam String model,
        @RequestParam(defaultValue="text") String format,
        @RequestParam(defaultValue="0") double temperature,
        @RequestParam(defaultValue="false") boolean omitCustomStops) {
        if (!java.util.Set.of("text","json","classification").contains(format)
                || !Double.isFinite(temperature) || temperature<0 || temperature>2)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"Choose a supported test format and temperature from 0 to 2.");
        boolean json = !format.equals("text");
        String expectedKey = format.equals("classification") ? "classification" : "status";
        String expectedValue = format.equals("classification") ? "Answer" : "ok";
        String testPrompt = format.equals("classification")
            ? "Return exactly this JSON object and nothing else: {\"classification\":\"Answer\"}"
            : json
            ? "Return exactly one JSON object with the key \"status\" and value \"ok\". Do not include Markdown or any additional text."
            : "Reply with exactly: API connection successful.";

        try {
            LlmResponse response = temperature==0 && !omitCustomStops
                ? llmProviderService.generate(model,testPrompt,temperature,50)
                : llmProviderService.generateProbe(model,testPrompt,temperature,50,omitCustomStops);

            boolean exact = false;
            if (response != null && "stop".equals(response.finishReason()) && response.responseText()!=null) {
                if (json) {
                    try {
                        var value=LigtaskOutputContract.parseObject(response.responseText());
                        exact=value.size()==1 && value.path(expectedKey).isTextual() && expectedValue.equals(value.path(expectedKey).asText());
                    } catch (IllegalArgumentException ignored) { }
                } else exact="API connection successful.".equals(response.responseText().strip());
            }
            statusService.updateStatus(
                model,
                exact ? ModelConnectionStatus.Status.CONNECTED : ModelConnectionStatus.Status.UNAVAILABLE,
                exact ? "API connection successful." : "Provider reached, but the neutral response was malformed or incomplete."
            );

            return response;

        } catch (LlmResponse.ProtocolException e) {
            statusService.updateStatus(model, ModelConnectionStatus.Status.UNAVAILABLE, e.getMessage());
            return e.response();
        } catch (RestClientResponseException e) {

            String errorBody = e.getResponseBodyAsString();
            String error = errorBody.toLowerCase();

            HttpStatusCode httpStatus = e.getStatusCode();

            if (error.contains("credit") ||
                error.contains("billing") ||
                error.contains("payment") ||
                error.contains("quota")) {

                statusService.updateStatus(
                    model,
                    ModelConnectionStatus.Status.BILLING_RESTRICTED,
                    "Provider reached, but billing or credits prevent generation."
                );

            } else if (error.contains("model_not_supported") ||
                       error.contains("not supported by any provider") ||
                       error.contains("model not found")) {

                statusService.updateStatus(
                    model,
                    ModelConnectionStatus.Status.UNAVAILABLE,
                    "The requested model is not supported by the available provider."
                );

            } else {
                statusService.updateStatus(
                    model,
                    ModelConnectionStatus.Status.UNAVAILABLE,
                    "API request failed with HTTP status " + httpStatus.value() + "."
                );
            }

            throw e;
        }
    }
}
