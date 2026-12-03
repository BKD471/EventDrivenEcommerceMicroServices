package com.forsaken.ecommerce.customer.configs.awssecrets;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Uses the SDK default credential chain (including Kubernetes workload identity). */
@Configuration
@Profile("k8s")
public class KubernetesAwsConfiguration {

    @Bean
    public AwsCredentials awsCredentials(@Value("${AWS_REGION:ap-south-1}") final String region) {
        // Empty static keys deliberately select the default credentials provider in the clients.
        return AwsCredentials.builder().region(region).build();
    }
}
