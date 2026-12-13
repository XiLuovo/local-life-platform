package com.sky.orderevent;

import com.sky.entity.OrderOutboxEvent;
import com.sky.mapper.OrderOutboxMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
@Slf4j
@ConditionalOnProperty(prefix = "sky.order-events", name = "enabled", havingValue = "true")
public class OrderOutboxPublisher {
    private final OrderOutboxMapper outbox;
    private final KafkaTemplate<String, String> kafka;
    private final OrderEventProperties properties;
    private final OrderEventMetrics metrics;

    public OrderOutboxPublisher(OrderOutboxMapper outbox, KafkaTemplate<String, String> kafka,
                                OrderEventProperties properties, OrderEventMetrics metrics) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.properties = properties;
        this.metrics = metrics;
    }

    @Scheduled(initialDelayString = "${sky.order-events.poll-interval-ms:500}",
            fixedDelayString = "${sky.order-events.poll-interval-ms:500}")
    public void publishAvailable() {
        if (!properties.isPublisherEnabled()) {
            return;
        }
        try {
            for (OrderOutboxEvent event : outbox.findPublishable(properties.getBatchSize())) {
                String lease = UUID.randomUUID().toString();
                if (outbox.claim(event.getEventId(), lease, properties.getLeaseMs()) == 0) {
                    continue;
                }
                try {
                    kafka.send(properties.getTopic(), event.getOrderId().toString(), event.getPayload())
                            .get(properties.getSendTimeoutMs(), TimeUnit.MILLISECONDS);
                    // A crash between broker ACK and this update causes a replay.
                    // A lease token fences stale publishers from changing a newer claim.
                    if (outbox.markPublished(event.getEventId(), lease) == 1) {
                        metrics.record("publisher", "success");
                    }
                } catch (Exception failure) {
                    metrics.record("publisher", "failure");
                    long multiplier = 1L << Math.min(16, Math.max(0, event.getAttemptCount()));
                    long maxDelay = properties.getMaxRetryDelayMs();
                    long delay = properties.getRetryDelayMs() > maxDelay / multiplier
                            ? maxDelay : properties.getRetryDelayMs() * multiplier;
                    outbox.retryLater(event.getEventId(), lease, delay, failure.getClass().getSimpleName());
                    log.warn("Order event will retry, eventId={}, cause={}",
                            event.getEventId(), failure.getClass().getSimpleName());
                    if (failure instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    // Back off after an unavailable broker instead of timing out the whole batch.
                    break;
                }
            }
        } catch (RuntimeException failure) {
            // If MySQL is unavailable, durable rows and expiring leases allow the next run to recover.
            metrics.record("publisher", "failure");
            log.warn("Outbox dispatch will retry, cause={}", failure.getClass().getSimpleName());
        }
    }
}
