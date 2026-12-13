package com.sky.orderevent;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** V1 wire contract. paidAt is the payment time in Asia/Shanghai. */
@Data
public class OrderPaidEvent {
    public static final String TYPE = "OrderPaid";
    private String eventId;
    private String eventType;
    private int schemaVersion;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long orderId;
    private String orderNumber;
    @JsonSerialize(using = ToStringSerializer.class)
    private BigDecimal amount;
    private String currency;
    private LocalDateTime paidAt;
}
