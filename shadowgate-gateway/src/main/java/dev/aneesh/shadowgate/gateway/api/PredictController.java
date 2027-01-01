package dev.aneesh.shadowgate.gateway.api;

import dev.aneesh.shadowgate.gateway.model.ModelClient;
import dev.aneesh.shadowgate.gateway.predict.PredictionService;
import dev.aneesh.shadowgate.gateway.predict.RequestIdResolver;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestController
public class PredictController {

    private final RequestIdResolver requestIdResolver;
    private final PredictionService predictionService;

    public PredictController(RequestIdResolver requestIdResolver, PredictionService predictionService) {
        this.requestIdResolver = requestIdResolver;
        this.predictionService = predictionService;
    }

    public record PredictRequest(Map<String, Object> features) {
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidJson() {
        return ResponseEntity.badRequest().body(Map.of("error", "invalid_json"));
    }

    @PostMapping("/v1/predict")
    public ResponseEntity<Map<String, Object>> predict(
            @RequestHeader(value = "X-Request-Id", required = false) @Nullable String requestIdHeader,
            @RequestBody PredictRequest request
    ) {
        UUID requestId;
        try {
            requestId = requestIdResolver.resolve(requestIdHeader);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_request_id"));
        }

        MDC.put("request_id", requestId.toString());
        try {
            PredictionService.PredictionResult result = predictionService.predict(requestId, request.features());

            HttpHeaders headers = new HttpHeaders();
            headers.set("X-Request-Id", result.requestId().toString());
            headers.set("X-Model-Version", result.prediction().modelVersion());
            headers.set("X-Cache", result.cacheHit() ? "HIT" : "MISS");
            headers.set("X-Shadowed", String.valueOf(result.shadowed()));

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("request_id", result.requestId().toString());
            body.put("model_version", result.prediction().modelVersion());
            body.put("prediction", result.prediction().label() != null
                    ? result.prediction().label()
                    : result.prediction().value());
            if (result.prediction().probabilities() != null) {
                body.put("probabilities", result.prediction().probabilities());
            }
            body.put("cache_hit", result.cacheHit());

            return ResponseEntity.ok().headers(headers).body(body);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage(), "request_id", requestId.toString()));
        } catch (ModelClient.PrimaryUnavailableException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "primary_unavailable", "request_id", requestId.toString()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of("error", "primary_error", "request_id", requestId.toString()));
        } finally {
            MDC.remove("request_id");
        }
    }
}
