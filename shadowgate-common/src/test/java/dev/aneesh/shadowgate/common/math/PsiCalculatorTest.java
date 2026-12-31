package dev.aneesh.shadowgate.common.math;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class PsiCalculatorTest {

    @Test
    void identicalDistributionsHaveZeroPsi() {
        List<Double> scores = Collections.nCopies(120, 0.25);
        Double psi = PsiCalculator.binaryPsi(scores, scores, 100);
        assertThat(psi).isNotNull().isCloseTo(0.0, within(1e-9));
    }

    @Test
    void returnsNullBelowMinimumSamples() {
        List<Double> scores = Collections.nCopies(50, 0.5);
        assertThat(PsiCalculator.binaryPsi(scores, scores, 100)).isNull();
    }

    @Test
    void shiftedDistributionProducesPositivePsiWithoutNaN() {
        List<Double> expected = Collections.nCopies(100, 0.1);
        List<Double> actual = Collections.nCopies(100, 0.9);
        Double psi = PsiCalculator.binaryPsi(expected, actual, 100);
        assertThat(psi).isNotNull().isFinite().isGreaterThan(0.25);
    }
}
