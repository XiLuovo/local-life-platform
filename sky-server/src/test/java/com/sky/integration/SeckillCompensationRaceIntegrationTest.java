package com.sky.integration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.ByteRecord;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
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

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Local experiment at the Redis compensation boundary, with a real XCLAIM.
 * The deliberately unsafe split implementation exists only in this test; it
 * does not represent a historical version of the application. The default
 * exercises the production Lua. Set -Dseckill.compensation.experiment=split
 * to see the same stock invariant fail deterministically (expected 6, actual 7).
 * MySQL failure classification and the production idle-time scheduler are outside scope.
 */
@Testcontainers
class SeckillCompensationRaceIntegrationTest {
    private static final String STREAM = "stream.orders";
    private static final String GROUP = "g1";
    private static final String STOCK = "seckill:stock:10";
    private static final String COMPENSATED = "seckill:order:compensated:30";
    private static final String FINALIZED_PREFIX = "seckill:order:finalized:";

    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(
            DockerImageName.parse("redis:7.2-alpine")).withExposedPorts(6379);

    private static LettuceConnectionFactory factoryA;
    private static LettuceConnectionFactory factoryB;
    private static StringRedisTemplate redisA;
    private static StringRedisTemplate redisB;
    private static final DefaultRedisScript<Long> FAIL = new DefaultRedisScript<>();

    @BeforeAll
    static void connect() {
        factoryA = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factoryA.afterPropertiesSet();
        redisA = new StringRedisTemplate(factoryA);
        factoryB = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factoryB.afterPropertiesSet();
        redisB = new StringRedisTemplate(factoryB);
        FAIL.setLocation(new ClassPathResource("seckill_fail.lua"));
        FAIL.setResultType(Long.class);
    }

    @AfterAll
    static void disconnect() {
        if (factoryB != null) {
            factoryB.destroy();
        }
        if (factoryA != null) {
            factoryA.destroy();
        }
    }

