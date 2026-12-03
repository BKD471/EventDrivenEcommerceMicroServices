package com.forsaken.ecommerce.notification.configs.dynamodb;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Uses the SDK default credential chain (including Kubernetes workload identity). */
@Configuration
@Profile("k8s")
public class KubernetesAwsConfiguration {

    @Bean
    public AwsCredentialsProperties awsCredentialsProperties(@Value("${AWS_REGION:ap-south-1}") final String region) {
        // Empty static keys deliberately select the default credentials provider in the clients.
        return AwsCredentialsProperties.builder().region(region).build();
    }
}
