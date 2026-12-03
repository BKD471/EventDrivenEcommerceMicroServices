package com.forsaken.ecommerce.common.batch;

import org.springframework.batch.core.launch.support.TaskExecutorJobLauncher;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Profile;
import org.springframework.core.task.SyncTaskExecutor;
import javax.sql.DataSource;

/** All Kubernetes Batch launches are synchronous while a PostgreSQL session lock is held. */
@Configuration(proxyBeanMethods = false)
@Profile("k8s")
@EnableAspectJAutoProxy
public class ClusterBatchConfiguration {
    @Bean
    ClusterJobLock clusterJobLock(DataSource dataSource, JobExplorer explorer, JobRepository repository) {
        return new ClusterJobLock(dataSource, explorer, repository);
    }

    @Bean
    static BeanPostProcessor synchronousClusterJobs() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String name) {
                if (bean instanceof TaskExecutorJobLauncher launcher) {
                    launcher.setTaskExecutor(new SyncTaskExecutor());
                }
                return bean;
            }
        };
    }
}
