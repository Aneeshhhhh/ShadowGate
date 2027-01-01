package dev.aneesh.shadowgate.gateway.api;

import dev.aneesh.shadowgate.gateway.config.ModelRegistry;
import dev.aneesh.shadowgate.gateway.config.RoutingConfig;
import dev.aneesh.shadowgate.gateway.config.RoutingConfigStore;
import dev.aneesh.shadowgate.gateway.report.PromotionGate;
import dev.aneesh.shadowgate.gateway.report.ReportService;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/v1/admin")
public class AdminController {

    private static final Logger log = LoggerFactory.getLogger(AdminController.class);

    private static final DefaultRedisScript<Long> UPDATE_ROUTING_LUA = new DefaultRedisScript<>("""
            local cur = tonumber(redis.call('HGET', KEYS[1], 'configVersion') or '0')
            if ARGV[1] ~= '*' and tonumber(ARGV[1]) ~= cur then return -1 end
            for i = 2, #ARGV, 2 do
              if ARGV[i+1] == '' then
                redis.call('HDEL', KEYS[1], ARGV[i])
              else
                redis.call('HSET', KEYS[1], ARGV[i], ARGV[i+1])
              end
            end
            redis.call('HSET', KEYS[1], 'configVersion', cur + 1)
            redis.call('PUBLISH', 'sg:routing:changed', cur + 1)
            return cur + 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RoutingConfigStore routingConfigStore;
    private final ModelRegistry modelRegistry;
    private final ReportService reportService;

    public AdminController(
            StringRedisTemplate redis,
            RoutingConfigStore routingConfigStore,
            ModelRegistry modelRegistry,
            ReportService reportService
    ) {
        this.redis = redis;
        this.routingConfigStore = routingConfigStore;
        this.modelRegistry = modelRegistry;
        this.reportService = reportService;
    }

    public record RoutingUpdateRequest(
            @Nullable String shadowVersion,
            @Nullable Boolean shadowEnabled,
            @Nullable Double sampleRate
    ) {
    }

    @GetMapping("/routing")
    public RoutingConfig getRouting() {
        routingConfigStore.refresh();
        return routingConfigStore.current();
    }

    @PutMapping("/routing")
    public ResponseEntity<?> updateRouting(@RequestBody RoutingUpdateRequest req) {
        routingConfigStore.refresh();
        RoutingConfig cur = routingConfigStore.current();

        List<String> args = new ArrayList<>();
        args.add(String.valueOf(cur.configVersion()));

        if (req.shadowVersion() != null) {
            if (!req.shadowVersion().isEmpty()) {
                if (!modelRegistry.exists(req.shadowVersion())) {
                    return ResponseEntity.badRequest().body(Map.of("error", "unknown shadowVersion"));
                }
                if (req.shadowVersion().equals(cur.primaryVersion())) {
                    return ResponseEntity.badRequest().body(Map.of("error", "shadowVersion cannot equal primaryVersion"));
                }
            }
            args.add("shadowVersion");
            args.add(req.shadowVersion());
        }
        if (req.shadowEnabled() != null) {
            args.add("shadowEnabled");
            args.add(String.valueOf(req.shadowEnabled()));
        }
        if (req.sampleRate() != null) {
            if (req.sampleRate() < 0.0 || req.sampleRate() > 1.0) {
                return ResponseEntity.badRequest().body(Map.of("error", "sampleRate must be in [0, 1]"));
            }
            args.add("sampleRate");
            args.add(String.valueOf(req.sampleRate()));
        }

        Long nextVersion = executeLua(args);
        if (nextVersion == null || nextVersion < 0) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "routing_conflict"));
        }
        routingConfigStore.refresh();
        return ResponseEntity.ok(routingConfigStore.current());
    }

    @PostMapping("/promote/{version}")
    public ResponseEntity<?> promote(
            @PathVariable String version,
            @RequestParam(defaultValue = "false") boolean force
    ) {
        routingConfigStore.refresh();
        RoutingConfig cur = routingConfigStore.current();

        if (!version.equals(cur.shadowVersion())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "version is not the current shadowVersion"));
        }
        if (!force) {
            ReportService.GeneratedReport report = reportService.generateReport(version, Duration.ofHours(1));
            if (report.evaluation().verdict() != PromotionGate.Verdict.PROMOTE_READY) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                        "error", "promotion requires PROMOTE_READY verdict or ?force=true",
                        "verdict", report.evaluation().verdict(),
                        "rules", report.evaluation().rules()
                ));
            }
        } else {
            log.warn("Force-promoting shadow version {} over primary {}", version, cur.primaryVersion());
        }
        List<String> args = List.of(
                String.valueOf(cur.configVersion()),
                "previousPrimaryVersion", cur.primaryVersion(),
                "primaryVersion", version,
                "shadowVersion", "",
                "shadowEnabled", "false"
        );
        Long nextVersion = executeLua(args);
        if (nextVersion == null || nextVersion < 0) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "routing_conflict"));
        }
        routingConfigStore.refresh();
        return ResponseEntity.ok(routingConfigStore.current());
    }

    @PostMapping("/rollback")
    public ResponseEntity<?> rollback() {
        routingConfigStore.refresh();
        RoutingConfig cur = routingConfigStore.current();
        if (cur.previousPrimaryVersion() == null || cur.previousPrimaryVersion().isBlank()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "no previousPrimaryVersion available for rollback"));
        }

        List<String> args = List.of(
                String.valueOf(cur.configVersion()),
                "primaryVersion", cur.previousPrimaryVersion(),
                "previousPrimaryVersion", cur.primaryVersion()
        );
        Long nextVersion = executeLua(args);
        if (nextVersion == null || nextVersion < 0) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "routing_conflict"));
        }
        routingConfigStore.refresh();
        return ResponseEntity.ok(routingConfigStore.current());
    }

    private Long executeLua(List<String> args) {
        return redis.execute(
                UPDATE_ROUTING_LUA,
                List.of(RoutingConfigStore.ROUTING_KEY),
                args.toArray(new Object[0])
        );
    }
}
