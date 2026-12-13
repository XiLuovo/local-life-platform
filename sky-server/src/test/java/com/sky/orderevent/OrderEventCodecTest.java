package com.sky.orderevent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderEventCodecTest {
    private final ObjectMapper json = new ObjectMapper();
    private final OrderEventCodec codec = new OrderEventCodec(json);

    @Test
    void eventRoundTripPreservesLargeIdsAndExactDecimalAmounts() throws Exception {
        String payload = codec.encode(event());
        JsonNode wire = json.readTree(payload);
        assertThat(wire.path("orderId").isTextual()).isTrue();
        assertThat(wire.path("orderId").asText()).isEqualTo("9007199254740993");
        assertThat(wire.path("amount").asText()).isEqualTo("18.10");
        assertThat(codec.decode(payload).getAmount()).isEqualByComparingTo("18.10");
        assertThat(codec.decode(payload).getOrderId()).isEqualTo(9007199254740993L);
    }

    @Test
    void missingSchemaVersionIsRejectedInsteadOfSilentlyAssumingV1() throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode wire = (com.fasterxml.jackson.databind.node.ObjectNode)
                json.readTree(codec.encode(event()));
        wire.remove("schemaVersion");
        assertThatThrownBy(() -> codec.decode(wire.toString()))
                .isInstanceOf(OrderEventCodec.InvalidOrderEventException.class);
    }

    @Test
    void amountsThatCannotBeStoredAsCentsAreRejected() {
        OrderPaidEvent event = event();
        event.setAmount(new BigDecimal("18.005"));
        assertThatThrownBy(() -> codec.encode(event)).isInstanceOf(OrderEventCodec.InvalidOrderEventException.class);
    }

    private OrderPaidEvent event() {
        OrderPaidEvent event = new OrderPaidEvent();
        event.setEventId("db6d8b24-6b89-4da7-a7bf-9f6212ecb403");
        event.setEventType("OrderPaid");
        event.setSchemaVersion(1);
        event.setOrderId(9007199254740993L);
        event.setOrderNumber("payment-42");
        event.setAmount(new BigDecimal("18.10"));
        event.setCurrency("CNY");
        event.setPaidAt(LocalDateTime.of(2026, 9, 27, 10, 0));
        return event;
    }
}
