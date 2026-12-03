package com.forsaken.ecommerce.order.batch;

import com.forsaken.ecommerce.common.batch.ClusterBatchConfiguration;
import com.forsaken.ecommerce.order.order.repository.IOrderRepository;
import com.forsaken.ecommerce.order.order.service.OrderReportService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.batch.BatchAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** Explicit bootstrap source for --daily-report. Service component scanning and schedulers are unnecessary here. */
@EntityScan("com.forsaken.ecommerce.order")
@EnableJpaRepositories(basePackageClasses = IOrderRepository.class)
@EnableConfigurationProperties(ReportBatchProperties.class)
@ImportAutoConfiguration({DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class,
        TransactionAutoConfiguration.class, BatchAutoConfiguration.class})
@Import({ReportBatchConfig.class, OrderReportService.class, ClusterBatchConfiguration.class, SimpleMeterRegistry.class})
public class DailyReportConfiguration {}
