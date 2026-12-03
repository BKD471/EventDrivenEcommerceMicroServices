package com.forsaken.ecommerce.product.configs.awssecrets;


import org.springframework.context.annotation.Profile;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Profile("!k8s")
@Validated
@ConfigurationProperties(prefix = "aws.secretsmanager")
public record SecretsManagerProperties(
        @NotBlank
        String accessSecretName,

        @NotBlank
        String dbSecretName
) {
}

