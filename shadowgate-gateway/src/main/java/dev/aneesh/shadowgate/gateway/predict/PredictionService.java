package dev.aneesh.shadowgate.gateway.predict;

import dev.aneesh.shadowgate.common.event.PredictionAuditEvent;
import dev.aneesh.shadowgate.common.event.ShadowEvaluationTask;
import dev.aneesh.shadowgate.common.hash.FeatureCanonicalizer;
import dev.aneesh.shadowgate.common.math.DivergenceCalculator;
import dev.aneesh.shadowgate.common.model.ModelPrediction;
import dev.aneesh.shadowgate.common.model.TaskType;
import dev.aneesh.shadowgate.gateway.cache.PredictionCache;
import dev.aneesh.shadowgate.gateway.config.RoutingConfig;
import dev.aneesh.shadowgate.gateway.config.RoutingConfigStore;
import dev.aneesh.shadowgate.gateway.model.ModelClient;
import dev.aneesh.shadowgate.gateway.publish.EventPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

@Service
public class PredictionService {

    private final PayloadValidator validator;
    private final PredictionCache cache;
    private final ModelClient modelClient;
    private final RoutingConfigStore routingConfigStore;
    private final EventPublisher eventPublisher;
    private final MeterRegistry meterRegistry;
    private final TaskType taskType;
    private final String positiveLabel;

    public PredictionService(
            PayloadValidator validator,
            PredictionCache cache,
            ModelClient modelClient,
            RoutingConfigStore routingConfigStore,
            EventPublisher eventPublisher,
            MeterRegistry meterRegistry,
            @Value("${shadowgate.task.type:BINARY}") TaskType taskType,
            @Value("${shadowgate.task.positive-label:churn}") String positiveLabel
    ) {
        this.validator = validator;
        this.cache = cache;
        this.modelClient = modelClient;
        this.routingConfigStore = routingConfigStore;
        this.eventPublisher = eventPublisher;
        this.meterRegistry = meterRegistry;
        this.taskType = taskType;
        this.positiveLabel = positiveLabel;
    }

    public record PredictionResult(
            UUID requestId,
            ModelPrediction prediction,
            boolean cacheHit,
            boolean shadowed
    ) {
    }

    public PredictionResult predict(UUID requestId, Map<String, Object> features) {
        long handlerStartNanos = System.nanoTime();
        validator.validate(features);

        RoutingConfig cfg = routingConfigStore.current();
        String primaryVersion = cfg.primaryVersion();
        String featureHash = FeatureCanonicalizer.sha256Hex(features);

        long modelCallNanos = 0L;
        boolean cacheHit = false;
        ModelPrediction prediction;

        Optional<ModelPrediction> cached = cache.get(primaryVersion, featureHash);
        if (cached.isPresent()) {
            prediction = cached.get();
            cacheHit = true;
        } else {
            long modelStart = System.nanoTime();
            try {
                prediction = modelClient.callPrimary(primaryVersion, features);
            } catch (RuntimeException ex) {
                modelCallNanos = System.nanoTime() - modelStart;
                int latMs = (int) TimeUnit.NANOSECONDS.toMillis(modelCallNanos);
                meterRegistry.timer("shadowgate_predict_seconds",
                                "cache", "miss", "outcome", "error")
                        .record(System.nanoTime() - handlerStartNanos, TimeUnit.NANOSECONDS);
                eventPublisher.publish(EventPublisher.TOPIC_AUDIT, requestId.toString(),
                        new PredictionAuditEvent(
                                PredictionAuditEvent.CURRENT_SCHEMA_VERSION,
                                requestId, primaryVersion, featureHash, features,
                                null, null, latMs, false, "PRIMARY_ERROR",
                                Instant.now(), false
                        ));
                throw ex;
            }
            modelCallNanos = System.nanoTime() - modelStart;
            cache.putAsync(primaryVersion, featureHash, prediction);
        }

        boolean shadowed = cfg.shadowEnabled()
                && cfg.shadowVersion() != null
                && !cfg.shadowVersion().isBlank()
                && ThreadLocalRandom.current().nextDouble() < cfg.sampleRate();

        Instant now = Instant.now();
        int primaryLatMs = (int) TimeUnit.NANOSECONDS.toMillis(modelCallNanos);
        Double primaryScore = DivergenceCalculator.extractScore(prediction, taskType, positiveLabel);

        eventPublisher.publish(EventPublisher.TOPIC_AUDIT, requestId.toString(),
                new PredictionAuditEvent(
                        PredictionAuditEvent.CURRENT_SCHEMA_VERSION,
                        requestId, primaryVersion, featureHash, features,
                        prediction, primaryScore, primaryLatMs, cacheHit, "OK",
                        now, shadowed
                ));

        if (shadowed) {
            meterRegistry.counter("shadowgate_shadow_sampled_total", "shadow_version", cfg.shadowVersion()).increment();
            eventPublisher.publish(EventPublisher.TOPIC_SHADOW, requestId.toString(),
                    new ShadowEvaluationTask(
                            ShadowEvaluationTask.CURRENT_SCHEMA_VERSION,
                            requestId, cfg.shadowVersion(), primaryVersion,
                            features, prediction, primaryLatMs, cacheHit, now
                    ));
        }

        long totalNanos = System.nanoTime() - handlerStartNanos;
        long overheadNanos = Math.max(0L, totalNanos - modelCallNanos);
        meterRegistry.timer("shadowgate_predict_seconds",
                        "cache", cacheHit ? "hit" : "miss", "outcome", "ok")
                .record(totalNanos, TimeUnit.NANOSECONDS);
        meterRegistry.timer("shadowgate_gateway_overhead_seconds")
                .record(overheadNanos, TimeUnit.NANOSECONDS);

        return new PredictionResult(requestId, prediction, cacheHit, shadowed);
    }
}
