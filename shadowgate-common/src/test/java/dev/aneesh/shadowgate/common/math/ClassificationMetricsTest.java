package dev.aneesh.shadowgate.common.math;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ClassificationMetricsTest {

    @Test
    void computesBinaryConfusionAndF1() {
        List<String> predicted = List.of("churn", "churn", "no_churn", "no_churn");
        List<String> actual = List.of("churn", "no_churn", "churn", "no_churn");

        var res = ClassificationMetrics.binary(predicted, actual, "churn");
        assertThat(res.tp()).isEqualTo(1);
        assertThat(res.fp()).isEqualTo(1);
        assertThat(res.fn()).isEqualTo(1);
        assertThat(res.tn()).isEqualTo(1);
        assertThat(res.accuracy()).isCloseTo(0.5, within(1e-9));
        assertThat(res.f1()).isCloseTo(0.5, within(1e-9));
        assertThat(res.macroF1()).isCloseTo(0.5, within(1e-9));
    }
}
