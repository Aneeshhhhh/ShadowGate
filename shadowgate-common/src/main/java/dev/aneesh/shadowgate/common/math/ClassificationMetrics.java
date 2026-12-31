package dev.aneesh.shadowgate.common.math;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Pure classification metrics computed over paired (predicted, actual) labels.
 */
public final class ClassificationMetrics {

    private ClassificationMetrics() {
    }

    public record BinaryResult(
            int total,
            int tp,
            int fp,
            int tn,
            int fn,
            double accuracy,
            double precision,
            double recall,
            double f1,
            double macroF1
    ) {
    }

    public static BinaryResult binary(List<String> predicted, List<String> actual, String positiveLabel) {
        if (predicted.size() != actual.size()) {
            throw new IllegalArgumentException("predicted and actual must have the same size");
        }
        int n = predicted.size();
        int tp = 0, fp = 0, tn = 0, fn = 0;

        for (int i = 0; i < n; i++) {
            boolean pPos = positiveLabel.equals(predicted.get(i));
            boolean aPos = positiveLabel.equals(actual.get(i));
            if (pPos && aPos) tp++;
            else if (pPos) fp++;
            else if (aPos) fn++;
            else tn++;
        }

        double accuracy = n == 0 ? 0.0 : (double) (tp + tn) / n;
        double precision = safeDiv(tp, tp + fp);
        double recall = safeDiv(tp, tp + fn);
        double f1 = safeDiv(2.0 * precision * recall, precision + recall);

        double negPrecision = safeDiv(tn, tn + fn);
        double negRecall = safeDiv(tn, tn + fp);
        double negF1 = safeDiv(2.0 * negPrecision * negRecall, negPrecision + negRecall);
        double macroF1 = 0.5 * (f1 + negF1);

        return new BinaryResult(n, tp, fp, tn, fn, accuracy, precision, recall, f1, macroF1);
    }

    public static double macroF1(List<String> predicted, List<String> actual) {
        if (predicted.size() != actual.size()) {
            throw new IllegalArgumentException("predicted and actual must have the same size");
        }
        if (predicted.isEmpty()) {
            return 0.0;
        }
        Set<String> classes = new TreeSet<>(actual);
        classes.addAll(predicted);
        double sum = 0.0;
        for (String cls : classes) {
            sum += binary(predicted, actual, cls).f1();
        }
        return sum / classes.size();
    }

    private static double safeDiv(double num, double den) {
        return den == 0.0 ? 0.0 : num / den;
    }
}
