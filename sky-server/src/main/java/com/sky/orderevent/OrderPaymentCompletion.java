package com.sky.orderevent;

import com.sky.constant.MessageConstant;
import com.sky.entity.OrderOutboxEvent;
import com.sky.entity.Orders;
import com.sky.exception.OrderBusinessException;
import com.sky.mapper.OrderMapper;
import com.sky.mapper.OrderOutboxMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

/** Both real callbacks and mock payment cross this transactional interface. */
@Service
public class OrderPaymentCompletion {
    private final OrderMapper orders;
    private final OrderOutboxMapper outbox;
    private final OrderEventCodec codec;

    public OrderPaymentCompletion(OrderMapper orders, OrderOutboxMapper outbox, OrderEventCodec codec) {
        this.orders = orders;
        this.outbox = outbox;
        this.codec = codec;
    }

    @Transactional
    public void complete(String orderNumber) {
        // Serialize callbacks for this order and read the latest committed state.
        Orders existing = orders.getByNumberForUpdate(orderNumber);
        if (existing == null) {
            throw new OrderBusinessException(MessageConstant.ORDER_NOT_FOUND);
        }
        if (Orders.PAID.equals(existing.getPayStatus())) {
            return;
        }
        if (!Orders.PENDING_PAYMENT.equals(existing.getStatus()) || !Orders.UN_PAID.equals(existing.getPayStatus())) {
            throw new OrderBusinessException(MessageConstant.ORDER_STATUS_ERROR);
        }

        LocalDateTime paidAt = LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
        Orders update = Orders.builder().id(existing.getId()).status(Orders.TO_BE_CONFIRMED)
                .payStatus(Orders.PAID).checkoutTime(paidAt).build();
        if (orders.updateByIdAndStatus(update, Orders.PENDING_PAYMENT) != 1) {
            throw new OrderBusinessException(MessageConstant.ORDER_STATUS_ERROR);
        }

        OrderPaidEvent event = new OrderPaidEvent();
        event.setEventId(UUID.randomUUID().toString());
        event.setEventType(OrderPaidEvent.TYPE);
        event.setSchemaVersion(1);
        event.setCurrency("CNY");
        event.setOrderId(existing.getId());
        event.setOrderNumber(existing.getNumber());
        event.setAmount(existing.getAmount());
        event.setPaidAt(paidAt);

        OrderOutboxEvent record = new OrderOutboxEvent();
        record.setEventId(event.getEventId());
        record.setEventType(event.getEventType());
        record.setOrderId(event.getOrderId());
        record.setPayload(codec.encode(event));
        outbox.insert(record);
        // No broker or WebSocket call runs in this database transaction.
    }
}
