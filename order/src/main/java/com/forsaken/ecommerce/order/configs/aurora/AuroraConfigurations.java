package com.forsaken.ecommerce.order.configs.aurora;

import org.springframework.context.annotation.Profile;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;

@Profile("!k8s")
@Configuration
@RequiredArgsConstructor
public class AuroraConfigurations {

    private final AwsDbCredentials dbCredentials;

    @Bean
    public DataSource dataSource() {
        final String jdbcUrl = String.format("jdbc:postgresql://%s:%s/%s",
                dbCredentials.host(), dbCredentials.port(), dbCredentials.dbName());

        final DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.postgresql.Driver");
        dataSource.setUrl(jdbcUrl);
        dataSource.setUsername(dbCredentials.userName());
        dataSource.setPassword(dbCredentials.password());
        return dataSource;
    }
}
