package com.forsaken.ecommerce.customer.configs.awssecrets;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class KubernetesAwsConfigurationTest {
    @Test
    void k8sUsesRegionOnlyCredentialsWithoutRequiringLegacySecrets() {
        new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=k8s", "AWS_REGION=eu-west-1")
                .withUserConfiguration(PropertyScan.class, AwsSecretsConfig.class, KubernetesAwsConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AwsCredentials.class);
                    assertThat(context).doesNotHaveBean(AwsSecretsConfig.class);
                    assertThat(context).doesNotHaveBean(SecretsManagerProperties.class);
                    final var credentials = context.getBean(AwsCredentials.class);
                    assertThat(credentials.region()).isEqualTo("eu-west-1");
                    assertThat(credentials.accessKeyId()).isNull();
                    assertThat(credentials.secretKey()).isNull();
                });
    }

    @Configuration(proxyBeanMethods = false)
    @ConfigurationPropertiesScan(basePackageClasses = SecretsManagerProperties.class)
    static class PropertyScan { }
}
