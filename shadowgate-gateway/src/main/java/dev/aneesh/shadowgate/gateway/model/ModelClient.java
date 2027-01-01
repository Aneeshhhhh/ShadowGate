package dev.aneesh.shadowgate.gateway.model;

import dev.aneesh.shadowgate.common.model.ModelPrediction;
import dev.aneesh.shadowgate.gateway.config.ModelRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.ConnectException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
public class ModelClient {

    private final ModelRegistry modelRegistry;
    private final RestClient restClient;
    private final CircuitBreaker primaryCircuitBreaker;
    private final MeterRegistry meterRegistry;

    public ModelClient(
            ModelRegistry modelRegistry,
            CircuitBreakerRegistry circuitBreakerRegistry,
            MeterRegistry meterRegistry
    ) {
        this.modelRegistry = modelRegistry;
        this.meterRegistry = meterRegistry;

        HttpClient jdkClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(150))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdkClient);
        factory.setReadTimeout(Duration.ofMillis(450));

        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .build();

        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                .minimumNumberOfCalls(10)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(15))
                .permittedNumberOfCallsInHalfOpenState(5)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build();
        this.primaryCircuitBreaker = circuitBreakerRegistry.circuitBreaker("primaryModel", cbConfig);
    }

    public ModelPrediction callPrimary(String version, Map<String, Object> features) {
        long startNanos = System.nanoTime();
        String outcome = "ok";
        try {
            return primaryCircuitBreaker.executeSupplier(() -> invokeWithSingleRetry(version, features));
        } catch (CallNotPermittedException e) {
            outcome = "circuit_open";
            throw new PrimaryUnavailableException("Primary circuit breaker is open", e);
        } catch (RuntimeException e) {
            outcome = "error";
            throw e;
        } finally {
            meterRegistry.timer("shadowgate_model_call_seconds",
                            "model_version", version, "role", "primary", "outcome", outcome)
                    .record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
        }
    }

    private ModelPrediction invokeWithSingleRetry(String version, Map<String, Object> features) {
        ModelRegistry.ModelEndpoint endpoint = modelRegistry.get(version);
        String url = endpoint.url() + "/predict";
        Map<String, Object> body = Map.of("features", features);

        try {
            return postCanonical(url, version, body);
        } catch (Exception first) {
            if (!isRetryable(first)) {
                throw first instanceof RuntimeException re ? re : new RuntimeException(first);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(ie);
            }
            return postCanonical(url, version, body);
        }
    }

    @SuppressWarnings("unchecked")
    private ModelPrediction postCanonical(String url, String version, Map<String, Object> body) {
        Map<String, Object> resp = restClient.post()
                .uri(url)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(Map.class);
        if (resp == null || !resp.containsKey("prediction")) {
            throw new IllegalStateException("Empty or invalid response from model " + version);
        }
        Object predObj = resp.get("prediction");
        String label = predObj instanceof Number ? null : String.valueOf(predObj);
        Double value = predObj instanceof Number n ? n.doubleValue() : null;
        Map<String, Double> probs = null;
        if (resp.get("probabilities") instanceof Map<?, ?> rawProbs) {
            probs = new LinkedHashMap<>();
            Map<String, Double> target = probs;
            rawProbs.forEach((k, v) -> {
                if (v instanceof Number n) {
                    target.put(String.valueOf(k), n.doubleValue());
                }
            });
        }
        String respVersion = resp.get("model_version") instanceof String s ? s : version;
        return new ModelPrediction(respVersion, label, probs, value);
    }

    private static boolean isRetryable(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof ConnectException) {
                return true;
            }
            if (cur instanceof RestClientResponseException rre && rre.getStatusCode().value() == 503) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    public static class PrimaryUnavailableException extends RuntimeException {
        public PrimaryUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
