package dev.aneesh.shadowgate.common.math;

import dev.aneesh.shadowgate.common.model.ModelPrediction;
import dev.aneesh.shadowgate.common.model.TaskType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class DivergenceCalculatorTest {

    @Test
    void binaryAgreeAndPositiveClassDelta() {
        var v1 = new ModelPrediction("v1", "churn", Map.of("churn", 0.80, "no_churn", 0.20), null);
        var v2 = new ModelPrediction("v2", "churn", Map.of("churn", 0.65, "no_churn", 0.35), null);

        var res = DivergenceCalculator.compute(v1, v2, TaskType.BINARY, "churn", 0.05);
        assertThat(res.agreed()).isTrue();
        assertThat(res.scoreDelta()).isCloseTo(0.15, within(1e-9));
    }

    @Test
    void binaryDisagree() {
        var v1 = new ModelPrediction("v1", "churn", Map.of("churn", 0.70, "no_churn", 0.30), null);
        var v2 = new ModelPrediction("v2", "no_churn", Map.of("churn", 0.40, "no_churn", 0.60), null);

        var res = DivergenceCalculator.compute(v1, v2, TaskType.BINARY, "churn", 0.05);
        assertThat(res.agreed()).isFalse();
        assertThat(res.scoreDelta()).isCloseTo(0.30, within(1e-9));
    }

    @Test
    void multiclassTvdHandlesMissingClasses() {
        var v1 = new ModelPrediction("v1", "a", Map.of("a", 0.6, "b", 0.4), null);
        var v2 = new ModelPrediction("v2", "a", Map.of("a", 0.5, "c", 0.5), null);

        var res = DivergenceCalculator.compute(v1, v2, TaskType.MULTICLASS, "a", 0.05);
        // 0.5 * (|0.6-0.5| + |0.4-0.0| + |0.0-0.5|) = 0.5 * 1.0 = 0.5
        assertThat(res.scoreDelta()).isCloseTo(0.5, within(1e-9));
    }
}
