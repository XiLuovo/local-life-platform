package com.sky.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class PaymentDailyStatistics {
    private LocalDate statDate;
    private Long paidOrderCount;
    @JsonSerialize(using = ToStringSerializer.class)
    private BigDecimal paidAmount;
}
