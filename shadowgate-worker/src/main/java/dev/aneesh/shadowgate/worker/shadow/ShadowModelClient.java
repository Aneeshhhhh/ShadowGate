package dev.aneesh.shadowgate.worker.shadow;

import dev.aneesh.shadowgate.common.model.EvalStatus;
import dev.aneesh.shadowgate.common.model.ModelPrediction;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Shadow model client decorated with Bulkhead -> CircuitBreaker -> HTTP (500ms timeout).
 * Per invariant I5, v2 failures are MEASURED and persisted, never retried.
 */
@Component
public class ShadowModelClient {

    public record ShadowCallOutcome(
            EvalStatus status,
            @Nullable ModelPrediction prediction,
            @Nullable Integer latencyMs,
            @Nullable Integer httpStatus,
            @Nullable String errorMessage
    ) {
    }

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;
    private final MeterRegistry meterRegistry;
    private final int timeoutMs;

    public ShadowModelClient(
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry,
            MeterRegistry meterRegistry,
            @Value("${shadowgate.shadow.request-timeout:500ms}") Duration requestTimeout
    ) {
        this.meterRegistry = meterRegistry;
        this.timeoutMs = (int) requestTimeout.toMillis();

        HttpClient jdkClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(150))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdkClient);
        factory.setReadTimeout(requestTimeout);
        this.restClient = RestClient.builder().requestFactory(factory).build();

        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                .minimumNumberOfCalls(10)
                .failureRateThreshold(50)
                .slowCallDurationThreshold(requestTimeout)
                .slowCallRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(5)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build();
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker("shadowModel", cbConfig);

        BulkheadConfig bhConfig = BulkheadConfig.custom()
                .maxConcurrentCalls(20)
                .maxWaitDuration(Duration.ZERO)
                .build();
        this.bulkhead = bulkheadRegistry.bulkhead("shadowModel", bhConfig);
    }

    public ShadowCallOutcome callShadow(String url, String version, Map<String, Object> features) {
        long startNanos = System.nanoTime();
        try {
            ShadowCallOutcome outcome = bulkhead.executeSupplier(
                    () -> circuitBreaker.executeSupplier(() -> invoke(url, version, features, startNanos))
            );
            recordMetric(version, outcome.status().name(), startNanos);
            return outcome;
        } catch (BulkheadFullException e) {
            recordMetric(version, EvalStatus.BULKHEAD_REJECTED.name(), startNanos);
            return new ShadowCallOutcome(EvalStatus.BULKHEAD_REJECTED, null, null, null, "bulkhead_full");
        } catch (CallNotPermittedException e) {
            meterRegistry.counter("shadowgate_shadow_circuit_skipped_total").increment();
            recordMetric(version, EvalStatus.CIRCUIT_OPEN.name(), startNanos);
            return new ShadowCallOutcome(EvalStatus.CIRCUIT_OPEN, null, null, null, "circuit_open");
        } catch (Exception e) {
            int latMs = (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            if (isTimeout(e)) {
                recordMetric(version, EvalStatus.TIMEOUT.name(), startNanos);
                return new ShadowCallOutcome(EvalStatus.TIMEOUT, null, Math.min(latMs, timeoutMs), null, e.getMessage());
            }
            Integer httpStatus = e instanceof RestClientResponseException rre ? rre.getStatusCode().value() : null;
            recordMetric(version, EvalStatus.ERROR.name(), startNanos);
            return new ShadowCallOutcome(EvalStatus.ERROR, null, latMs, httpStatus, e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private ShadowCallOutcome invoke(String url, String version, Map<String, Object> features, long startNanos) {
        Map<String, Object> resp = restClient.post()
                .uri(url + "/predict")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("features", features))
                .retrieve()
                .body(Map.class);
        int latMs = (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        if (resp == null || !resp.containsKey("prediction")) {
            return new ShadowCallOutcome(EvalStatus.INVALID_RESPONSE, null, latMs, 200, "missing prediction field");
        }
        Object predObj = resp.get("prediction");
        String label = predObj instanceof Number ? null : String.valueOf(predObj);
        Double value = predObj instanceof Number n ? n.doubleValue() : null;
        Map<String, Double> probs = null;
        if (resp.get("probabilities") instanceof Map<?, ?> raw) {
            probs = new LinkedHashMap<>();
            Map<String, Double> target = probs;
            raw.forEach((k, v) -> {
                if (v instanceof Number n) {
                    target.put(String.valueOf(k), n.doubleValue());
                }
            });
        }
        String respVersion = resp.get("model_version") instanceof String s ? s : version;
        return new ShadowCallOutcome(
                EvalStatus.SUCCESS,
                new ModelPrediction(respVersion, label, probs, value),
                latMs,
                200,
                null
        );
    }

    private void recordMetric(String version, String outcome, long startNanos) {
        meterRegistry.timer("shadowgate_model_call_seconds",
                        "model_version", version, "role", "shadow", "outcome", outcome)
                .record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
    }

    private static boolean isTimeout(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof HttpTimeoutException || cur instanceof java.net.SocketTimeoutException) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }
}
