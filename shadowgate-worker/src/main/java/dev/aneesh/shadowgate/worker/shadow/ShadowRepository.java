package dev.aneesh.shadowgate.worker.shadow;

import dev.aneesh.shadowgate.common.model.EvalStatus;
import dev.aneesh.shadowgate.common.model.ModelPrediction;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.UUID;

@Repository
public class ShadowRepository {

    private final JdbcClient jdbcClient;
    private final JsonMapper jsonMapper;

    public ShadowRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
        this.jsonMapper = JsonMapper.builder().build();
    }

    public boolean exists(UUID requestId, String shadowVersion) {
        return jdbcClient.sql("SELECT 1 FROM shadow_evaluations WHERE request_id = ? AND shadow_version = ? LIMIT 1")
                .param(requestId)
                .param(shadowVersion)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    public void insert(
            UUID requestId,
            String shadowVersion,
            String primaryVersion,
            EvalStatus status,
            @Nullable ModelPrediction shadowOutput,
            @Nullable Double shadowScore,
            @Nullable Integer shadowLatMs,
            @Nullable Integer httpStatus,
            @Nullable String errorMessage,
            @Nullable Boolean isAgreed,
            @Nullable Double scoreDelta,
            @Nullable Double relDelta,
            Instant enqueuedAt
    ) {
        String outputJson = shadowOutput != null ? jsonMapper.writeValueAsString(shadowOutput) : null;
        String label = shadowOutput != null ? shadowOutput.label() : null;
        String truncatedError = errorMessage != null && errorMessage.length() > 512
                ? errorMessage.substring(0, 512)
                : errorMessage;

        jdbcClient.sql("""
                INSERT INTO shadow_evaluations (
                    request_id, shadow_version, primary_version, status,
                    shadow_output, shadow_label, shadow_score, shadow_lat_ms,
                    http_status, error_message, is_agreed, score_delta, rel_delta, enqueued_at
                ) VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (request_id, shadow_version) DO NOTHING
                """)
                .param(requestId)
                .param(shadowVersion)
                .param(primaryVersion)
                .param(status.name())
                .param(new SqlParameterValue(Types.VARCHAR, outputJson))
                .param(new SqlParameterValue(Types.VARCHAR, label))
                .param(new SqlParameterValue(Types.DOUBLE, shadowScore))
                .param(new SqlParameterValue(Types.INTEGER, shadowLatMs))
                .param(new SqlParameterValue(Types.INTEGER, httpStatus))
                .param(new SqlParameterValue(Types.VARCHAR, truncatedError))
                .param(new SqlParameterValue(Types.BOOLEAN, isAgreed))
                .param(new SqlParameterValue(Types.DOUBLE, scoreDelta))
                .param(new SqlParameterValue(Types.DOUBLE, relDelta))
                .param(Timestamp.from(enqueuedAt))
                .update();
    }
}
