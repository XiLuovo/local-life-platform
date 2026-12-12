package com.sky.entity;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class MerchantNotification {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    private String eventId;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long orderId;
    private String orderNumber;
    private String content;
    private LocalDateTime createdAt;
    private LocalDateTime readAt;
}
