package com.sky.controller.admin;

import com.sky.entity.MerchantNotification;
import com.sky.exception.BaseException;
import com.sky.mapper.OrderEventProjectionMapper;
import com.sky.result.Result;
import com.sky.vo.PaymentDailyStatistics;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Protected by the existing admin JWT interceptor; the takeout model is single-store. */
@RestController
@RequestMapping("/admin/order-events")
@Api(tags = "订单通知与支付统计")
public class OrderEventController {
    private final OrderEventProjectionMapper mapper;

    public OrderEventController(OrderEventProjectionMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping("/notifications")
    @ApiOperation("查询订单通知，按 ID 倒序翻页")
    public Result<List<MerchantNotification>> notifications(
            @RequestParam(required = false) Long beforeId, @RequestParam(defaultValue = "20") int limit) {
        if (limit < 1 || limit > 100 || (beforeId != null && beforeId <= 0)) {
            throw new BaseException("通知分页参数无效");
        }
        return Result.success(mapper.notifications(beforeId, limit));
    }

    @PutMapping("/notifications/{id}/read")
    @ApiOperation("标记通知已读")
    public Result<Void> markRead(@PathVariable Long id) {
        if (id <= 0) {
            throw new BaseException("通知 ID 无效");
        }
        mapper.markRead(id);
        return Result.success();
    }

    @GetMapping("/payment-statistics")
    @ApiOperation("按支付日期查询累计支付单量与金额，不抵扣退款")
    public Result<List<PaymentDailyStatistics>> paymentStatistics(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate begin,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end) {
        LocalDate from = begin == null ? LocalDate.now(ZoneId.of("Asia/Shanghai")) : begin;
        LocalDate to = end == null ? from : end;
        if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > 365) {
            throw new BaseException("统计日期范围无效，最多查询 366 天");
        }
        return Result.success(mapper.paymentStatistics(from, to));
    }
}
