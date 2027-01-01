package dev.aneesh.shadowgate.gateway.publish;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bounded non-blocking handoff queue + dedicated platform publisher thread.
 * Protects invariant I1: /v1/predict NEVER blocks on Kafka metadata or buffer pressure.
 * Uses Spring Boot's auto-configured ProducerFactory so @ServiceConnection works in tests.
 */
@Component
public class EventPublisher {

    public static final String TOPIC_AUDIT = "inference.audit.predictions";
    public static final String TOPIC_SHADOW = "inference.shadow.requests";

    private static final Logger log = LoggerFactory.getLogger(EventPublisher.class);

    private final BlockingQueue<ProducerRecord<String, byte[]>> queue;
    private final KafkaTemplate<String, byte[]> kafkaTemplate;
    private final JsonMapper jsonMapper;
    private final MeterRegistry meterRegistry;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private Thread publisherThread;

    public EventPublisher(
            ProducerFactory<String, byte[]> producerFactory,
            MeterRegistry meterRegistry,
            @Value("${shadowgate.publish.queue-capacity:10000}") int queueCapacity
    ) {
        this.queue = new ArrayBlockingQueue<>(queueCapacity);
        this.jsonMapper = JsonMapper.builder().build();
        this.meterRegistry = meterRegistry;
        this.kafkaTemplate = new KafkaTemplate<>(producerFactory);
        meterRegistry.gauge("shadowgate_publish_queue_size", queue, BlockingQueue::size);
    }

    @PostConstruct
    void start() {
        publisherThread = Thread.ofPlatform()
                .name("sg-kafka-publisher")
                .daemon(true)
                .start(this::drainLoop);
    }

    public void publish(String topic, String key, Object event) {
        byte[] bytes = jsonMapper.writeValueAsString(event).getBytes(StandardCharsets.UTF_8);
        if (!queue.offer(new ProducerRecord<>(topic, key, bytes))) {
            meterRegistry.counter("shadowgate_publish_dropped_total", "reason", "queue_full").increment();
        }
    }

    private void drainLoop() {
        Instant shutdownDeadline = null;
        while (true) {
            if (!running.get()) {
                if (shutdownDeadline == null) {
                    shutdownDeadline = Instant.now().plusSeconds(5);
                }
                if (queue.isEmpty() || Instant.now().isAfter(shutdownDeadline)) {
                    break;
                }
            }
            try {
                ProducerRecord<String, byte[]> rec = queue.poll(100, TimeUnit.MILLISECONDS);
                if (rec == null) {
                    continue;
                }
                kafkaTemplate.send(rec).whenComplete((res, ex) -> {
                    if (ex != null) {
                        meterRegistry.counter("shadowgate_publish_failed_total", "topic", rec.topic()).increment();
                    }
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                meterRegistry.counter("shadowgate_publish_failed_total", "topic", "unknown").increment();
                log.warn("Publisher loop send error: {}", e.getMessage(), e);
            }
        }
    }

    @PreDestroy
    void shutdown() {
        running.set(false);
        if (publisherThread != null) {
            try {
                publisherThread.join(Duration.ofSeconds(5));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            kafkaTemplate.flush();
        } catch (Exception e) {
            log.debug("Kafka flush during shutdown failed: {}", e.getMessage());
        }
    }
}
