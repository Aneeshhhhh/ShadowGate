package dev.aneesh.shadowgate.gateway.config;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class RoutingConfigStore {

    public static final String ROUTING_KEY = "sg:routing";
    public static final String ROUTING_CHANNEL = "sg:routing:changed";

    private static final Logger log = LoggerFactory.getLogger(RoutingConfigStore.class);

    private final StringRedisTemplate redis;
    private final AtomicReference<RoutingConfig> snapshot;

    public RoutingConfigStore(
            StringRedisTemplate redis,
            MeterRegistry meterRegistry,
            @Value("${shadowgate.routing-defaults.primary-version:v1}") String primaryVersion,
            @Value("${shadowgate.routing-defaults.shadow-version:v2}") String shadowVersion,
            @Value("${shadowgate.routing-defaults.shadow-enabled:false}") boolean shadowEnabled,
            @Value("${shadowgate.routing-defaults.sample-rate:0.0}") double sampleRate
    ) {
        this.redis = redis;
        this.snapshot = new AtomicReference<>(new RoutingConfig(
                primaryVersion,
                shadowVersion,
                shadowEnabled,
                sampleRate,
                0L,
                null
        ));
        meterRegistry.gauge("shadowgate_routing_config_version", snapshot, ref -> ref.get().configVersion());
    }

    public RoutingConfig current() {
        return snapshot.get();
    }

    public void setLocal(RoutingConfig config) {
        snapshot.set(config);
    }

    @Scheduled(fixedDelay = 2000)
    public void refresh() {
        try {
            Map<Object, Object> entries = redis.opsForHash().entries(ROUTING_KEY);
            if (entries.isEmpty()) {
                return;
            }
            RoutingConfig cur = snapshot.get();
            String primary = str(entries.get("primaryVersion"), cur.primaryVersion());
            String shadow = entries.containsKey("shadowVersion") ? str(entries.get("shadowVersion"), null) : null;
            boolean enabled = Boolean.parseBoolean(str(entries.get("shadowEnabled"), String.valueOf(cur.shadowEnabled())));
            double sampleRate = Double.parseDouble(str(entries.get("sampleRate"), String.valueOf(cur.sampleRate())));
            long version = Long.parseLong(str(entries.get("configVersion"), "0"));
            String prevPrimary = entries.containsKey("previousPrimaryVersion")
                    ? str(entries.get("previousPrimaryVersion"), null)
                    : null;

            snapshot.set(new RoutingConfig(primary, shadow, enabled, sampleRate, version, prevPrimary));
        } catch (Exception e) {
            log.debug("Failed to refresh routing config from Redis, keeping snapshot: {}", e.getMessage());
        }
    }

    private static String str(Object val, String fallback) {
        if (val == null) {
            return fallback;
        }
        String s = val.toString();
        return s.isEmpty() ? fallback : s;
    }
}
