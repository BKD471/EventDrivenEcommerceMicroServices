package com.forsaken.ecommerce.order.configs.aurora;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class KubernetesDataSourceTest {
    @Test
    void k8sUsesBoundedBootPoolWithoutAwsSecretLookup() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
                .withUserConfiguration(PropertyScan.class, AuroraConfigurations.class,
                        AwsAuroraConfig.class, AwsClientConfig.class)
                .withPropertyValues("spring.profiles.active=k8s",
                        "spring.datasource.url=jdbc:h2:mem:k8s-config",
                        "spring.datasource.hikari.maximum-pool-size=7",
                        "spring.datasource.hikari.minimum-idle=1")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(HikariDataSource.class);
                    assertThat(context).doesNotHaveBean(AwsDbCredentials.class);
                    assertThat(context).doesNotHaveBean(SecretsManagerProperties.class);
                    final var pool = context.getBean(HikariDataSource.class);
                    assertThat(pool.getMaximumPoolSize()).isEqualTo(7);
                    assertThat(pool.getMinimumIdle()).isEqualTo(1);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @ConfigurationPropertiesScan(basePackageClasses = SecretsManagerProperties.class)
    static class PropertyScan { }
}
