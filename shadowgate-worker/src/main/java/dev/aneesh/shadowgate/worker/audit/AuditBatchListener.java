package dev.aneesh.shadowgate.worker.audit;

import dev.aneesh.shadowgate.common.event.PredictionAuditEvent;
import dev.aneesh.shadowgate.worker.kafka.KafkaTopicsConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

@Component
public class AuditBatchListener {

    private static final Logger log = LoggerFactory.getLogger(AuditBatchListener.class);

    private final AuditRepository auditRepository;
    private final JsonMapper jsonMapper;

    public AuditBatchListener(AuditRepository auditRepository) {
        this.auditRepository = auditRepository;
        this.jsonMapper = JsonMapper.builder().build();
    }

    @KafkaListener(
            topics = KafkaTopicsConfig.TOPIC_AUDIT,
            groupId = "sg-audit",
            concurrency = "3",
            containerFactory = "auditListenerContainerFactory"
    )
    public void onBatch(List<ConsumerRecord<String, byte[]>> records, Acknowledgment ack) {
        List<PredictionAuditEvent> events = new ArrayList<>(records.size());
        for (ConsumerRecord<String, byte[]> record : records) {
            try {
                events.add(jsonMapper.readValue(record.value(), PredictionAuditEvent.class));
            } catch (Exception e) {
                log.warn("Skipping malformed audit record offset={}: {}", record.offset(), e.getMessage());
            }
        }
        auditRepository.batchInsert(events);
        ack.acknowledge();
    }
}
