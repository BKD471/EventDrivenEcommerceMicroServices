package com.forsaken.ecommerce.common.batch;

import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.*;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.repository.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.repository.JobRepository;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClusterJobLockTest {
    @Test void competingReplicaCannotLaunch() throws Throwable {
        var source = mock(DataSource.class); var connection = mock(Connection.class);
        var statement = mock(PreparedStatement.class); var result = mock(ResultSet.class);
        var invocation = mock(ProceedingJoinPoint.class); var job = mock(Job.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(result); when(result.next()).thenReturn(true);
        when(result.getBoolean(1)).thenReturn(false);
        when(job.getName()).thenReturn("report"); when(invocation.getArgs()).thenReturn(new Object[]{job, new JobParameters()});
        var lock = new ClusterJobLock(source, mock(JobExplorer.class), mock(JobRepository.class));
        assertThrows(JobExecutionAlreadyRunningException.class, () -> lock.launch(invocation));
        verify(invocation, never()).proceed(); verify(connection).close();
    }

    @Test void abandonedExecutionAndStepBecomeRestartable() {
        var explorer = mock(JobExplorer.class); var repository = mock(JobRepository.class);
        var execution = new JobExecution(new JobInstance(1L, "report"), 2L, new JobParameters());
        execution.setStatus(BatchStatus.STARTED);
        var step = execution.createStepExecution("write"); step.setStatus(BatchStatus.STARTED);
        when(explorer.findRunningJobExecutions("report")).thenReturn(Set.of(execution));
        var lock = new ClusterJobLock(mock(DataSource.class), explorer, repository);
        assertSame(execution.getJobParameters(), lock.recoverAbandoned("report"));
        assertEquals(BatchStatus.FAILED, execution.getStatus()); assertEquals(BatchStatus.FAILED, step.getStatus());
        assertNotNull(execution.getEndTime()); verify(repository).update(step); verify(repository).update(execution);
    }

    @Test void jobFailureStillReleasesSessionLock() throws Throwable {
        var source = mock(DataSource.class); var connection = mock(Connection.class);
        var statement = mock(PreparedStatement.class); var result = mock(ResultSet.class);
        var invocation = mock(ProceedingJoinPoint.class); var job = mock(Job.class); var explorer = mock(JobExplorer.class);
        when(source.getConnection()).thenReturn(connection); when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(result); when(result.next()).thenReturn(true); when(result.getBoolean(1)).thenReturn(true);
        when(job.getName()).thenReturn("report"); when(invocation.getArgs()).thenReturn(new Object[]{job, new JobParameters()});
        when(explorer.findRunningJobExecutions("report")).thenReturn(Set.of());
        when(invocation.proceed()).thenThrow(new IllegalStateException("failed job"));
        var lock = new ClusterJobLock(source, explorer, mock(JobRepository.class));
        assertThrows(IllegalStateException.class, () -> lock.launch(invocation));
        verify(connection).prepareStatement("select pg_advisory_unlock(hashtextextended(?, 0))");
        verify(connection).close();
    }
}
