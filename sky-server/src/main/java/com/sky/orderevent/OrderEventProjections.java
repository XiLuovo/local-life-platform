package com.sky.orderevent;

import com.sky.entity.MerchantNotification;
import com.sky.mapper.OrderEventProjectionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderEventProjections {
    public static final String NOTIFICATIONS = "notifications";
    public static final String PAYMENT_STATISTICS = "payment-statistics";
    private final OrderEventProjectionMapper mapper;

    public OrderEventProjections(OrderEventProjectionMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public MerchantNotification recordNotification(OrderPaidEvent event) {
        if (mapper.recordReceipt(NOTIFICATIONS, event.getEventId()) == 0) {
            return null;
        }
        MerchantNotification notice = new MerchantNotification();
        notice.setEventId(event.getEventId());
        notice.setOrderId(event.getOrderId());
        notice.setOrderNumber(event.getOrderNumber());
        notice.setContent("订单 " + event.getOrderNumber() + " 已支付 ¥" + event.getAmount().setScale(2).toPlainString());
        notice.setCreatedAt(event.getPaidAt());
        mapper.insertNotification(notice);
        return notice;
    }

    @Transactional
    public boolean recordPaymentStatistics(OrderPaidEvent event) {
        if (mapper.recordReceipt(PAYMENT_STATISTICS, event.getEventId()) == 0) {
            return false;
        }
        mapper.addPayment(event.getPaidAt().toLocalDate(), event.getAmount());
        return true;
    }
}
