package com.sky.controller.user;

import com.sky.json.JacksonObjectMapper;
import com.sky.result.Result;
import com.sky.service.VoucherOrderService;
import com.sky.vo.VoucherOrderStatusVO;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VoucherOrderControllerTest {

    private static final long LARGE_ORDER_ID = 600_000_000_000_000_001L;

    @Test
    void seckillOrderIdIsReturnedAsString() {
        VoucherOrderService voucherOrderService = mock(VoucherOrderService.class);
        when(voucherOrderService.seckillVoucher(1L)).thenReturn(LARGE_ORDER_ID);

        VoucherOrderController controller = new VoucherOrderController();
        ReflectionTestUtils.setField(controller, "voucherOrderService", voucherOrderService);

        Result<String> result = controller.seckillVoucher(1L);

        assertEquals(String.valueOf(LARGE_ORDER_ID), result.getData());
    }

    @Test
    void statusOrderIdIsSerializedAsString() throws Exception {
        VoucherOrderStatusVO status = VoucherOrderStatusVO.builder()
                .orderId(LARGE_ORDER_ID)
                .status("PENDING")
                .build();

        String json = new JacksonObjectMapper().writeValueAsString(status);

        assertTrue(json.contains("\"orderId\":\"" + LARGE_ORDER_ID + "\""));
    }
}
