package dev.aneesh.shadowgate.gateway.cache;

import dev.aneesh.shadowgate.common.model.ModelPrediction;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.Optional;

@Component
public class PredictionCache {

    private static final Logger log = LoggerFactory.getLogger(PredictionCache.class);

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;
    private final MeterRegistry meterRegistry;
    private final Duration ttl;
    private final boolean enabled;

    public PredictionCache(
            StringRedisTemplate redis,
            MeterRegistry meterRegistry,
            @Value("${shadowgate.cache.ttl:300s}") Duration ttl,
            @Value("${shadowgate.cache.enabled:true}") boolean enabled
    ) {
        this.redis = redis;
        this.jsonMapper = JsonMapper.builder().build();
        this.meterRegistry = meterRegistry;
        this.ttl = ttl;
        this.enabled = enabled;
    }

    public Optional<ModelPrediction> get(String modelVersion, String featureHash) {
        if (!enabled) {
            return Optional.empty();
        }
        String key = key(modelVersion, featureHash);
        try {
            String raw = redis.opsForValue().get(key);
            if (raw == null) {
                meterRegistry.counter("shadowgate_cache_requests_total", "result", "miss").increment();
                return Optional.empty();
            }
            meterRegistry.counter("shadowgate_cache_requests_total", "result", "hit").increment();
            return Optional.of(jsonMapper.readValue(raw, ModelPrediction.class));
        } catch (Exception e) {
            meterRegistry.counter("shadowgate_cache_requests_total", "result", "error").increment();
            meterRegistry.counter("shadowgate_cache_errors_total").increment();
            log.debug("Redis cache GET failed open for key={}: {}", key, e.getMessage());
            return Optional.empty();
        }
    }

    public void putAsync(String modelVersion, String featureHash, ModelPrediction prediction) {
        if (!enabled) {
            return;
        }
        String key = key(modelVersion, featureHash);
        Thread.startVirtualThread(() -> {
            try {
                String json = jsonMapper.writeValueAsString(prediction);
                redis.opsForValue().set(key, json, ttl);
            } catch (Exception e) {
                meterRegistry.counter("shadowgate_cache_errors_total").increment();
                log.debug("Redis cache SET failed for key={}: {}", key, e.getMessage());
            }
        });
    }

    private static String key(String modelVersion, String featureHash) {
        return "pred:" + modelVersion + ":" + featureHash;
    }
}
