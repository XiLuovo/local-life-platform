package com.sky.integration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Exercises the same Lua interface used by the consumer, against an isolated Redis. */
@Testcontainers
class SeckillFinalizationIntegrationTest {

    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(
            DockerImageName.parse("redis:7.2-alpine")).withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redis;
    private static final DefaultRedisScript<Long> FAIL = new DefaultRedisScript<>();

    @BeforeAll
    static void connect() {
        connectionFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        // Optional external script for isolated before/after reproduction.
        String externalScript = System.getProperty("seckill.finalization.script");
        if (externalScript == null || externalScript.trim().isEmpty()) {
            FAIL.setLocation(new ClassPathResource("seckill_fail.lua"));
        } else {
            FAIL.setLocation(new FileSystemResource(externalScript));
        }
        FAIL.setResultType(Long.class);
    }

    @AfterAll
    static void disconnect() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @BeforeEach
    void prepareReservation() {
        // Only this test-owned container is cleared; no application Redis is used.
        redis.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushDb();
            connection.streamCommands().xGroupCreate(
                    redis.getStringSerializer().serialize("stream.orders"),
                    "g1", ReadOffset.from("0-0"), true);
            return null;
        });
        redis.opsForValue().set("seckill:stock:10", "5");
        redis.opsForSet().add("seckill:order:10", "20");
        redis.opsForHash().put("seckill:order:status:30", "status", "PENDING");
    }

    @Test
    void failedDeadLetterWriteMustKeepOriginalMessagePendingUntilRepair() {
        String recordId = pendingRecord();
        redis.opsForValue().set("stream.orders.dlq", "wrong-type");

        assertThatThrownBy(() -> fail(recordId, "NONE")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> fail(recordId, "NONE")).isInstanceOf(RuntimeException.class);
        assertThat(redis.opsForStream().pending("stream.orders", "g1").getTotalPendingMessages())
                .isEqualTo(1);

        redis.delete("stream.orders.dlq");
        assertThat(fail(recordId, "NONE")).isEqualTo(1L);
        assertThat(redis.opsForStream().size("stream.orders.dlq")).isEqualTo(1);
        assertThat(redis.opsForStream().pending("stream.orders", "g1").getTotalPendingMessages())
                .isZero();
    }

    @Test
    void replayWithNewStreamIdMustNotRestoreStockTwice() {
        String firstRecordId = pendingRecord();
        assertThat(fail(firstRecordId, "RESTORE")).isEqualTo(1L);
        assertThat(redis.opsForValue().get("seckill:stock:10")).isEqualTo("6");
        assertThat(redis.opsForValue().get("seckill:order:compensated:30")).isEqualTo("1");

        // Same order, different Stream entry: message-level deduplication is insufficient.
        String replayRecordId = pendingRecord();
        assertThat(replayRecordId).isNotEqualTo(firstRecordId);
        assertThat(fail(replayRecordId, "RESTORE")).isEqualTo(1L);

        assertThat(redis.opsForValue().get("seckill:stock:10")).isEqualTo("6");
        assertThat(redis.opsForSet().isMember("seckill:order:10", "20")).isTrue();
        assertThat(redis.opsForStream().pending("stream.orders", "g1").getTotalPendingMessages())
                .isZero();
    }

    private String pendingRecord() {
        Map<String, String> fields = new HashMap<>();
        fields.put("id", "30");
        fields.put("userId", "20");
        fields.put("voucherId", "10");
        RecordId id = redis.opsForStream().add("stream.orders", fields);
        redis.opsForStream().read(Consumer.from("g1", "test"),
                StreamReadOptions.empty().count(1),
                StreamOffset.create("stream.orders", ReadOffset.lastConsumed()));
        return id.getValue();
    }

    @Test
    void malformedMessageAlsoStaysPendingWhenDeadLetterHandoffFails() {
        Map<String, String> damaged = Collections.singletonMap("unrecognized", "payload");
        RecordId record = redis.opsForStream().add("stream.orders", damaged);
        redis.opsForStream().read(Consumer.from("g1", "test"), StreamReadOptions.empty().count(1),
                StreamOffset.create("stream.orders", ReadOffset.lastConsumed()));
        DefaultRedisScript<Long> malformed = new DefaultRedisScript<>();
        malformed.setLocation(new ClassPathResource("seckill_malformed.lua"));
        malformed.setResultType(Long.class);
        redis.opsForValue().set("stream.orders.dlq", "wrong-type");

        assertThatThrownBy(() -> redis.execute(malformed, Collections.emptyList(),
                record.getValue(), "invalid payload", "{}", "60")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> redis.execute(malformed, Collections.emptyList(),
                record.getValue(), "invalid payload", "{}", "60")).isInstanceOf(RuntimeException.class);
        assertThat(redis.opsForStream().pending("stream.orders", "g1").getTotalPendingMessages()).isEqualTo(1);

        redis.delete("stream.orders.dlq");
        assertThat(redis.execute(malformed, Collections.emptyList(),
                record.getValue(), "invalid payload", "{}", "60")).isEqualTo(1L);
        assertThat(redis.opsForStream().size("stream.orders.dlq")).isEqualTo(1);
        assertThat(redis.opsForStream().pending("stream.orders", "g1").getTotalPendingMessages()).isZero();
    }

    private Long fail(String recordId, String stockAction) {
        return redis.execute(FAIL, Collections.emptyList(), "10", "20", "30", recordId,
                stockAction, "0", "test failure", "60", "1");
    }
}
