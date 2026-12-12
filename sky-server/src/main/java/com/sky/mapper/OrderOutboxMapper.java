package com.sky.mapper;

import com.sky.entity.OrderOutboxEvent;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface OrderOutboxMapper {
    @Insert("INSERT INTO order_event_outbox (event_id, event_type, order_id, payload) "
            + "VALUES (#{eventId}, #{eventType}, #{orderId}, #{payload})")
    int insert(OrderOutboxEvent event);

    @Select("SELECT * FROM order_event_outbox WHERE published_at IS NULL "
            + "AND next_attempt_at <= CURRENT_TIMESTAMP(3) "
            + "AND (lease_until IS NULL OR lease_until <= CURRENT_TIMESTAMP(3)) "
            + "ORDER BY created_at, event_id LIMIT #{limit}")
    List<OrderOutboxEvent> findPublishable(int limit);

    @Update("UPDATE order_event_outbox SET lease_token = #{token}, "
            + "lease_until = TIMESTAMPADD(MICROSECOND, #{leaseMs} * 1000, CURRENT_TIMESTAMP(3)), "
            + "attempt_count = attempt_count + 1 WHERE event_id = #{eventId} AND published_at IS NULL "
            + "AND next_attempt_at <= CURRENT_TIMESTAMP(3) "
            + "AND (lease_until IS NULL OR lease_until <= CURRENT_TIMESTAMP(3))")
    int claim(@Param("eventId") String eventId, @Param("token") String token, @Param("leaseMs") long leaseMs);

    @Update("UPDATE order_event_outbox SET published_at = CURRENT_TIMESTAMP(3), "
            + "lease_token = NULL, lease_until = NULL, last_error = NULL "
            + "WHERE event_id = #{eventId} AND lease_token = #{token} AND published_at IS NULL")
    int markPublished(@Param("eventId") String eventId, @Param("token") String token);

    @Update("UPDATE order_event_outbox SET lease_token = NULL, lease_until = NULL, last_error = #{reason}, "
            + "next_attempt_at = TIMESTAMPADD(MICROSECOND, #{delayMs} * 1000, CURRENT_TIMESTAMP(3)) "
            + "WHERE event_id = #{eventId} AND lease_token = #{token} AND published_at IS NULL")
    int retryLater(@Param("eventId") String eventId, @Param("token") String token,
                   @Param("delayMs") long delayMs, @Param("reason") String reason);

    @Select("SELECT COUNT(*) FROM order_event_outbox WHERE published_at IS NULL")
    long pendingCount();

    @Select("SELECT COALESCE(TIMESTAMPDIFF(SECOND, MIN(created_at), CURRENT_TIMESTAMP), 0) "
            + "FROM order_event_outbox WHERE published_at IS NULL")
    long oldestPendingAgeSeconds();
}
