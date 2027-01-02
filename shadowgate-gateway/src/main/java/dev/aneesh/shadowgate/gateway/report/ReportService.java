package dev.aneesh.shadowgate.gateway.report;

import dev.aneesh.shadowgate.common.math.ClassificationMetrics;
import dev.aneesh.shadowgate.common.math.PsiCalculator;
import dev.aneesh.shadowgate.gateway.config.RoutingConfigStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ReportService {

    private final JdbcClient jdbcClient;
    private final RoutingConfigStore routingConfigStore;
    private final PromotionGate.GateConfig gateConfig;
    private final String positiveLabel;

    public ReportService(
            JdbcClient jdbcClient,
            RoutingConfigStore routingConfigStore,
            @Value("${shadowgate.task.positive-label:churn}") String positiveLabel,
            @Value("${shadowgate.gate.min-samples:500}") long minSamples,
            @Value("${shadowgate.gate.max-error-rate:0.01}") double maxErrorRate,
            @Value("${shadowgate.gate.max-circuit-open-ratio:0.05}") double maxCircuitOpenRatio,
            @Value("${shadowgate.gate.max-latency-p99-ratio:1.25}") double maxLatencyP99Ratio,
            @Value("${shadowgate.gate.max-psi:0.25}") double maxPsi,
            @Value("${shadowgate.gate.warn-psi:0.10}") double warnPsi,
            @Value("${shadowgate.gate.min-labels:200}") long minLabels,
            @Value("${shadowgate.gate.quality-tolerance:0.0}") double qualityTolerance
    ) {
        this.jdbcClient = jdbcClient;
        this.routingConfigStore = routingConfigStore;
        this.positiveLabel = positiveLabel;
        this.gateConfig = new PromotionGate.GateConfig(
                minSamples, maxErrorRate, maxCircuitOpenRatio,
                maxLatencyP99Ratio, maxPsi, warnPsi, minLabels, qualityTolerance
        );
    }

    public record GeneratedReport(PromotionGate.GateEvaluation evaluation, Map<String, Object> body) {
    }

    public GeneratedReport generateReport(String version, Duration window) {
        String intervalSeconds = window.toSeconds() + " seconds";

        Map<String, Long> statusCounts = new LinkedHashMap<>();
        jdbcClient.sql("""
                SELECT s.status, COUNT(*) AS cnt
                FROM shadow_evaluations s
                JOIN inference_requests r USING (request_id)
                WHERE s.shadow_version = ?
                  AND s.evaluated_at >= NOW() - (?::interval)
                GROUP BY s.status
                """)
                .param(version)
                .param(intervalSeconds)
                .query((rs, rowNum) -> {
                    statusCounts.put(rs.getString("status"), rs.getLong("cnt"));
                    return null;
                })
                .list();

        long sampleCount = statusCounts.values().stream().mapToLong(Long::longValue).sum();
        long success = statusCounts.getOrDefault("SUCCESS", 0L);
        long errors = statusCounts.getOrDefault("ERROR", 0L)
                + statusCounts.getOrDefault("TIMEOUT", 0L)
                + statusCounts.getOrDefault("INVALID_RESPONSE", 0L);
        long circuitOpen = statusCounts.getOrDefault("CIRCUIT_OPEN", 0L);
        long denom = success + errors;
        double errorRate = denom == 0 ? 0.0 : (double) errors / denom;

        double[] v1Lat = queryPercentiles("""
                SELECT percentile_cont(0.50) WITHIN GROUP (ORDER BY r.primary_lat_ms) AS p50,
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY r.primary_lat_ms) AS p95,
                       percentile_cont(0.99) WITHIN GROUP (ORDER BY r.primary_lat_ms) AS p99
                FROM shadow_evaluations s
                JOIN inference_requests r USING (request_id)
                WHERE s.shadow_version = ?
                  AND s.evaluated_at >= NOW() - (?::interval)
                  AND r.cache_hit = FALSE
                """, version, intervalSeconds);

        double[] v2Lat = queryPercentiles("""
                SELECT percentile_cont(0.50) WITHIN GROUP (ORDER BY s.shadow_lat_ms) AS p50,
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY s.shadow_lat_ms) AS p95,
                       percentile_cont(0.99) WITHIN GROUP (ORDER BY s.shadow_lat_ms) AS p99
                FROM shadow_evaluations s
                JOIN inference_requests r USING (request_id)
                WHERE s.shadow_version = ?
                  AND s.evaluated_at >= NOW() - (?::interval)
                  AND s.status = 'SUCCESS'
                """, version, intervalSeconds);

        Double v1P99 = v1Lat != null ? v1Lat[2] : null;
        Double v2P99 = v2Lat != null ? v2Lat[2] : null;

        Map<String, Object> divStats = jdbcClient.sql("""
                SELECT AVG(s.is_agreed::int) AS agreement_rate,
                       AVG(s.score_delta) AS mean_score_delta,
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY s.score_delta) AS p95_score_delta
                FROM shadow_evaluations s
                JOIN inference_requests r USING (request_id)
                WHERE s.shadow_version = ?
                  AND s.evaluated_at >= NOW() - (?::interval)
                  AND s.status = 'SUCCESS'
                """)
                .param(version)
                .param(intervalSeconds)
                .query((rs, rowNum) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("agreement_rate", rs.getObject("agreement_rate"));
                    m.put("mean_score_delta", rs.getObject("mean_score_delta"));
                    m.put("p95_score_delta", rs.getObject("p95_score_delta"));
                    return m;
                })
                .single();

        List<Double> pScores = new ArrayList<>();
        List<Double> sScores = new ArrayList<>();
        jdbcClient.sql("""
                SELECT r.primary_score, s.shadow_score
                FROM shadow_evaluations s
                JOIN inference_requests r USING (request_id)
                WHERE s.shadow_version = ?
                  AND s.evaluated_at >= NOW() - (?::interval)
                  AND s.status = 'SUCCESS'
                  AND r.primary_score IS NOT NULL
                  AND s.shadow_score IS NOT NULL
                """)
                .param(version)
                .param(intervalSeconds)
                .query((rs, rowNum) -> {
                    pScores.add(rs.getDouble("primary_score"));
                    sScores.add(rs.getDouble("shadow_score"));
                    return null;
                })
                .list();

        Double psi = PsiCalculator.binaryPsi(pScores, sScores, PsiCalculator.DEFAULT_MIN_SAMPLES);

        List<String> v1Labels = new ArrayList<>();
        List<String> v2Labels = new ArrayList<>();
        List<String> actualLabels = new ArrayList<>();
        jdbcClient.sql("""
                SELECT r.primary_label, s.shadow_label, f.actual_value
                FROM shadow_evaluations s
                JOIN inference_requests r USING (request_id)
                JOIN ground_truth_feedback f USING (request_id)
                WHERE s.shadow_version = ?
                  AND s.evaluated_at >= NOW() - (?::interval)
                  AND s.status = 'SUCCESS'
                """)
                .param(version)
                .param(intervalSeconds)
                .query((rs, rowNum) -> {
                    v1Labels.add(rs.getString("primary_label"));
                    v2Labels.add(rs.getString("shadow_label"));
                    actualLabels.add(rs.getString("actual_value"));
                    return null;
                })
                .list();

        long labeledCount = actualLabels.size();
        ClassificationMetrics.BinaryResult v1Metrics = labeledCount > 0
                ? ClassificationMetrics.binary(v1Labels, actualLabels, positiveLabel)
                : null;
        ClassificationMetrics.BinaryResult v2Metrics = labeledCount > 0
                ? ClassificationMetrics.binary(v2Labels, actualLabels, positiveLabel)
                : null;

        PromotionGate.GateEvaluation eval = PromotionGate.evaluate(
                gateConfig,
                new PromotionGate.GateInput(
                        sampleCount,
                        errorRate,
                        circuitOpen,
                        v1P99,
                        v2P99,
                        psi,
                        labeledCount,
                        v1Metrics != null ? v1Metrics.macroF1() : null,
                        v2Metrics != null ? v2Metrics.macroF1() : null
                )
        );

        Map<String, Object> online = new LinkedHashMap<>();
        online.put("sample_count", sampleCount);
        online.put("status_breakdown", statusCounts);
        online.put("error_rate", errorRate);
        online.put("v1_p50_ms", v1Lat != null ? v1Lat[0] : null);
        online.put("v1_p95_ms", v1Lat != null ? v1Lat[1] : null);
        online.put("v1_p99_ms", v1P99);
        online.put("v2_p50_ms", v2Lat != null ? v2Lat[0] : null);
        online.put("v2_p95_ms", v2Lat != null ? v2Lat[1] : null);
        online.put("v2_p99_ms", v2P99);
        online.put("agreement_rate", divStats.get("agreement_rate"));
        online.put("mean_score_delta", divStats.get("mean_score_delta"));
        online.put("p95_score_delta", divStats.get("p95_score_delta"));
        online.put("psi", psi);

        Map<String, Object> groundTruth = new LinkedHashMap<>();
        groundTruth.put("labeled_count", labeledCount);
        groundTruth.put("v1", v1Metrics != null ? metricsMap(v1Metrics) : null);
        groundTruth.put("v2", v2Metrics != null ? metricsMap(v2Metrics) : null);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("shadow_version", version);
        body.put("primary_version", routingConfigStore.current().primaryVersion());
        body.put("window", window.toString());
        body.put("verdict", eval.verdict());
        body.put("rules", eval.rules());
        body.put("warnings", eval.warnings());
        body.put("online", online);
        body.put("ground_truth", groundTruth);
        body.put("generated_at", Instant.now().toString());
        return new GeneratedReport(eval, body);
    }

    private double[] queryPercentiles(String sql, String version, String intervalSeconds) {
        return jdbcClient.sql(sql)
                .param(version)
                .param(intervalSeconds)
                .query((rs, rowNum) -> {
                    Object p50 = rs.getObject("p50");
                    Object p95 = rs.getObject("p95");
                    Object p99 = rs.getObject("p99");
                    if (p99 == null) {
                        return null;
                    }
                    return new double[]{
                            ((Number) p50).doubleValue(),
                            ((Number) p95).doubleValue(),
                            ((Number) p99).doubleValue()
                    };
                })
                .optional()
                .orElse(null);
    }

    private static Map<String, Object> metricsMap(ClassificationMetrics.BinaryResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accuracy", r.accuracy());
        m.put("precision", r.precision());
        m.put("recall", r.recall());
        m.put("f1", r.f1());
        m.put("macro_f1", r.macroF1());
        return m;
    }
}
