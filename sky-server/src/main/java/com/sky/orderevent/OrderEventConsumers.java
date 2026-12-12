package com.sky.orderevent;

import com.alibaba.fastjson.JSON;
import com.sky.entity.MerchantNotification;
import com.sky.websocket.WebSocketServer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
@Slf4j
@ConditionalOnProperty(prefix = "sky.order-events", name = "enabled", havingValue = "true")
public class OrderEventConsumers {
    private final OrderEventCodec codec;
    private final OrderEventProjections projections;
    private final OrderEventMetrics metrics;
    private final WebSocketServer websocket;

    public OrderEventConsumers(OrderEventCodec codec, OrderEventProjections projections,
                              OrderEventMetrics metrics, WebSocketServer websocket) {
        this.codec = codec;
        this.projections = projections;
        this.metrics = metrics;
        this.websocket = websocket;
    }

    @KafkaListener(id = "order-paid-notifications", groupId = "order-paid-notifications",
            clientIdPrefix = "order-paid-notifications", topics = "${sky.order-events.topic:order.paid.v1}",
            containerFactory = "notificationKafkaListenerFactory")
    public void notifyMerchant(String payload) {
        MerchantNotification notice = projections.recordNotification(codec.decode(payload));
        if (notice == null) {
            metrics.record(OrderEventProjections.NOTIFICATIONS, "duplicate");
            return;
        }
        // The projection's transaction has committed before this best-effort push.
        // Offline clients and clients connected to another JVM read the durable inbox.
        metrics.record(OrderEventProjections.NOTIFICATIONS, "success");
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", 1);
        message.put("eventId", notice.getEventId());
        message.put("orderId", notice.getOrderId().toString());
        // Keep the legacy push channel to reminders; payment amounts are read
        // through the admin-authenticated inbox interface.
        message.put("content", "订单 " + notice.getOrderNumber() + " 已支付");
        try {
            websocket.sendToAllClient(JSON.toJSONString(message));
        } catch (RuntimeException failure) {
            metrics.record(OrderEventProjections.NOTIFICATIONS, "push-failure");
            log.warn("Merchant notification remains available in inbox, eventId={}", notice.getEventId());
        }
    }

    @KafkaListener(id = "order-paid-payment-statistics", groupId = "order-paid-payment-statistics",
            clientIdPrefix = "order-paid-payment-statistics", topics = "${sky.order-events.topic:order.paid.v1}",
            containerFactory = "paymentStatisticsKafkaListenerFactory")
    public void updatePaymentStatistics(String payload) {
        boolean applied = projections.recordPaymentStatistics(codec.decode(payload));
        metrics.record(OrderEventProjections.PAYMENT_STATISTICS, applied ? "success" : "duplicate");
    }
}
