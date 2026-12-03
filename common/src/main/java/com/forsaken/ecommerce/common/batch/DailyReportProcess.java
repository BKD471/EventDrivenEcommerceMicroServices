package com.forsaken.ecommerce.common.batch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobInstanceAlreadyCompleteException;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.time.LocalDate;
import java.time.ZoneOffset;

/** Runs the report in an isolated non-web context and closes its database pool before the container exits. */
public final class DailyReportProcess {
    private static final Logger log = LoggerFactory.getLogger(DailyReportProcess.class);

    private DailyReportProcess() {}

    public static void run(Class<?> configuration) throws Exception {
        try (var context = new SpringApplicationBuilder(configuration)
                .web(WebApplicationType.NONE)
                .profiles("k8s")
                .run("--spring.config.name=daily-report", "--spring.cloud.config.enabled=false")) {
            LocalDate date = context.getEnvironment().getProperty("report.date", LocalDate.class,
                    LocalDate.now(ZoneOffset.UTC));
            execute(context.getBean(JobLauncher.class), context.getBean(Job.class), date);
        }
    }

    static void execute(JobLauncher launcher, Job job, LocalDate date) throws Exception {
        JobParameters requested = new JobParametersBuilder()
                .addLong("runAt", date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                .toJobParameters();
        try {
            JobExecution result;
            do {
                result = launcher.run(job, requested);
                if (result.getStatus() != BatchStatus.COMPLETED) {
                    throw new IllegalStateException(job.getName() + " ended with " + result.getStatus()
                            + " for " + result.getJobParameters());
                }
                // The cluster lock can first recover an abandoned execution with an earlier date.
                // Keep today's launch pending until its own execution has completed.
            } while (!requested.equals(result.getJobParameters()));
        } catch (JobInstanceAlreadyCompleteException completed) {
            log.info("{} already completed for {}", job.getName(), date);
        }
    }
}
