package dev.aneesh.shadowgate.common.hash;

import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/**
 * Type-safe deterministic canonicalizer and SHA-256 hasher for opaque feature maps.
 * Prevents {"age": 42} ("N:42") from colliding with {"age": "42"} ("S:42"),
 * and normalizes 1 / 1.0 / 1.00 -> "N:1" and 0 / -0.0 / 0.0 -> "N:0".
 */
public final class FeatureCanonicalizer {

    private static final JsonMapper CANONICAL_MAPPER = JsonMapper.builder().build();
    private static final HexFormat HEX = HexFormat.of();

    private FeatureCanonicalizer() {
    }

    public static String canonicalJson(Map<String, Object> features) {
        Map<String, Object> normalized = new TreeMap<>();
        features.forEach((k, v) -> normalized.put(k, normalize(v)));
        return CANONICAL_MAPPER.writeValueAsString(normalized);
    }

    public static String sha256Hex(Map<String, Object> features) {
        return sha256Hex(canonicalJson(features).getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HEX.formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }

    static Object normalize(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            BigDecimal bd = new BigDecimal(n.toString());
            BigDecimal clean = bd.compareTo(BigDecimal.ZERO) == 0 ? BigDecimal.ZERO : bd.stripTrailingZeros();
            return "N:" + clean.toPlainString();
        }
        if (v instanceof Boolean b) {
            return "B:" + b;
        }
        return "S:" + v;
    }
}
