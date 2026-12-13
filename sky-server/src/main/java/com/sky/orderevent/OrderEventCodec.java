package com.sky.orderevent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

@Component
public class OrderEventCodec {
    private final ObjectMapper json;

    public OrderEventCodec(ObjectMapper json) {
        this.json = json.copy().findAndRegisterModules()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    public String encode(OrderPaidEvent event) {
        validate(event);
        try {
            return json.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new InvalidOrderEventException("Cannot serialize OrderPaid event", e);
        }
    }

    public OrderPaidEvent decode(String payload) {
        try {
            OrderPaidEvent event = json.readValue(payload, OrderPaidEvent.class);
            validate(event);
            return event;
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new InvalidOrderEventException("Invalid OrderPaid event", e);
        }
    }

    private void validate(OrderPaidEvent event) {
        if (event == null || event.getSchemaVersion() != 1 || !OrderPaidEvent.TYPE.equals(event.getEventType())
                || event.getEventId() == null || event.getOrderId() == null || event.getOrderId() <= 0
                || event.getOrderNumber() == null || event.getOrderNumber().trim().isEmpty()
                || event.getOrderNumber().length() > 50 || event.getPaidAt() == null
                || !"CNY".equals(event.getCurrency()) || event.getAmount() == null
                || event.getAmount().signum() <= 0 || event.getAmount().scale() > 2
                || event.getAmount().compareTo(new BigDecimal("99999999.99")) > 0) {
            throw new InvalidOrderEventException("OrderPaid fields do not match schema v1");
        }
        try {
            if (!UUID.fromString(event.getEventId()).toString().equals(event.getEventId())) {
                throw new IllegalArgumentException("Noncanonical event ID");
            }
        } catch (IllegalArgumentException e) {
            throw new InvalidOrderEventException("Invalid event ID", e);
        }
    }

    public static class InvalidOrderEventException extends RuntimeException {
        public InvalidOrderEventException(String message) { super(message); }
        public InvalidOrderEventException(String message, Throwable cause) { super(message, cause); }
    }
}
