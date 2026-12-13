package com.sky.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sky.orderevent.OrderEventProperties;
import com.sky.orderevent.OrderPaymentCompletion;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.metrics.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("it")
@AutoConfigureMetrics
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderEventsIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("sky_take_out").withUsername("sky")
            .withPassword("integration-test-password")
            .withCommand("--log-bin-trust-function-creators=1");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(
            DockerImageName.parse("redis:7.2-alpine")).withExposedPorts(6379)
            .withCommand("redis-server", "--requirepass", "integration-test-password");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(
            DockerImageName.parse("confluentinc/cp-kafka:7.6.1"))
            .withKraft().withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx512m")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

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
        registry.add("sky.redis.password", () -> "integration-test-password");
        registry.add("sky.redis.database", () -> 10);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("sky.order-events.enabled", () -> true);
        registry.add("sky.order-events.poll-interval-ms", () -> 100);
        registry.add("sky.order-events.retry-delay-ms", () -> 100);
        registry.add("spring.sql.init.mode", () -> "always");
        registry.add("spring.sql.init.schema-locations", () ->
                "classpath:db/00-sky_take_out_base.sql,classpath:db/sky_take_out_local_life.sql,"
                        + "classpath:db/sky_take_out_social.sql,classpath:db/sky_take_out_order_events.sql");
        registry.add("logging.level.com.sky.mapper", () -> "WARN");
    }

    @Autowired
    private TestRestTemplate http;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private KafkaTemplate<String, String> kafka;
    @Autowired
    private OrderEventProperties eventProperties;
    @Autowired
    private OrderPaymentCompletion payments;
    @LocalManagementPort
    private int managementPort;

    @Test
    @Order(1)
    void paidOrderAppearsInMerchantInboxAndPaymentStatistics() throws Exception {
        String user = loginUser();
        String admin = loginAdmin();
        request(HttpMethod.GET, "/admin/order-events/notifications", null, admin, true);
        JsonNode order = createOrder(user);

        JsonNode payment = request(HttpMethod.PUT, "/user/order/payment",
                fields("orderNumber", order.path("orderNumber").asText(), "payMethod", 1), user, false);
        assertThat(payment.path("code").asInt()).isEqualTo(1);

        awaitCondition(() -> {
            JsonNode notices = request(HttpMethod.GET, "/admin/order-events/notifications", null, admin, true);
            assertThat(notices.path("data").isArray()).isTrue();
            assertThat(notices.path("data").findValuesAsText("orderNumber"))
                    .contains(order.path("orderNumber").asText());
        });
        String today = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString();
        awaitCondition(() -> {
            JsonNode stats = request(HttpMethod.GET,
                    "/admin/order-events/payment-statistics?begin=" + today + "&end=" + today,
                    null, admin, true).path("data");
            assertThat(stats.size()).isEqualTo(1);
            assertThat(stats.get(0).path("paidOrderCount").asLong()).isEqualTo(1);
            assertThat(new BigDecimal(stats.get(0).path("paidAmount").asText())).isEqualByComparingTo("18.00");
        });
    }

    @Test
    @Order(2)
    void concurrentCallbacksAndKafkaReplayApplyEachProjectionOnce() throws Exception {
        String user = loginUser();
        String admin = loginAdmin();
        long before = paidCount(admin);
        JsonNode order = createOrder(user);
        String orderNumber = order.path("orderNumber").asText();
        ExecutorService callbacks = Executors.newFixedThreadPool(2);
        try (KafkaConsumer<String, String> observer = observer(eventProperties.getTopic())) {
            Future<?> first = callbacks.submit(() -> payments.complete(orderNumber));
            Future<?> second = callbacks.submit(() -> payments.complete(orderNumber));
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
            ConsumerRecord<String, String> original = recordsFor(observer, order.path("id").asText(), 1).get(0);
            assertEffects(admin, orderNumber, before + 1);

            org.apache.kafka.clients.producer.RecordMetadata replay = kafka.send(eventProperties.getTopic(),
                    original.key(), original.value()).get(10, TimeUnit.SECONDS).getRecordMetadata();
            awaitConsumed(new TopicPartition(replay.topic(), replay.partition()), replay.offset());
            assertEffects(admin, orderNumber, before + 1);
        } finally {
            callbacks.shutdownNow();
        }
    }

    @Test
    @Order(3)
    void brokerAcknowledgementWithoutOutboxConfirmationCanBeRetriedSafely() throws Exception {
        String user = loginUser();
        String admin = loginAdmin();
        long before = paidCount(admin);
        JsonNode order = createOrder(user);
        // This injects the persistent state left by a crash after broker ACK:
        // Kafka has the record, but the outbox cannot record publication success.
        jdbc.execute("CREATE TRIGGER reject_published_marker BEFORE UPDATE ON order_event_outbox "
                + "FOR EACH ROW BEGIN IF NEW.published_at IS NOT NULL AND OLD.published_at IS NULL THEN "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced publication marker failure'; END IF; END");
        ConsumerRecord<String, String> replay;
        try (KafkaConsumer<String, String> observer = observer(eventProperties.getTopic())) {
            pay(user, order);
            List<ConsumerRecord<String, String>> deliveries = recordsFor(observer, order.path("id").asText(), 2);
            assertThat(json.readTree(deliveries.get(0).value()).path("eventId").asText())
                    .isEqualTo(json.readTree(deliveries.get(1).value()).path("eventId").asText());
            replay = deliveries.get(1);
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_published_marker");
        }
        awaitConsumed(new TopicPartition(replay.topic(), replay.partition()), replay.offset());
        assertEffects(admin, order.path("orderNumber").asText(), before + 1);
    }

    @Test
    @Order(4)
    void kafkaOutageDoesNotRollBackPaymentAndDeliveryResumesAfterRecovery() throws Exception {
        String user = loginUser();
        String admin = loginAdmin();
        long before = paidCount(admin);
        JsonNode order = createOrder(user);
        double failedBefore = deliveryCounter("publisher", "failure");
        DockerClientFactory.instance().client().pauseContainerCmd(KAFKA.getContainerId()).exec();
        try {
            pay(user, order);
            JsonNode saved = request(HttpMethod.GET, "/user/order/orderDetail/" + order.path("id").asText(),
                    null, user, false).path("data");
            assertThat(saved.path("payStatus").asInt()).isEqualTo(1);
            awaitCondition(() -> assertThat(deliveryCounter("publisher", "failure")).isGreaterThan(failedBefore));
        } finally {
            DockerClientFactory.instance().client().unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
        assertEffects(admin, order.path("orderNumber").asText(), before + 1);
    }

    @Test
    @Order(5)
    void outboxInsertFailureRollsBackMockPaymentAsOneTransaction() throws Exception {
        String user = loginUser();
        String admin = loginAdmin();
        long before = paidCount(admin);
        JsonNode order = createOrder(user);
        jdbc.execute("CREATE TRIGGER reject_order_event BEFORE INSERT ON order_event_outbox "
                + "FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced outbox insert failure'");
        try {
            ResponseEntity<String> failed = exchange(HttpMethod.PUT, "/user/order/payment",
                    fields("orderNumber", order.path("orderNumber").asText(), "payMethod", 1), user, false);
            assertThat(failed.getStatusCode().is5xxServerError()).isTrue();
            JsonNode saved = request(HttpMethod.GET, "/user/order/orderDetail/" + order.path("id").asText(),
                    null, user, false).path("data");
            assertThat(saved.path("status").asInt()).isEqualTo(1);
            assertThat(saved.path("payStatus").asInt()).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_order_event");
        }
        pay(user, order);
        assertEffects(admin, order.path("orderNumber").asText(), before + 1);
    }

    @Test
    @Order(6)
    void failedStatisticsConsumerUsesItsDlqAndReplayCommitsReceiptWithStatistics() throws Exception {
        String user = loginUser();
        String admin = loginAdmin();
        long before = paidCount(admin);
        JsonNode order = createOrder(user);
        jdbc.execute("CREATE TRIGGER reject_payment_stat BEFORE INSERT ON order_payment_daily_stat "
                + "FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced statistics failure'");
        ConsumerRecord<String, String> deadLetter;
        try (KafkaConsumer<String, String> observer = observer(eventProperties.statisticsDeadLetterTopic())) {
            pay(user, order);
            deadLetter = recordsFor(observer, order.path("id").asText(), 1).get(0);
            awaitCondition(() -> assertThat(noticeCount(admin, order.path("orderNumber").asText())).isEqualTo(1));
            assertThat(paidCount(admin)).isEqualTo(before);
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_payment_stat");
        }
        // Keep eventId unchanged when replaying. The other consumer already succeeded.
        org.apache.kafka.clients.producer.RecordMetadata replay = kafka.send(eventProperties.getTopic(),
                deadLetter.key(), deadLetter.value()).get(10, TimeUnit.SECONDS).getRecordMetadata();
        awaitConsumed(new TopicPartition(replay.topic(), replay.partition()), replay.offset());
        assertEffects(admin, order.path("orderNumber").asText(), before + 1);
    }

    @Test
    @Order(7)
    void expiredLeaseFromAnAbsentPublisherIsTakenOver() throws Exception {
        String user = loginUser();
        String admin = loginAdmin();
        long before = paidCount(admin);
        JsonNode order = createOrder(user);
        jdbc.execute("CREATE TRIGGER orphan_publisher_lease BEFORE INSERT ON order_event_outbox FOR EACH ROW "
                + "SET NEW.lease_token = 'absent-worker', "
                + "NEW.lease_until = TIMESTAMPADD(SECOND, 2, CURRENT_TIMESTAMP(3))");
        try {
            pay(user, order);
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS orphan_publisher_lease");
        }
        assertEffects(admin, order.path("orderNumber").asText(), before + 1);
    }

    private void pay(String user, JsonNode order) throws Exception {
        JsonNode payment = request(HttpMethod.PUT, "/user/order/payment",
                fields("orderNumber", order.path("orderNumber").asText(), "payMethod", 1), user, false);
        assertThat(payment.path("code").asInt()).as(payment.path("msg").asText()).isEqualTo(1);
    }

    @Test
    @Order(8)
    void failedDeadLetterPublicationDoesNotCommitPastTheOriginalRecord() throws Exception {
        String topic = eventProperties.statisticsDeadLetterTopic();
        String key = "invalid-event-" + UUID.randomUUID();
        String invalid = "{\"eventType\":\"OrderPaid\",\"schemaVersion\":99}";
        double failedBefore = deliveryCounter("payment-statistics", "dead-letter-failure");
        org.apache.kafka.clients.producer.RecordMetadata source;
        try (AdminClient admin = AdminClient.create(Collections.singletonMap("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.deleteTopics(Collections.singleton(topic)).all().get(10, TimeUnit.SECONDS);
            try {
                awaitCondition(() -> assertThat(admin.listTopics().names().get(10, TimeUnit.SECONDS)).doesNotContain(topic));
                source = kafka.send(eventProperties.getTopic(), key, invalid).get(10, TimeUnit.SECONDS).getRecordMetadata();
                awaitCondition(() -> assertThat(deliveryCounter("payment-statistics", "dead-letter-failure"))
                        .isGreaterThan(failedBefore));
                OffsetAndMetadata committed = admin.listConsumerGroupOffsets("order-paid-payment-statistics")
                        .partitionsToOffsetAndMetadata().get(10, TimeUnit.SECONDS)
                        .get(new TopicPartition(source.topic(), source.partition()));
                if (committed != null) {
                    assertThat(committed.offset()).isLessThanOrEqualTo(source.offset());
                }
            } finally {
                admin.createTopics(Collections.singleton(new NewTopic(topic, eventProperties.getPartitions(), (short) 1)))
                        .all().get(10, TimeUnit.SECONDS);
            }
        }
        try (KafkaConsumer<String, String> observer = observer(topic)) {
            assertThat(recordsFor(observer, key, 1).get(0).value()).isEqualTo(invalid);
        }
        awaitConsumed(new TopicPartition(source.topic(), source.partition()), source.offset());
    }

    @Test
    @Order(9)
    void merchantInboxRequiresAuthenticationAndKeepsReadStateAcrossQueries() throws Exception {
        assertThat(exchange(HttpMethod.GET, "/admin/order-events/notifications", null, null, true).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        String user = loginUser();
        String admin = loginAdmin();
        long before = paidCount(admin);
        JsonNode order = createOrder(user);
        pay(user, order);
        assertEffects(admin, order.path("orderNumber").asText(), before + 1);
        JsonNode notice = request(HttpMethod.GET, "/admin/order-events/notifications?limit=1", null, admin, true)
                .path("data").get(0);
        assertThat(notice.path("orderNumber").asText()).isEqualTo(order.path("orderNumber").asText());
        String id = notice.path("id").asText();
        request(HttpMethod.PUT, "/admin/order-events/notifications/" + id + "/read", null, admin, true);
        request(HttpMethod.PUT, "/admin/order-events/notifications/" + id + "/read", null, admin, true);
        JsonNode reread = request(HttpMethod.GET, "/admin/order-events/notifications?limit=1", null, admin, true)
                .path("data").get(0);
        assertThat(reread.path("readAt").isTextual()).isTrue();
        for (JsonNode older : request(HttpMethod.GET, "/admin/order-events/notifications?beforeId=" + id,
                null, admin, true).path("data")) {
            assertThat(older.path("id").asLong()).isLessThan(Long.parseLong(id));
        }
    }

    private long paidCount(String admin) throws Exception {
        String today = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString();
        JsonNode stats = request(HttpMethod.GET,
                "/admin/order-events/payment-statistics?begin=" + today + "&end=" + today, null, admin, true).path("data");
        return stats.isEmpty() ? 0 : stats.get(0).path("paidOrderCount").asLong();
    }

    private int noticeCount(String admin, String orderNumber) throws Exception {
        int count = 0;
        for (JsonNode notice : request(HttpMethod.GET, "/admin/order-events/notifications?limit=100", null, admin, true).path("data")) {
            if (orderNumber.equals(notice.path("orderNumber").asText())) count++;
        }
        return count;
    }

    private void assertEffects(String admin, String orderNumber, long expectedPayments) throws Exception {
        awaitCondition(() -> {
            assertThat(noticeCount(admin, orderNumber)).isEqualTo(1);
            assertThat(paidCount(admin)).isEqualTo(expectedPayments);
        });
    }

    private KafkaConsumer<String, String> observer(String topic) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, "integration-observer-" + UUID.randomUUID());
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config);
        consumer.subscribe(Collections.singletonList(topic));
        return consumer;
    }

    private List<ConsumerRecord<String, String>> recordsFor(KafkaConsumer<String, String> consumer,
                                                           String orderId, int count) {
        List<ConsumerRecord<String, String>> result = new ArrayList<>();
        long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
        while (result.size() < count && System.nanoTime() < deadline) {
            for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(250))) {
                if (orderId.equals(record.key())) result.add(record);
            }
        }
        assertThat(result.size()).as("Kafka deliveries for order " + orderId).isGreaterThanOrEqualTo(count);
        return result;
    }

    private void awaitConsumed(TopicPartition partition, long offset) throws Exception {
        try (AdminClient admin = AdminClient.create(Collections.singletonMap("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            awaitCondition(() -> {
                for (String group : new String[]{"order-paid-notifications", "order-paid-payment-statistics"}) {
                    Map<TopicPartition, OffsetAndMetadata> offsets = admin.listConsumerGroupOffsets(group)
                            .partitionsToOffsetAndMetadata().get(10, TimeUnit.SECONDS);
                    assertThat(offsets.get(partition)).as(group + " committed offset").isNotNull();
                    assertThat(offsets.get(partition).offset()).as(group).isGreaterThan(offset);
                }
            });
        }
    }

    private double deliveryCounter(String stage, String outcome) {
        String scrape = http.getForObject("http://localhost:" + managementPort + "/actuator/prometheus", String.class);
        for (String line : scrape.split("\n")) {
            if (line.startsWith("sky_order_events_deliveries_total{") && line.contains("stage=\"" + stage + "\"")
                    && line.contains("outcome=\"" + outcome + "\"")) {
                return Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1));
            }
        }
        throw new AssertionError("Missing delivery metric for " + stage + "/" + outcome);
    }

    private void awaitCondition(CheckedAssertion assertion) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        AssertionError lastFailure = null;
        while (System.nanoTime() < deadline) {
            try {
                assertion.run();
                return;
            } catch (AssertionError failure) {
                lastFailure = failure;
            }
            Thread.sleep(100);
        }
        throw lastFailure == null ? new AssertionError("Condition timed out") : lastFailure;
    }

    private interface CheckedAssertion {
        void run() throws Exception;
    }

    private String loginUser() throws Exception {
        request(HttpMethod.POST, "/user/user/code?phone=13800138000", null, null, false);
        return request(HttpMethod.POST, "/user/user/login",
                fields("phone", "13800138000", "code", "123456"), null, false)
                .path("data").path("token").asText();
    }

    private String loginAdmin() throws Exception {
        return request(HttpMethod.POST, "/admin/employee/login",
                fields("username", "admin", "password", "123456"), null, true)
                .path("data").path("token").asText();
    }

    private JsonNode createOrder(String user) throws Exception {
        request(HttpMethod.DELETE, "/user/shoppingCart/clean", null, user, false);
        request(HttpMethod.POST, "/user/shoppingCart/add", fields("dishId", 1), user, false);
        JsonNode result = request(HttpMethod.POST, "/user/order/submit",
                fields("addressBookId", 1, "payMethod", 1, "tablewareNumber", 1,
                        "tablewareStatus", 1, "deliveryStatus", 1), user, false);
        assertThat(result.path("code").asInt()).as(result.path("msg").asText()).isEqualTo(1);
        return result.path("data");
    }

    private JsonNode request(HttpMethod method, String path, Object body, String token, boolean admin)
            throws Exception {
        ResponseEntity<String> response = exchange(method, path, body, token, admin);
        assertThat(response.getStatusCode()).as(method + " " + path).isEqualTo(HttpStatus.OK);
        return json.readTree(response.getBody());
    }

    private ResponseEntity<String> exchange(HttpMethod method, String path, Object body, String token, boolean admin) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set(admin ? "token" : "authentication", token);
        }
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    private static Map<String, Object> fields(Object... entries) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            result.put((String) entries[i], entries[i + 1]);
        }
        return result;
    }
}
