package dev.aneesh.shadowgate.worker.kafka;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicsConfig {

    public static final String TOPIC_AUDIT = "inference.audit.predictions";
    public static final String TOPIC_SHADOW = "inference.shadow.requests";
    public static final String TOPIC_DLQ = "inference.shadow.dlq";

    @Bean
    public NewTopic auditTopic() {
        return TopicBuilder.name(TOPIC_AUDIT)
                .partitions(6)
                .replicas(1)
                .config("retention.ms", String.valueOf(7L * 24 * 3600 * 1000))
                .build();
    }

    @Bean
    public NewTopic shadowTopic() {
        return TopicBuilder.name(TOPIC_SHADOW)
                .partitions(6)
                .replicas(1)
                .config("retention.ms", String.valueOf(24L * 3600 * 1000))
                .build();
    }

    @Bean
    public NewTopic dlqTopic() {
        return TopicBuilder.name(TOPIC_DLQ)
                .partitions(1)
                .replicas(1)
                .config("retention.ms", String.valueOf(14L * 24 * 3600 * 1000))
                .build();
    }
}
