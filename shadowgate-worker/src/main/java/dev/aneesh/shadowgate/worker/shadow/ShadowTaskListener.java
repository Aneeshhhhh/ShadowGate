package dev.aneesh.shadowgate.worker.shadow;

import dev.aneesh.shadowgate.common.event.ShadowEvaluationTask;
import dev.aneesh.shadowgate.worker.kafka.KafkaTopicsConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class ShadowTaskListener {

    private final ShadowEvaluator shadowEvaluator;
    private final JsonMapper jsonMapper;

    public ShadowTaskListener(ShadowEvaluator shadowEvaluator) {
        this.shadowEvaluator = shadowEvaluator;
        this.jsonMapper = JsonMapper.builder().build();
    }

    @KafkaListener(
            topics = KafkaTopicsConfig.TOPIC_SHADOW,
            groupId = "sg-shadow",
            concurrency = "${shadowgate.shadow.concurrency:3}",
            containerFactory = "shadowListenerContainerFactory"
    )
    public void onTask(ConsumerRecord<String, byte[]> record, Acknowledgment ack) {
        ShadowEvaluationTask task = jsonMapper.readValue(record.value(), ShadowEvaluationTask.class);
        shadowEvaluator.evaluate(task);
        ack.acknowledge();
    }
}
