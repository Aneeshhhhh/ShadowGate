package dev.aneesh.shadowgate.common.event;

import dev.aneesh.shadowgate.common.model.ModelPrediction;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record PredictionAuditEvent(
        int schemaVersion,
        UUID requestId,
        String primaryVersion,
        String featureHash,
        Map<String, Object> features,
        @Nullable ModelPrediction primaryOutput,
        @Nullable Double primaryScore,
        int primaryLatencyMs,
        boolean cacheHit,
        String status,
        Instant createdAt,
        boolean shadowed
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
}
