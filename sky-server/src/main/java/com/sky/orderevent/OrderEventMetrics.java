package com.sky.orderevent;

import com.sky.mapper.OrderOutboxMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class OrderEventMetrics {
    private final OrderOutboxMapper outbox;
    private final OrderEventProperties properties;
    private final Map<String, Counter> deliveries = new HashMap<>();
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong oldestAge = new AtomicLong();
    private final Counter refreshErrors;

    public OrderEventMetrics(MeterRegistry registry, OrderOutboxMapper outbox, OrderEventProperties properties) {
        this.outbox = outbox;
        this.properties = properties;
        // Fixed labels only: no order IDs, event IDs or exception messages.
        for (String stage : new String[]{"publisher", "notifications", "payment-statistics"}) {
            for (String outcome : new String[]{"success", "duplicate", "failure", "retry", "dead-letter", "dead-letter-failure", "push-failure"}) {
                deliveries.put(stage + ":" + outcome, Counter.builder("sky.order.events.deliveries")
                        .tag("stage", stage).tag("outcome", outcome).register(registry));
            }
        }
        Gauge.builder("sky.order.events.outbox.pending", pending, AtomicLong::get).register(registry);
        Gauge.builder("sky.order.events.outbox.oldest.age", oldestAge, AtomicLong::get)
                .baseUnit("seconds").register(registry);
        refreshErrors = registry.counter("sky.order.events.state.refresh.errors");
    }

    public void record(String stage, String outcome) {
        Counter counter = deliveries.get(stage + ":" + outcome);
        if (counter != null) {
            counter.increment();
        }
    }

    @Scheduled(initialDelayString = "${sky.order-events.metrics-refresh-ms:5000}",
            fixedDelayString = "${sky.order-events.metrics-refresh-ms:5000}")
    public void refresh() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            long count = outbox.pendingCount();
            long age = outbox.oldestPendingAgeSeconds();
            pending.set(count);
            oldestAge.set(Math.max(0L, age));
        } catch (RuntimeException e) {
            refreshErrors.increment();
        }
    }
}
