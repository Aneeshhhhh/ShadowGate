package dev.aneesh.shadowgate.common.event;

import dev.aneesh.shadowgate.common.model.ModelPrediction;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record ShadowEvaluationTask(
        int schemaVersion,
        UUID requestId,
        String shadowVersion,
        String primaryVersion,
        Map<String, Object> features,
        ModelPrediction primaryOutput,
        int primaryLatencyMs,
        boolean primaryCacheHit,
        Instant enqueuedAt
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
}
