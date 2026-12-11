package com.sky.integration;

import com.sky.context.BaseContext;
import com.sky.exception.BaseException;
import com.sky.service.VoucherOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ActiveProfiles("it")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "sky.seckill.consumer-concurrency=2", "sky.seckill.claim-idle-ms=2000",
        "sky.seckill.retry-delay-ms=500"
})
class VoucherOrderConcurrencyIntegrationTest {
    private static final String PASSWORD = "integration-test-password";

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("sky_take_out").withUsername("sky").withPassword(PASSWORD)
            .withCommand("--log-bin-trust-function-creators=1")
            .withInitScript("db/seckill-it.sql");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine"))
            .withExposedPorts(6379).withCommand("redis-server", "--requirepass", PASSWORD);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("sky.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("sky.datasource.host", MYSQL::getHost);
        registry.add("sky.datasource.port", MYSQL::getFirstMappedPort);
        registry.add("sky.datasource.database", MYSQL::getDatabaseName);
        registry.add("sky.datasource.username", MYSQL::getUsername);
        registry.add("sky.datasource.password", MYSQL::getPassword);
        registry.add("sky.redis.host", REDIS::getHost);
        registry.add("sky.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("sky.redis.password", () -> PASSWORD);
        registry.add("sky.redis.database", () -> 10);
    }

    @Autowired private VoucherOrderService service;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;

    @org.junit.jupiter.api.BeforeEach
    void preloadSqlFixtureStock() {
        for (long id = 2; id <= 6; id++) {
            redis.opsForValue().setIfAbsent("seckill:stock:" + id,
                    String.valueOf(jdbc.queryForObject(
                            "SELECT stock FROM tb_seckill_voucher WHERE voucher_id=?", Integer.class, id)));
        }
    }

    @Test
    void independentWorkersProcessReplayAndRecoverAbandonedMessage() throws Exception {
        // Hold both real transactions so two distinct in-flight consumers can be observed.
        try (Connection connection = dataSource.getConnection(); Statement lock = connection.createStatement()) {
            lock.execute("SELECT GET_LOCK('parallel-order-test', 5)");
            jdbc.execute("CREATE TRIGGER block_parallel_orders BEFORE INSERT ON tb_voucher_order FOR EACH ROW " +
                    "BEGIN IF NEW.voucher_id IN (2,3) THEN " +
                    "DO GET_LOCK('parallel-order-test', 20); DO RELEASE_LOCK('parallel-order-test'); END IF; END");
            long first = 0;
            long second = 0;
            long abandoned = 0;
            List<String> replayIds = new ArrayList<>();
            try {
                first = submit(1001, 2);
                second = submit(1002, 3);
                await(() -> pending().size() == 2, 5000,
                        "Two workers must process orders concurrently while the database is blocked");
                Set<String> consumerNames = new HashSet<>();
                pending().forEach(message -> consumerNames.add(message.getConsumerName()));
                assertEquals(2, consumerNames.size(), "Each worker needs its own Redis consumer identity");
                assertEquals(0, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM tb_voucher_order WHERE voucher_id IN (2,3,4)", Integer.class));

                abandoned = submit(1003, 4);
                List<MapRecord<String, Object, Object>> records = redis.opsForStream().read(
                        Consumer.from("g1", "crashed-worker"), StreamReadOptions.empty().count(1),
                        StreamOffset.create("stream.orders", ReadOffset.lastConsumed()));
                assertNotNull(records);
                assertEquals(1, records.size());
                assertEquals(String.valueOf(abandoned), records.get(0).getValue().get("id"));

                // Replay the same order while its first delivery is still uncommitted.
                replayIds.add(replay(first, 1001, 2));
                replayIds.add(replay(first, 1001, 2));
            } finally {
                lock.execute("SELECT RELEASE_LOCK('parallel-order-test')");
                jdbc.execute("DROP TRIGGER block_parallel_orders");
            }
            awaitSuccess(first);
            awaitSuccess(second);
            awaitSuccess(abandoned);
            for (String replayId : replayIds) {
                await(() -> redis.hasKey("seckill:order:finalized:" + replayId),
                        10000, "Replayed message must complete idempotently");
            }
            await(() -> pending().isEmpty(), 10000, "Every delivered message must be acknowledged");
            assertEquals(3, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM tb_voucher_order WHERE voucher_id IN (2,3,4)", Integer.class));
            for (int voucher = 2; voucher <= 4; voucher++) {
                assertStock(voucher, 4);
            }
            assertEquals(0L, redis.opsForStream().size("stream.orders.dlq"));
        }
    }

    @Test
    void concurrentSameUserAdmissionCreatesOnlyOneOrder() throws Exception {
        ExecutorService callers = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> results = new ArrayList<>();
        try {
            for (int i = 0; i < 16; i++) {
                results.add(callers.submit(() -> {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    try {
                        return submit(1005, 5);
                    } catch (BaseException duplicate) {
                        assertEquals("Duplicate voucher order is not allowed", duplicate.getMessage());
                        return null;
                    }
                }));
            }
            start.countDown();
            List<Long> accepted = new ArrayList<>();
            for (Future<Long> result : results) {
                Long id = result.get(10, TimeUnit.SECONDS);
                if (id != null) accepted.add(id);
            }
            assertEquals(1, accepted.size());
            awaitSuccess(accepted.get(0));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM tb_voucher_order WHERE voucher_id=5", Integer.class));
            assertStock(5, 4);
        } finally {
            callers.shutdownNow();
        }
    }

    @Test
    void failedTransactionIsRetriedByParallelConsumersWithoutLosingStock() throws Exception {
        jdbc.execute("CREATE TRIGGER fail_parallel_order BEFORE INSERT ON tb_voucher_order FOR EACH ROW " +
                "BEGIN IF NEW.voucher_id=6 THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='temporary test failure'; END IF; END");
        long orderId;
        try {
            orderId = submit(1006, 6);
            await(() -> !pending().isEmpty(), 5000, "Failed order must remain pending");
            String recordId = pending().get(0).getIdAsString();
            await(() -> redis.hasKey("seckill:order:retry:" + recordId), 5000, "Failed delivery must record a retry");
        } finally {
            jdbc.execute("DROP TRIGGER fail_parallel_order");
        }
        awaitSuccess(orderId);
        await(() -> pending().isEmpty(), 5000, "Retry must acknowledge its own pending delivery");
        assertStock(6, 4);
    }

    @Test
    void parallelBuyersCannotOversellFiveAvailableVouchers() throws Exception {
        jdbc.update("INSERT INTO tb_seckill_voucher(voucher_id,stock,begin_time,end_time) " +
                "VALUES(7,5,DATE_SUB(NOW(),INTERVAL 1 DAY),DATE_ADD(NOW(),INTERVAL 1 DAY))");
        redis.opsForValue().set("seckill:stock:7", "5");
        ExecutorService callers = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> results = new ArrayList<>();
        try {
            for (int i = 0; i < 24; i++) {
                final long user = 2000 + i;
                results.add(callers.submit(() -> {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    try {
                        return submit(user, 7);
                    } catch (BaseException soldOut) {
                        assertEquals("Out of stock", soldOut.getMessage());
                        return null;
                    }
                }));
            }
            start.countDown();
            List<Long> accepted = new ArrayList<>();
            for (Future<Long> result : results) {
                Long id = result.get(10, TimeUnit.SECONDS);
                if (id != null) accepted.add(id);
            }
            assertEquals(5, accepted.size());
            for (Long id : accepted) awaitSuccess(id);
            assertEquals(5, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM tb_voucher_order WHERE voucher_id=7", Integer.class));
            assertStock(7, 0);
        } finally {
            callers.shutdownNow();
        }
    }

    private long submit(long user, long voucher) {
        BaseContext.setCurrentId(user);
        try {
            return service.seckillVoucher(voucher);
        } finally {
            BaseContext.removeCurrentId();
        }
    }

    private String replay(long id, long user, long voucher) {
        Map<String, String> message = new HashMap<>();
        message.put("id", String.valueOf(id));
        message.put("userId", String.valueOf(user));
        message.put("voucherId", String.valueOf(voucher));
        return redis.opsForStream().add("stream.orders", message).getValue();
    }

    private PendingMessages pending() {
        return redis.opsForStream().pending("stream.orders", "g1", Range.unbounded(), 20);
    }

    private void awaitSuccess(long id) throws Exception {
        await(() -> "SUCCESS".equals(redis.opsForHash().get("seckill:order:status:" + id, "status")),
                15000, "Order must reach SUCCESS: " + id);
    }

    private void assertStock(int voucher, int expected) {
        assertEquals(expected, jdbc.queryForObject(
                "SELECT stock FROM tb_seckill_voucher WHERE voucher_id=?", Integer.class, voucher));
        assertEquals(String.valueOf(expected), redis.opsForValue().get("seckill:stock:" + voucher));
    }

    private void await(BooleanSupplier condition, long timeoutMs, String message) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(25);
        }
        fail(message);
    }
}
