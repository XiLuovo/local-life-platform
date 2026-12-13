package com.sky.entity;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class OrderOutboxEvent {
    private String eventId;
    private String eventType;
    private Long orderId;
    private String payload;
    private LocalDateTime createdAt;
    private LocalDateTime publishedAt;
    private Integer attemptCount;
}