    @BeforeEach
    void prepareSingleReservation() {
        // Clear only this test-owned container, never an application Redis.
        redisA.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushDb();
            connection.streamCommands().xGroupCreate(
                    redisA.getStringSerializer().serialize(STREAM),
                    GROUP, ReadOffset.from("0-0"), true);
            return null;
        });
        // One reservation already reduced stock from 6 to 5.
        redisA.opsForValue().set(STOCK, "5");
        redisA.opsForSet().add("seckill:order:10", "20");
        redisA.opsForHash().put("seckill:order:status:30", "status", "PENDING");
    }

    @Test
    @Timeout(45)
    void sameMessageClaimedByAnotherConsumerMustRestoreStockOnlyOnce() throws Exception {
        String mode = System.getProperty("seckill.compensation.experiment", "lua");
        assertThat(mode).isIn("split", "lua");
        boolean split = "split".equals(mode);
        String recordId = deliverToA();
        CountDownLatch aPaused = new CountDownLatch(1);
        CountDownLatch resumeA = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<Long> originalWorker = null;
        try {
            originalWorker = executor.submit(() -> compensate(redisA, recordId, split, "A", () -> {
                // Split: pause after reading markers. Lua: pause before the whole script;
                // the application cannot suspend a Lua script between its Redis commands.
                aPaused.countDown();
                await(resumeA, "A was never resumed");
            }));
            await(aPaused, "A did not reach its pause point");
            assertThat(redisB.hasKey(COMPENSATED)).isFalse();
            assertThat(redisB.opsForValue().get(STOCK)).isEqualTo("5");

            claimSameMessageForB(recordId);
            System.out.printf("[compensation-race] mode=%s order=30 record=%s claimed-by=B%n", mode, recordId);
            assertThat(compensate(redisB, recordId, split, "B", () -> { })).isEqualTo(1L);
            assertThat(redisB.opsForValue().get(STOCK)).isEqualTo("6");
            assertThat(redisB.opsForValue().get(COMPENSATED)).isEqualTo("1");

            // A is still alive even though B claimed and acknowledged the message.
            resumeA.countDown();
            Long originalResult = originalWorker.get(10, TimeUnit.SECONDS);
            String finalStock = redisB.opsForValue().get(STOCK);
            System.out.printf("[compensation-race] mode=%s stock=5->6->%s A-result=%s%n",
                    mode, finalStock, originalResult);

            assertThat(redisB.opsForStream().size(STREAM)).isEqualTo(1L);
            assertThat(redisB.opsForStream().pending(STREAM, GROUP).getTotalPendingMessages()).isZero();
            assertThat(finalStock)
                    .as("One reservation must restore exactly one unit, including after XCLAIM")
                    .isEqualTo("6");
            assertThat(originalResult).isZero();
            assertThat(redisB.opsForValue().get(FINALIZED_PREFIX + recordId)).isEqualTo("1");
        } finally {
            resumeA.countDown();
            if (originalWorker != null && !originalWorker.isDone()) {
                originalWorker.cancel(true);
            }
            executor.shutdownNow();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    /**
     * Natural scheduling after a common start gate: no pause/sleep/logging between
     * the split commands. Both modes run all rounds before the stock assertion.
     * This tests competing compensation calls, not ten deliveries by the consumer loop.
     */
    @Test
    @Timeout(180)
    void concurrentRequestsMustRestoreStockOnlyOnceAcross100Rounds() throws Exception {
        String mode = System.getProperty("seckill.compensation.experiment", "lua");
        assertThat(mode).isIn("split", "lua");
        boolean split = "split".equals(mode);
        int rounds = 100;
        int workers = 10;
        List<LettuceConnectionFactory> factories = new ArrayList<>();
        List<StringRedisTemplate> clients = new ArrayList<>();
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        List<String> violations = new ArrayList<>();
        Map<Integer, Integer> stockHistogram = new TreeMap<>();
        try {
            for (int worker = 0; worker < workers; worker++) {
                LettuceConnectionFactory factory = new LettuceConnectionFactory(
                        REDIS.getHost(), REDIS.getMappedPort(6379));
                factories.add(factory);
                factory.afterPropertiesSet();
                StringRedisTemplate client = new StringRedisTemplate(factory);
                assertThat(client.execute((RedisCallback<String>) connection -> connection.ping()))
                        .isEqualTo("PONG");
                clients.add(client);
            }
            // Preload without executing, avoiding a cold EVALSHA miss in the first round.
            redisA.execute((RedisCallback<String>) connection -> connection.scriptingCommands().scriptLoad(
                    redisA.getStringSerializer().serialize(FAIL.getScriptAsString())));
            for (int round = 1; round <= rounds; round++) {
                // All tasks from the previous round have completed before any reset.
                prepareSingleReservation();
                String recordId = deliverToA();
                CountDownLatch ready = new CountDownLatch(workers);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Long>> results = new ArrayList<>();
                try {
                    for (int worker = 0; worker < workers; worker++) {
                        StringRedisTemplate client = clients.get(worker);
                        results.add(executor.submit(() -> {
                            ready.countDown();
                            await(start, "Concurrent requests were never released");
                            return compensate(client, recordId, split, null, () -> { });
                        }));
                    }
                    await(ready, "Not all compensation workers reached the start gate");
                    start.countDown();
                    int restored = 0;
                    for (Future<Long> result : results) {
                        Long outcome = result.get(10, TimeUnit.SECONDS);
                        assertThat(outcome).isIn(0L, 1L);
                        if (outcome == 1L) {
                            restored++;
                        }
                    }
                    int stock = Integer.parseInt(redisA.opsForValue().get(STOCK));
                    assertThat(redisA.opsForValue().get(COMPENSATED)).isEqualTo("1");
                    assertThat(redisA.opsForValue().get(FINALIZED_PREFIX + recordId)).isEqualTo("1");
                    assertThat(redisA.opsForStream().size(STREAM)).isEqualTo(1L);
                    assertThat(redisA.opsForStream().pending(STREAM, GROUP).getTotalPendingMessages()).isZero();
                    stockHistogram.merge(stock, 1, Integer::sum);
                    if (stock != 6 || restored != 1) {
                        violations.add("round=" + round + " stock=" + stock + " restored=" + restored);
                    }
                    if (round % 10 == 0) {
                        System.out.printf("[compensation-contention] mode=%s rounds=%d/%d violations=%d%n",
                                mode, round, rounds, violations.size());
                    }
                } finally {
                    start.countDown();
                    for (Future<Long> result : results) {
                        if (!result.isDone()) {
                            result.cancel(true);
                        }
                    }
                }
            }
            System.out.printf("[compensation-contention] SUMMARY mode=%s rounds=%d workers=%d "
                            + "valid=%d violations=%d stockHistogram=%s%n",
                    mode, rounds, workers, rounds - violations.size(), violations.size(), stockHistogram);
            System.out.printf("[compensation-contention] violationExamples=%s%n",
                    violations.subList(0, Math.min(10, violations.size())));
            assertThat(violations)
                    .as("Every round must finish at stock=6 with exactly one successful compensation")
                    .isEmpty();
        } finally {
            executor.shutdownNow();
            try {
                assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                for (LettuceConnectionFactory factory : factories) {
                    factory.destroy();
                }
            }
        }
    }

    private String deliverToA() {
        Map<String, String> fields = new HashMap<>();
        fields.put("id", "30");
        fields.put("userId", "20");
        fields.put("voucherId", "10");
        RecordId id = redisA.opsForStream().add(STREAM, fields);
        assertThat(id).isNotNull();
        List<MapRecord<String, Object, Object>> records = redisA.opsForStream().read(
                Consumer.from(GROUP, "A"), StreamReadOptions.empty().count(1),
                StreamOffset.create(STREAM, ReadOffset.lastConsumed()));
        assertThat(records).hasSize(1);
        assertThat(records.get(0).getId()).isEqualTo(id);
        return id.getValue();
    }

    private void claimSameMessageForB(String recordId) {
        List<ByteRecord> claimed = redisB.execute((RedisCallback<List<ByteRecord>>) connection ->
                connection.streamCommands().xClaim(
                        redisB.getStringSerializer().serialize(STREAM), GROUP, "B",
                        // Zero idle threshold makes takeover deterministic, without sleeping.
                        // This is not a test of the application's configured timeout.
                        Duration.ZERO, RecordId.of(recordId)));
        assertThat(claimed).hasSize(1);
        assertThat(claimed.get(0).getId().getValue()).isEqualTo(recordId);
        assertThat(claimed.get(0).deserialize(redisB.getStringSerializer()).getValue())
                .containsEntry("id", "30");
        assertThat(redisB.opsForStream().pending(STREAM, GROUP).getPendingMessagesPerConsumer())
                .containsEntry("B", 1L).doesNotContainKey("A");
    }

    private Long compensate(StringRedisTemplate client, String recordId, boolean split,
                            String worker, Runnable pausePoint) {
        if (!split) {
            pausePoint.run();
            return client.execute(FAIL, Collections.emptyList(), "10", "20", "30", recordId,
                    "RESTORE", "0", "local concurrency experiment", "60", "0");
        }

        // Deliberately unsafe lab implementation. Even checking BOTH the message and
        // order markers cannot protect a check-then-act sequence without atomicity.
        boolean finalized = Boolean.TRUE.equals(client.hasKey(FINALIZED_PREFIX + recordId));
        boolean compensated = Boolean.TRUE.equals(client.hasKey(COMPENSATED));
        if (worker != null) {
            System.out.printf("[compensation-race] worker=%s checked finalized=%s compensated=%s%n",
                    worker, finalized, compensated);
        }
        pausePoint.run();
        boolean restore = !finalized && !compensated;
        if (restore) {
            client.opsForValue().increment(STOCK);
            client.opsForValue().set(COMPENSATED, "1", 60, TimeUnit.SECONDS);
        }
        client.opsForValue().set(FINALIZED_PREFIX + recordId, "1", 60, TimeUnit.SECONDS);
        client.opsForStream().acknowledge(STREAM, GROUP, recordId);
        return restore ? 1L : 0L;
    }

    private static void await(CountDownLatch latch, String failureMessage) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).as(failureMessage).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failureMessage, interrupted);
        }
    }
}