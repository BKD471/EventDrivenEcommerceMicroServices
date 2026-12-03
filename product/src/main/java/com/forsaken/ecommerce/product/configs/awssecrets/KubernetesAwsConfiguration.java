package com.forsaken.ecommerce.product.configs.awssecrets;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Uses the SDK default credential chain (including Kubernetes workload identity). */
@Configuration
@Profile("k8s")
public class KubernetesAwsConfiguration {

    @Bean
    public AwsAccessCredentials awsAccessCredentials(@Value("${AWS_REGION:ap-south-1}") final String region) {
        // Empty static keys deliberately select the default credentials provider in the clients.
        return AwsAccessCredentials.builder().region(region).build();
    }
}
