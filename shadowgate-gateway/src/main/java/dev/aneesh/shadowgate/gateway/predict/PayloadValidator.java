package dev.aneesh.shadowgate.gateway.predict;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class PayloadValidator {

    private final int maxFeatures;
    private final int maxStringLength;

    public PayloadValidator(
            @Value("${shadowgate.limits.max-features:256}") int maxFeatures,
            @Value("${shadowgate.limits.max-string-length:1024}") int maxStringLength
    ) {
        this.maxFeatures = maxFeatures;
        this.maxStringLength = maxStringLength;
    }

    public void validate(Map<String, Object> features) {
        if (features == null || features.isEmpty()) {
            throw new IllegalArgumentException("features must be a non-empty object");
        }
        if (features.size() > maxFeatures) {
            throw new IllegalArgumentException("features exceeds max count of " + maxFeatures);
        }
        for (Map.Entry<String, Object> entry : features.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || key.isBlank() || key.length() > 128) {
                throw new IllegalArgumentException("invalid feature key length");
            }
            if (value == null || value instanceof Boolean) {
                continue;
            }
            if (value instanceof String s) {
                if (s.length() > maxStringLength) {
                    throw new IllegalArgumentException("feature '" + key + "' exceeds max string length");
                }
                continue;
            }
            if (value instanceof Number n) {
                double d = n.doubleValue();
                if (Double.isNaN(d) || Double.isInfinite(d)) {
                    throw new IllegalArgumentException("feature '" + key + "' must be finite");
                }
                continue;
            }
            throw new IllegalArgumentException("feature '" + key + "' must be a scalar value");
        }
    }
}
