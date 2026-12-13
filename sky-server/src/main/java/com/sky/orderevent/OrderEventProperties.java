package com.sky.orderevent;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import javax.annotation.PostConstruct;

@Data
@Component
@ConfigurationProperties(prefix = "sky.order-events")
public class OrderEventProperties {
    private boolean enabled;
    private boolean publisherEnabled = true;
    private String topic = "order.paid.v1";
    private int partitions = 3;
    private short replicas = 1;
    private int batchSize = 20;
    private long leaseMs = 30000;
    private long sendTimeoutMs = 11000;
    private long retryDelayMs = 1000;
    private long maxRetryDelayMs = 60000;
    private long consumerRetryDelayMs = 1000;
    private int consumerRetries = 2;

    @PostConstruct
    void validate() {
        Assert.hasText(topic, "Order event topic is required");
        Assert.isTrue(topic.matches("[a-zA-Z0-9._-]+") && topic.length() <= 180,
                "Invalid order event topic");
        Assert.isTrue(partitions > 0 && replicas > 0 && batchSize > 0 && batchSize <= 100,
                "Order event partitions, replicas and batch size must be positive");
        Assert.isTrue(sendTimeoutMs > 0 && leaseMs > sendTimeoutMs,
                "The outbox lease must exceed the send timeout");
        Assert.isTrue(retryDelayMs > 0 && maxRetryDelayMs >= retryDelayMs
                && consumerRetryDelayMs > 0 && consumerRetries >= 0,
                "Invalid order event retry settings");
    }

    public String notificationDeadLetterTopic() { return topic + ".notifications.DLT"; }
    public String statisticsDeadLetterTopic() { return topic + ".payment-statistics.DLT"; }
}
