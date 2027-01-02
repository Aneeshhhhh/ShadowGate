package dev.aneesh.shadowgate.gateway.report;

import java.util.List;
import java.util.Map;

public final class PromotionGate {

    public enum RuleStatus { PASS, FAIL, INSUFFICIENT_DATA }
    public enum Verdict { PROMOTE_READY, INSUFFICIENT_DATA, REJECT }

    public record RuleResult(String id, RuleStatus status, Object observed, Object threshold) {
    }

    public record GateConfig(
            long minSamples,
            double maxErrorRate,
            double maxCircuitOpenRatio,
            double maxLatencyP99Ratio,
            double maxPsi,
            double warnPsi,
            long minLabels,
            double qualityTolerance
    ) {
    }

    public record GateInput(
            long sampleCount,
            double errorRate,
            long circuitOpenCount,
            Double v1P99Ms,
            Double v2P99Ms,
            Double psi,
            long labeledCount,
            Double v1MacroF1,
            Double v2MacroF1
    ) {
    }

    public record GateEvaluation(Verdict verdict, List<RuleResult> rules, List<String> warnings) {
    }

    private PromotionGate() {
    }

    public static GateEvaluation evaluate(GateConfig cfg, GateInput in) {
        List<RuleResult> rules = new java.util.ArrayList<>();
        List<String> warnings = new java.util.ArrayList<>();

        if (in.sampleCount() < cfg.minSamples()) {
            rules.add(new RuleResult("MIN_SAMPLES", RuleStatus.INSUFFICIENT_DATA, in.sampleCount(), cfg.minSamples()));
            return new GateEvaluation(Verdict.INSUFFICIENT_DATA, rules, warnings);
        }
        rules.add(new RuleResult("MIN_SAMPLES", RuleStatus.PASS, in.sampleCount(), cfg.minSamples()));

        rules.add(new RuleResult(
                "ERROR_RATE",
                in.errorRate() < cfg.maxErrorRate() ? RuleStatus.PASS : RuleStatus.FAIL,
                in.errorRate(),
                cfg.maxErrorRate()
        ));

        double cbRatio = (double) in.circuitOpenCount() / in.sampleCount();
        rules.add(new RuleResult(
                "CIRCUIT_HEALTH",
                cbRatio < cfg.maxCircuitOpenRatio() ? RuleStatus.PASS : RuleStatus.FAIL,
                cbRatio,
                cfg.maxCircuitOpenRatio()
        ));

        if (in.v1P99Ms() != null && in.v2P99Ms() != null && in.v1P99Ms() > 0) {
            double ratio = in.v2P99Ms() / in.v1P99Ms();
            rules.add(new RuleResult(
                    "LATENCY_P99",
                    ratio <= cfg.maxLatencyP99Ratio() ? RuleStatus.PASS : RuleStatus.FAIL,
                    ratio,
                    cfg.maxLatencyP99Ratio()
            ));
        } else {
            rules.add(new RuleResult("LATENCY_P99", RuleStatus.INSUFFICIENT_DATA, Map.of("v1", String.valueOf(in.v1P99Ms()), "v2", String.valueOf(in.v2P99Ms())), cfg.maxLatencyP99Ratio()));
        }

        if (in.psi() == null) {
            rules.add(new RuleResult("DRIFT_PSI", RuleStatus.INSUFFICIENT_DATA, null, cfg.maxPsi()));
        } else {
            if (in.psi() >= cfg.warnPsi() && in.psi() < cfg.maxPsi()) {
                warnings.add("PSI " + String.format("%.4f", in.psi()) + " indicates moderate distribution shift");
            }
            rules.add(new RuleResult(
                    "DRIFT_PSI",
                    in.psi() < cfg.maxPsi() ? RuleStatus.PASS : RuleStatus.FAIL,
                    in.psi(),
                    cfg.maxPsi()
            ));
        }

        if (in.labeledCount() < cfg.minLabels() || in.v1MacroF1() == null || in.v2MacroF1() == null) {
            rules.add(new RuleResult("QUALITY", RuleStatus.INSUFFICIENT_DATA, in.labeledCount(), cfg.minLabels()));
        } else {
            boolean ok = in.v2MacroF1() >= in.v1MacroF1() - cfg.qualityTolerance();
            rules.add(new RuleResult(
                    "QUALITY",
                    ok ? RuleStatus.PASS : RuleStatus.FAIL,
                    Map.of("v1_macro_f1", in.v1MacroF1(), "v2_macro_f1", in.v2MacroF1()),
                    "v2 >= v1 - " + cfg.qualityTolerance()
            ));
        }

        boolean anyFail = rules.stream().anyMatch(r -> r.status() == RuleStatus.FAIL);
        boolean anyInsufficient = rules.stream().anyMatch(r -> r.status() == RuleStatus.INSUFFICIENT_DATA);
        Verdict verdict = anyFail ? Verdict.REJECT : (anyInsufficient ? Verdict.INSUFFICIENT_DATA : Verdict.PROMOTE_READY);
        return new GateEvaluation(verdict, rules, warnings);
    }
}
