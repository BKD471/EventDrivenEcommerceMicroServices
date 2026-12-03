package com.forsaken.ecommerce.common.batch;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.*;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobInstanceAlreadyCompleteException;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DailyReportProcessTest {
    private final JobLauncher launcher = mock(JobLauncher.class);
    private final Job job = mock(Job.class);
    private final LocalDate date = LocalDate.of(2026, 6, 12);
    private final JobParameters today = new JobParametersBuilder()
            .addLong("runAt", date.toEpochDay() * 86_400_000L).toJobParameters();

    @Test
    void completesRequestedDayAfterRecoveringAnEarlierRun() throws Exception {
        JobParameters earlier = new JobParametersBuilder().addLong("runAt", 0L).toJobParameters();
        when(launcher.run(job, today)).thenReturn(execution(earlier, BatchStatus.COMPLETED),
                execution(today, BatchStatus.COMPLETED));
        DailyReportProcess.execute(launcher, job, date);
        verify(launcher, times(2)).run(job, today);
    }

    @Test
    void failedBatchMakesProcessFail() throws Exception {
        when(launcher.run(job, today)).thenReturn(execution(today, BatchStatus.FAILED));
        assertThrows(IllegalStateException.class, () -> DailyReportProcess.execute(launcher, job, date));
    }

    @Test
    void alreadyCompletedDayIsSuccessful() throws Exception {
        when(launcher.run(job, today)).thenThrow(new JobInstanceAlreadyCompleteException("done"));
        assertDoesNotThrow(() -> DailyReportProcess.execute(launcher, job, date));
    }

    private JobExecution execution(JobParameters parameters, BatchStatus status) {
        JobExecution result = new JobExecution(1L, parameters);
        result.setStatus(status);
        return result;
    }
}
