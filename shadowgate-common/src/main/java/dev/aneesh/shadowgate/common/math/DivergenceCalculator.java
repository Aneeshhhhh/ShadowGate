package dev.aneesh.shadowgate.common.math;

import dev.aneesh.shadowgate.common.model.ModelPrediction;
import dev.aneesh.shadowgate.common.model.TaskType;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Pure divergence math comparing primary (v1) and shadow (v2) predictions.
 */
public final class DivergenceCalculator {

    private static final double EPS = 1e-6;

    private DivergenceCalculator() {
    }

    public record DivergenceResult(
            boolean agreed,
            @Nullable Double primaryScore,
            @Nullable Double shadowScore,
            @Nullable Double scoreDelta,
            @Nullable Double relDelta
    ) {
    }

    public static @Nullable Double extractScore(ModelPrediction prediction, TaskType taskType, String positiveLabel) {
        if (taskType == TaskType.REGRESSION) {
            return prediction.value();
        }
        Map<String, Double> probs = prediction.probabilities();
        if (probs == null || probs.isEmpty()) {
            return null;
        }
        if (taskType == TaskType.BINARY) {
            return probs.get(positiveLabel);
        }
        return prediction.label() != null ? probs.get(prediction.label()) : null;
    }

    public static DivergenceResult compute(
            ModelPrediction primary,
            ModelPrediction shadow,
            TaskType taskType,
            String positiveLabel,
            double regressionTolerance
    ) {
        Double pScore = extractScore(primary, taskType, positiveLabel);
        Double sScore = extractScore(shadow, taskType, positiveLabel);

        return switch (taskType) {
            case BINARY -> {
                boolean agreed = primary.label() != null && primary.label().equals(shadow.label());
                Double delta = (pScore != null && sScore != null) ? Math.abs(pScore - sScore) : null;
                yield new DivergenceResult(agreed, pScore, sScore, delta, null);
            }
            case MULTICLASS -> {
                boolean agreed = primary.label() != null && primary.label().equals(shadow.label());
                Double tvd = (primary.probabilities() != null && shadow.probabilities() != null)
                        ? totalVariationDistance(primary.probabilities(), shadow.probabilities())
                        : null;
                yield new DivergenceResult(agreed, pScore, sScore, tvd, null);
            }
            case REGRESSION -> {
                if (pScore == null || sScore == null) {
                    yield new DivergenceResult(false, pScore, sScore, null, null);
                }
                double absDelta = Math.abs(pScore - sScore);
                double relDelta = absDelta / Math.max(Math.abs(pScore), EPS);
                yield new DivergenceResult(relDelta <= regressionTolerance, pScore, sScore, absDelta, relDelta);
            }
        };
    }

    static double totalVariationDistance(Map<String, Double> p, Map<String, Double> q) {
        Set<String> classes = new HashSet<>(p.keySet());
        classes.addAll(q.keySet());
        double sum = 0.0;
        for (String c : classes) {
            sum += Math.abs(p.getOrDefault(c, 0.0) - q.getOrDefault(c, 0.0));
        }
        return 0.5 * sum;
    }
}
