package com.forsaken.ecommerce.notification.configs.kafka;

import com.forsaken.ecommerce.notification.models.EventType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.avro.specific.SpecificRecordBase;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.SerializationException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.util.backoff.FixedBackOff;



@Configuration
@RequiredArgsConstructor
@Slf4j
public class KafkaErrorHandlerConfigurations {

    private final KafkaProperties kafkaProperties;
    private final KafkaDlqProperties kafkaDlqProperties;


    @Bean
    public DefaultErrorHandler errorHandler(
            @Qualifier("dlqKafkaTemplate")
            KafkaTemplate<String, SpecificRecordBase> dlqKafkaTemplate
    ) {
        final DefaultErrorHandler handler = getDefaultErrorHandler(dlqKafkaTemplate);
        // A competing/expired lease can outlast the ordinary business-failure retry budget.
        handler.setBackOffFunction((record, exception) -> {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof DeliveryInProgressException) {
                    return new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS);
                }
            }
            return null; // use the configured finite retries and DLQ for actual delivery failures
        });
        handler.addNotRetryableExceptions(SerializationException.class);
        handler.setRetryListeners((record, ex, deliveryAttempt) ->
                log.warn("Retry #{} for topic={} partition={} offset={} key={} error={}",
                        deliveryAttempt,
                        record.topic(),
                        record.partition(),
                        record.offset(),
                        record.key(),
                        ex.getMessage())
        );
        return handler;
    }

    private DefaultErrorHandler getDefaultErrorHandler(final KafkaTemplate<String, SpecificRecordBase> dlqKafkaTemplate) {
        final DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                dlqKafkaTemplate,
                (record, ex) -> resolveDlqPartition(record)
        );

        recoverer.setFailIfSendResultIsError(true);

        // Exponential backoff: maxAttempts = dlq.maxAttempts (3) => (attempts include initial? DefaultErrorHandler will do attempts)
        final ExponentialBackOffWithMaxRetries backOff =
                new ExponentialBackOffWithMaxRetries(kafkaDlqProperties.maxRetries());
        backOff.setInitialInterval(kafkaDlqProperties.backOffInterval());
        backOff.setMultiplier(kafkaDlqProperties.multiplier());
        backOff.setMaxInterval(kafkaDlqProperties.maxInterval());

        final DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        return handler;
    }

    /**
     * Resolves event type based on source topic.
     * <p>
     * Package-private for test visibility.
     */
    EventType resolveEventType(final String sourceTopic) {
        return switch (sourceTopic) {
            case null -> throw new IllegalArgumentException(
                    "No DLQ mapping configured for source topic: null"
            );
            case String topicName when topicName.equals(kafkaProperties.paymentTopicName()) -> EventType.PAYMENT;
            case String topicName when topicName.equals(kafkaProperties.orderTopicName()) -> EventType.ORDER;
            default -> throw new IllegalArgumentException(
                    "No DLQ mapping configured for source topic: " + sourceTopic
            );
        };
    }

    /**
     * Resolves dlq partition type based on source record.
     * <p>
     * Package-private for test visibility.
     */
    TopicPartition resolveDlqPartition(final ConsumerRecord<?, ?> record) {
        final EventType eventType = resolveEventType(record.topic());
        final String dlqTopic = switch (eventType) {
            case PAYMENT -> kafkaDlqProperties.paymentDlqTopicName();
            case ORDER -> kafkaDlqProperties.orderDlqTopicName();
        };
        return new TopicPartition(dlqTopic, record.partition());
    }
}
