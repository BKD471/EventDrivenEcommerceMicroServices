package com.forsaken.ecommerce.common.batch;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.repository.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.repository.JobRepository;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDateTime;

/**
 * Serializes each named job across replicas, using a dedicated checked-out connection.
 * The synchronous launcher holds ownership through job completion. PostgreSQL releases the lock
 * when a process/connection dies. All launches must use this proxied launcher.
 */
@Aspect
public class ClusterJobLock {
    private final DataSource dataSource;
    private final JobExplorer explorer;
    private final JobRepository repository;

    public ClusterJobLock(DataSource dataSource, JobExplorer explorer, JobRepository repository) {
        this.dataSource = dataSource;
        this.explorer = explorer;
        this.repository = repository;
    }

    @Around("execution(* org.springframework.batch.core.launch.JobLauncher+.run(..))")
    public Object launch(ProceedingJoinPoint invocation) throws Throwable {
        final String name = ((Job) invocation.getArgs()[0]).getName();
        try (Connection connection = dataSource.getConnection()) {
            if (!lock(connection, "pg_try_advisory_lock", name)) {
                throw new JobExecutionAlreadyRunningException("Another replica owns job " + name);
            }
            try {
                // No other managed launcher can still be executing this job while we own the lock.
                final JobParameters interrupted = recoverAbandoned(name);
                return interrupted == null ? invocation.proceed()
                        : invocation.proceed(new Object[]{invocation.getArgs()[0], interrupted});
            } finally {
                try {
                    if (!lock(connection, "pg_advisory_unlock", name)) {
                        throw new IllegalStateException("Lost scheduler ownership for " + name);
                    }
                } catch (Exception unlockFailure) {
                    // Never return a session with an uncertain advisory lock to the connection pool.
                    connection.abort(Runnable::run);
                    throw unlockFailure;
                }
            }
        }
    }

    private static boolean lock(Connection connection, String function, String name) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "select " + function + "(hashtextextended(?, 0))")) {
            statement.setString(1, "ecommerce-batch:" + name);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    JobParameters recoverAbandoned(String name) {
        final var abandoned = explorer.findRunningJobExecutions(name).stream()
                .sorted(java.util.Comparator.comparing(JobExecution::getId)).toList();
        for (JobExecution execution : abandoned) {
            final LocalDateTime now = LocalDateTime.now();
            execution.getStepExecutions().stream().filter(step -> step.getStatus().isRunning()).forEach(step -> {
                step.setStatus(BatchStatus.FAILED);
                step.setExitStatus(ExitStatus.FAILED.addExitDescription("Previous cluster worker lost ownership"));
                step.setEndTime(now);
                repository.update(step);
            });
            execution.setStatus(BatchStatus.FAILED);
            execution.setExitStatus(ExitStatus.FAILED.addExitDescription("Previous cluster worker lost ownership"));
            execution.setEndTime(now);
            repository.update(execution);
        }
        return abandoned.isEmpty() ? null : abandoned.get(0).getJobParameters();
    }
}
