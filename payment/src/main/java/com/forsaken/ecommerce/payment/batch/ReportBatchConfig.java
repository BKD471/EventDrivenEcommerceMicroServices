package com.forsaken.ecommerce.payment.batch;

import com.forsaken.ecommerce.payment.service.PaymentReportService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ItemWriter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.PlatformTransactionManager;

import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.beans.factory.annotation.Value;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/** Restartable daily payment summary job: one item per day, each day regenerated in its own transaction. */
@Configuration
public class ReportBatchConfig {

    public static final String DAILY_SUMMARY_JOB = "dailyPaymentSummaryJob";

    @Bean
    @StepScope
    public DayWindowReader reportDayReader(final ReportBatchProperties properties,
                                         @Value("#{jobParameters['runAt']}") final Long runAt) {
        final LocalDate reportDate = Instant.ofEpochMilli(runAt).atZone(ZoneOffset.UTC).toLocalDate();
        return new DayWindowReader(properties.lookbackDays(), () -> reportDate);
    }

    @Bean
    public Job dailyPaymentSummaryJob(
            final JobRepository jobRepository,
            final PlatformTransactionManager transactionManager,
            final PaymentReportService reportService,
            final ReportBatchProperties properties,
            final MeterRegistry meterRegistry,
            final DayWindowReader reportDayReader
    ) {
        final ItemWriter<LocalDate> writer = chunk -> chunk.getItems().forEach(reportService::summarizeDay);
        final Step step = new StepBuilder(DAILY_SUMMARY_JOB + "Step", jobRepository)
                .<LocalDate, LocalDate>chunk(properties.chunkSize(), transactionManager)
                .reader(reportDayReader)
                .writer(writer)
                .faultTolerant()
                .retry(TransientDataAccessException.class)
                .retryLimit(properties.retryLimit())
                .skip(TransientDataAccessException.class)
                .skipLimit(properties.skipLimit())
                .listener(new ReportStepListener(DAILY_SUMMARY_JOB, meterRegistry))
                .build();
        return new JobBuilder(DAILY_SUMMARY_JOB, jobRepository).start(step).build();
    }
}
