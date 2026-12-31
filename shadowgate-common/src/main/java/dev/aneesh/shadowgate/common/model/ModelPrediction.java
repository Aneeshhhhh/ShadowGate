package dev.aneesh.shadowgate.common.model;

import org.jspecify.annotations.Nullable;

import java.util.Map;

public record ModelPrediction(
        String modelVersion,
        @Nullable String label,
        @Nullable Map<String, Double> probabilities,
        @Nullable Double value
) {
}
