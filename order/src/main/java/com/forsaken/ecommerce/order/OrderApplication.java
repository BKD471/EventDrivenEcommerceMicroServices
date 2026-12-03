package com.forsaken.ecommerce.order;

import com.forsaken.ecommerce.common.batch.BatchMetadataPurgeConfiguration;
import com.forsaken.ecommerce.common.batch.ClusterBatchConfiguration;
import com.forsaken.ecommerce.common.batch.DailyReportProcess;
import com.forsaken.ecommerce.order.batch.DailyReportConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableFeignClients
@EnableJpaAuditing
@ConfigurationPropertiesScan
@EnableCaching
@EnableScheduling
@Import({BatchMetadataPurgeConfiguration.class, ClusterBatchConfiguration.class})
public class OrderApplication {

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "--daily-report".equals(args[0])) {
            DailyReportProcess.run(DailyReportConfiguration.class);
            return;
        }
        SpringApplication.run(OrderApplication.class, args);
    }
}
