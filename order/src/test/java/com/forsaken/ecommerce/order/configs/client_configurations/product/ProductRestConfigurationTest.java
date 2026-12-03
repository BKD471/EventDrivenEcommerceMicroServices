package com.forsaken.ecommerce.order.configs.client_configurations.product;

import org.apache.hc.client5.http.config.Configurable;
import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class ProductRestConfigurationTest {
    @Test
    void configuresTimeoutsInMillisecondsRatherThanDays() throws Exception {
        final var properties = new ProductClientProperties(
                URI.create("http://product-service:8050"), Duration.ofSeconds(2), Duration.ofSeconds(5));
        try (var client = new ProductRestConfiguration(properties).productHttpClient()) {
            final var config = ((Configurable) client).getConfig();
            assertThat(config.getConnectTimeout()).isEqualTo(Timeout.ofSeconds(2));
            assertThat(config.getResponseTimeout()).isEqualTo(Timeout.ofSeconds(5));
        }
    }
}
