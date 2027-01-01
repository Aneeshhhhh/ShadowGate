package dev.aneesh.shadowgate.worker.audit;

import dev.aneesh.shadowgate.common.event.PredictionAuditEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.util.List;

@Repository
public class AuditRepository {

    private static final String INSERT_SQL = """
            INSERT INTO inference_requests (
                request_id, primary_version, feature_hash, features,
                primary_output, primary_label, primary_score,
                primary_lat_ms, cache_hit, status, shadowed, created_at
            ) VALUES (?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (request_id) DO NOTHING
            """;

    private final JdbcTemplate jdbcTemplate;
    private final JsonMapper jsonMapper;

    public AuditRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.jsonMapper = JsonMapper.builder().build();
    }

    public void batchInsert(List<PredictionAuditEvent> events) {
        if (events.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(INSERT_SQL, events, events.size(), (ps, e) -> {
            ps.setObject(1, e.requestId());
            ps.setString(2, e.primaryVersion());
            ps.setString(3, e.featureHash());
            ps.setString(4, jsonMapper.writeValueAsString(e.features()));
            ps.setString(5, e.primaryOutput() != null ? jsonMapper.writeValueAsString(e.primaryOutput()) : null);
            ps.setString(6, e.primaryOutput() != null ? e.primaryOutput().label() : null);
            if (e.primaryScore() != null) {
                ps.setDouble(7, e.primaryScore());
            } else {
                ps.setNull(7, java.sql.Types.DOUBLE);
            }
            ps.setInt(8, e.primaryLatencyMs());
            ps.setBoolean(9, e.cacheHit());
            ps.setString(10, e.status());
            ps.setBoolean(11, e.shadowed());
            ps.setTimestamp(12, Timestamp.from(e.createdAt()));
        });
    }
}
