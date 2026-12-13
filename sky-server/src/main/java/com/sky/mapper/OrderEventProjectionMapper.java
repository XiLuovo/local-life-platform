package com.sky.mapper;

import com.sky.entity.MerchantNotification;
import com.sky.vo.PaymentDailyStatistics;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface OrderEventProjectionMapper {
    @Insert("INSERT IGNORE INTO order_event_receipt (consumer_name, event_id) VALUES (#{consumer}, #{eventId})")
    int recordReceipt(@Param("consumer") String consumer, @Param("eventId") String eventId);

    @Insert("INSERT INTO merchant_notification (event_id, order_id, order_number, content, created_at) "
            + "VALUES (#{eventId}, #{orderId}, #{orderNumber}, #{content}, #{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertNotification(MerchantNotification notification);

    @Insert("INSERT INTO order_payment_daily_stat (stat_date, paid_order_count, paid_amount) "
            + "VALUES (#{date}, 1, #{amount}) ON DUPLICATE KEY UPDATE "
            + "paid_order_count = paid_order_count + 1, paid_amount = paid_amount + VALUES(paid_amount), "
            + "updated_at = CURRENT_TIMESTAMP(3)")
    int addPayment(@Param("date") LocalDate date, @Param("amount") BigDecimal amount);

    @Select("<script>SELECT * FROM merchant_notification "
            + "<if test='beforeId != null'>WHERE id &lt; #{beforeId}</if> "
            + "ORDER BY id DESC LIMIT #{limit}</script>")
    List<MerchantNotification> notifications(@Param("beforeId") Long beforeId, @Param("limit") int limit);

    @Update("UPDATE merchant_notification SET read_at = COALESCE(read_at, CURRENT_TIMESTAMP(3)) WHERE id = #{id}")
    int markRead(Long id);

    @Select("SELECT stat_date, paid_order_count, paid_amount FROM order_payment_daily_stat "
            + "WHERE stat_date BETWEEN #{begin} AND #{end} ORDER BY stat_date")
    List<PaymentDailyStatistics> paymentStatistics(@Param("begin") LocalDate begin, @Param("end") LocalDate end);
}
