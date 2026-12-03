package com.forsaken.ecommerce.notification.configs.kafka;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/** Common Kafka/Schema Registry client settings, including SASL and TLS properties. */
@ConfigurationProperties(prefix = "spring.kafka")
public record KafkaClientProperties(Map<String, String> properties) {
    public KafkaClientProperties {
        properties = properties == null ? Map.of() : Map.copyOf(properties);
    }
}
