package dev.aneesh.shadowgate.common.math;

import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Population Stability Index (PSI) for comparing v1 (expected, Q) vs v2 (actual, P) output distributions.
 */
public final class PsiCalculator {

    public static final double EPSILON = 1e-4;
    public static final int DEFAULT_MIN_SAMPLES = 100;
    public static final int BINARY_BINS = 10;

    private PsiCalculator() {
    }

    /**
     * Binary probability PSI using 10 equal-width bins over [0, 1]. Value 1.0 falls in the last bin.
     */
    public static @Nullable Double binaryPsi(List<Double> expectedScores, List<Double> actualScores, int minSamples) {
        if (expectedScores.size() < minSamples || actualScores.size() < minSamples) {
            return null;
        }
        double[] qCounts = new double[BINARY_BINS];
        double[] pCounts = new double[BINARY_BINS];

        for (double s : expectedScores) {
            qCounts[binIndex(s)]++;
        }
        for (double s : actualScores) {
            pCounts[binIndex(s)]++;
        }

        double qTotal = expectedScores.size();
        double pTotal = actualScores.size();
        double psi = 0.0;
        for (int i = 0; i < BINARY_BINS; i++) {
            double q = qCounts[i] / qTotal;
            double p = pCounts[i] / pTotal;
            psi += (p - q) * Math.log((p + EPSILON) / (q + EPSILON));
        }
        return psi;
    }

    /**
     * Label-only / multi-class PSI using class label proportions.
     */
    public static @Nullable Double categoricalPsi(List<String> expectedLabels, List<String> actualLabels, int minSamples) {
        if (expectedLabels.size() < minSamples || actualLabels.size() < minSamples) {
            return null;
        }
        Map<String, Integer> qCounts = new HashMap<>();
        Map<String, Integer> pCounts = new HashMap<>();
        Set<String> allLabels = new HashSet<>();

        for (String l : expectedLabels) {
            qCounts.merge(l, 1, Integer::sum);
            allLabels.add(l);
        }
        for (String l : actualLabels) {
            pCounts.merge(l, 1, Integer::sum);
            allLabels.add(l);
        }

        double qTotal = expectedLabels.size();
        double pTotal = actualLabels.size();
        double psi = 0.0;
        for (String label : allLabels) {
            double q = qCounts.getOrDefault(label, 0) / qTotal;
            double p = pCounts.getOrDefault(label, 0) / pTotal;
            psi += (p - q) * Math.log((p + EPSILON) / (q + EPSILON));
        }
        return psi;
    }

    private static int binIndex(double score) {
        double clamped = Math.max(0.0, Math.min(1.0, score));
        int idx = (int) (clamped * BINARY_BINS);
        return Math.min(idx, BINARY_BINS - 1);
    }
}
