package dev.aneesh.shadowgate.worker.shadow;

import dev.aneesh.shadowgate.common.event.ShadowEvaluationTask;
import dev.aneesh.shadowgate.common.math.DivergenceCalculator;
import dev.aneesh.shadowgate.common.model.EvalStatus;
import dev.aneesh.shadowgate.common.model.TaskType;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

@Service
public class ShadowEvaluator {

    private final ShadowRepository shadowRepository;
    private final ShadowModelClient shadowModelClient;
    private final MeterRegistry meterRegistry;
    private final Map<String, String> modelUrls;
    private final TaskType taskType;
    private final String positiveLabel;
    private final double regressionTolerance;
    private final Duration maxTaskAge;

    public ShadowEvaluator(
            ShadowRepository shadowRepository,
            ShadowModelClient shadowModelClient,
            MeterRegistry meterRegistry,
            @Value("${shadowgate.models.v1.url:http://localhost:8001}") String v1Url,
            @Value("${shadowgate.models.v2.url:http://localhost:8002}") String v2Url,
            @Value("${shadowgate.task.type:BINARY}") TaskType taskType,
            @Value("${shadowgate.task.positive-label:churn}") String positiveLabel,
            @Value("${shadowgate.task.regression-tolerance:0.05}") double regressionTolerance,
            @Value("${shadowgate.shadow.max-task-age:120s}") Duration maxTaskAge
    ) {
        this.shadowRepository = shadowRepository;
        this.shadowModelClient = shadowModelClient;
        this.meterRegistry = meterRegistry;
        this.modelUrls = Map.of("v1", v1Url, "v2", v2Url);
        this.taskType = taskType;
        this.positiveLabel = positiveLabel;
        this.regressionTolerance = regressionTolerance;
        this.maxTaskAge = maxTaskAge;
    }

    public void evaluate(ShadowEvaluationTask task) {
        if (task.requestId() == null || task.shadowVersion() == null) {
            throw new IllegalArgumentException("Missing requestId or shadowVersion");
        }
        String url = modelUrls.get(task.shadowVersion());
        if (url == null) {
            throw new IllegalArgumentException("Unknown shadowVersion: " + task.shadowVersion());
        }

        // Pre-check prevents re-calling v2 on Kafka redelivery
        if (shadowRepository.exists(task.requestId(), task.shadowVersion())) {
            return;
        }

        // Staleness guard avoids backlog stampede after worker downtime
        if (Duration.between(task.enqueuedAt(), Instant.now()).compareTo(maxTaskAge) > 0) {
            shadowRepository.insert(
                    task.requestId(), task.shadowVersion(), task.primaryVersion(),
                    EvalStatus.EXPIRED, null, null, null, null, "task_expired",
                    null, null, null, task.enqueuedAt()
            );
            meterRegistry.counter("shadowgate_shadow_evaluations_total",
                    "status", EvalStatus.EXPIRED.name(), "shadow_version", task.shadowVersion()).increment();
            return;
        }

        ShadowModelClient.ShadowCallOutcome outcome =
                shadowModelClient.callShadow(url, task.shadowVersion(), task.features());

        Boolean agreed = null;
        Double shadowScore = null;
        Double scoreDelta = null;
        Double relDelta = null;

        if (outcome.status() == EvalStatus.SUCCESS && outcome.prediction() != null) {
            DivergenceCalculator.DivergenceResult div = DivergenceCalculator.compute(
                    task.primaryOutput(), outcome.prediction(), taskType, positiveLabel, regressionTolerance
            );
            agreed = div.agreed();
            shadowScore = div.shadowScore();
            scoreDelta = div.scoreDelta();
            relDelta = div.relDelta();
            meterRegistry.counter("shadowgate_shadow_agreement_total",
                    "agreed", String.valueOf(agreed)).increment();
        }

        shadowRepository.insert(
                task.requestId(), task.shadowVersion(), task.primaryVersion(),
                outcome.status(), outcome.prediction(), shadowScore, outcome.latencyMs(),
                outcome.httpStatus(), outcome.errorMessage(),
                agreed, scoreDelta, relDelta, task.enqueuedAt()
        );
        meterRegistry.counter("shadowgate_shadow_evaluations_total",
                "status", outcome.status().name(), "shadow_version", task.shadowVersion()).increment();
    }
}
