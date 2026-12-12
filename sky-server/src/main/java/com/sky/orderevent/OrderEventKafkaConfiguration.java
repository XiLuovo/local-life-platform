package com.sky.orderevent;

import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.MicrometerConsumerListener;
import org.springframework.kafka.core.MicrometerProducerListener;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import java.time.Duration;
import java.util.Map;

@Configuration
@EnableKafka
@ConditionalOnProperty(prefix = "sky.order-events", name = "enabled", havingValue = "true")
public class OrderEventKafkaConfiguration {

    @Bean
    public DefaultKafkaProducerFactory<String, String> orderEventProducerFactory(
            KafkaProperties kafka, MeterRegistry registry) {
        Map<String, Object> config = kafka.buildProducerProperties();
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        config.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        config.put(ProducerConfig.CLIENT_ID_CONFIG, "order-events-publisher");
        config.putIfAbsent(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 10000);
        config.putIfAbsent(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 3000);
        config.putIfAbsent(ProducerConfig.MAX_BLOCK_MS_CONFIG, 1000);
        DefaultKafkaProducerFactory<String, String> factory = new DefaultKafkaProducerFactory<>(config);
        factory.addListener(new MicrometerProducerListener<>(registry));
        return factory;
    }

    @Bean
    public KafkaTemplate<String, String> orderEventKafkaTemplate(
            DefaultKafkaProducerFactory<String, String> orderEventProducerFactory) {
        return new KafkaTemplate<>(orderEventProducerFactory);
    }

    @Bean
    public KafkaAdmin.NewTopics orderEventTopics(OrderEventProperties properties) {
        return new KafkaAdmin.NewTopics(
                TopicBuilder.name(properties.getTopic()).partitions(properties.getPartitions())
                        .replicas(properties.getReplicas()).config(TopicConfig.RETENTION_MS_CONFIG, "604800000").build(),
                TopicBuilder.name(properties.notificationDeadLetterTopic()).partitions(properties.getPartitions())
                        .replicas(properties.getReplicas()).config(TopicConfig.RETENTION_MS_CONFIG, "2592000000").build(),
                TopicBuilder.name(properties.statisticsDeadLetterTopic()).partitions(properties.getPartitions())
                        .replicas(properties.getReplicas()).config(TopicConfig.RETENTION_MS_CONFIG, "2592000000").build());
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, String> notificationKafkaListenerFactory(
            KafkaProperties kafka, OrderEventProperties properties, KafkaTemplate<String, String> template,
            OrderEventMetrics metrics, MeterRegistry registry) {
        return listenerFactory(kafka, properties, template, metrics, registry,
                OrderEventProjections.NOTIFICATIONS, properties.notificationDeadLetterTopic());
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, String> paymentStatisticsKafkaListenerFactory(
            KafkaProperties kafka, OrderEventProperties properties, KafkaTemplate<String, String> template,
            OrderEventMetrics metrics, MeterRegistry registry) {
        return listenerFactory(kafka, properties, template, metrics, registry,
                OrderEventProjections.PAYMENT_STATISTICS, properties.statisticsDeadLetterTopic());
    }

    private ConcurrentKafkaListenerContainerFactory<String, String> listenerFactory(
            KafkaProperties kafka, OrderEventProperties properties, KafkaTemplate<String, String> template,
            OrderEventMetrics metrics, MeterRegistry registry, String stage, String deadLetterTopic) {
        Map<String, Object> config = kafka.buildConsumerProperties();
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 20);
        DefaultKafkaConsumerFactory<String, String> consumers = new DefaultKafkaConsumerFactory<>(config);
        consumers.addListener(new MicrometerConsumerListener<>(registry));

        DeadLetterPublishingRecoverer deadLetter = new DeadLetterPublishingRecoverer(template,
                (record, error) -> new TopicPartition(deadLetterTopic, record.partition()));
        deadLetter.setFailIfSendResultIsError(true);
        // DLTs are created with the same partition count. Keep the original
        // partition and let a missing destination fail without a long metadata probe.
        deadLetter.setVerifyPartition(false);
        deadLetter.setWaitForSendResultTimeout(Duration.ofMillis(properties.getSendTimeoutMs()));
        deadLetter.setAppendOriginalHeaders(false);
        DefaultErrorHandler errors = new DefaultErrorHandler((record, error) -> {
            try {
                deadLetter.accept(record, error);
                metrics.record(stage, "dead-letter");
            } catch (RuntimeException failure) {
                metrics.record(stage, "dead-letter-failure");
                throw failure;
            }
        }, new FixedBackOff(properties.getConsumerRetryDelayMs(), properties.getConsumerRetries()));
        errors.addNotRetryableExceptions(OrderEventCodec.InvalidOrderEventException.class);
        errors.setRetryListeners((record, error, attempt) -> metrics.record(stage, attempt > 1 ? "retry" : "failure"));
        errors.setAckAfterHandle(true);

        ConcurrentKafkaListenerContainerFactory<String, String> factory = new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumers);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        factory.getContainerProperties().setSyncCommits(true);
        factory.setCommonErrorHandler(errors);
        return factory;
    }
}
