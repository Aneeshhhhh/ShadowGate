package dev.aneesh.shadowgate.gateway.api;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestController
public class FeedbackController {

    private final JdbcClient jdbcClient;

    public FeedbackController(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public record FeedbackRequest(
            UUID request_id,
            @Nullable String actual_label,
            @Nullable Double actual_value,
            Instant observed_at
    ) {
    }

    @PostMapping("/v1/feedback")
    public ResponseEntity<Map<String, Object>> submit(@RequestBody FeedbackRequest req) {
        if (req.request_id() == null || req.observed_at() == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "request_id and observed_at are required"));
        }
        boolean hasLabel = req.actual_label() != null && !req.actual_label().isBlank();
        boolean hasValue = req.actual_value() != null;
        if (hasLabel == hasValue) {
            return ResponseEntity.badRequest().body(Map.of("error", "provide exactly one of actual_label or actual_value"));
        }
        if (req.observed_at().isAfter(Instant.now().plus(Duration.ofMinutes(5)))) {
            return ResponseEntity.badRequest().body(Map.of("error", "observed_at cannot be > 5 minutes in the future"));
        }

        String storedValue = hasLabel ? req.actual_label() : String.valueOf(req.actual_value());
        jdbcClient.sql("""
                INSERT INTO ground_truth_feedback (request_id, actual_value, observed_at)
                VALUES (?, ?, ?)
                ON CONFLICT (request_id) DO UPDATE
                   SET actual_value = EXCLUDED.actual_value,
                       observed_at = EXCLUDED.observed_at,
                       ingested_at = NOW()
                 WHERE EXCLUDED.observed_at >= ground_truth_feedback.observed_at
                """)
                .param(req.request_id())
                .param(storedValue)
                .param(Timestamp.from(req.observed_at()))
                .update();

        return ResponseEntity.accepted().body(Map.of(
                "request_id", req.request_id().toString(),
                "status", "accepted"
        ));
    }
}
