package dev.aneesh.shadowgate.common.hash;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FeatureCanonicalizerTest {

    @Test
    void keyOrderDoesNotAffectHash() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("age", 42);
        a.put("segment", "retail");

        Map<String, Object> b = new LinkedHashMap<>();
        b.put("segment", "retail");
        b.put("age", 42);

        assertThat(FeatureCanonicalizer.sha256Hex(a)).isEqualTo(FeatureCanonicalizer.sha256Hex(b));
    }

    @Test
    void numericNormalizationMatchesEquivalentNumbers() {
        assertThat(FeatureCanonicalizer.sha256Hex(Map.of("x", 1)))
                .isEqualTo(FeatureCanonicalizer.sha256Hex(Map.of("x", 1.0)))
                .isEqualTo(FeatureCanonicalizer.sha256Hex(Map.of("x", 1.00)));

        assertThat(FeatureCanonicalizer.sha256Hex(Map.of("x", 0)))
                .isEqualTo(FeatureCanonicalizer.sha256Hex(Map.of("x", -0.0)))
                .isEqualTo(FeatureCanonicalizer.sha256Hex(Map.of("x", 0.0)));
    }

    @Test
    void typeTaggingPreventsNumberStringCollision() {
        assertThat(FeatureCanonicalizer.sha256Hex(Map.of("age", 42)))
                .isNotEqualTo(FeatureCanonicalizer.sha256Hex(Map.of("age", "42")));
    }
}
