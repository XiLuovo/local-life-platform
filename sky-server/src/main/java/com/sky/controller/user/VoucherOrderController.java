package com.sky.controller.user;

import com.sky.result.Result;
import com.sky.service.VoucherOrderService;
import com.sky.vo.VoucherOrderStatusVO;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/user/voucher-order")
@Api(tags = "Voucher order APIs")
public class VoucherOrderController {

    @Autowired
    private VoucherOrderService voucherOrderService;

    @PostMapping("/seckill/{id}")
    @ApiOperation("Seckill a voucher")
    public Result<String> seckillVoucher(@PathVariable("id") Long voucherId) {
        // 秒杀订单使用分布式 Long ID，直接作为 JSON number 会超过
        // JavaScript 的安全整数范围，因此在 API 边界返回字符串。
        return Result.success(String.valueOf(voucherOrderService.seckillVoucher(voucherId)));
    }

    @GetMapping("/{id}/status")
    @ApiOperation("Query seckill order status")
    public Result<VoucherOrderStatusVO> getOrderStatus(@PathVariable("id") Long orderId) {
        return Result.success(voucherOrderService.getOrderStatus(orderId));
    }
}
