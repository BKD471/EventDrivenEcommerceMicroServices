package com.forsaken.ecommerce.payment.repository;

import com.forsaken.ecommerce.avro.PaymentMethod;
import com.forsaken.ecommerce.payment.model.Payment;
import com.forsaken.ecommerce.payment.model.PaymentOutboxEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = {
        "spring.cloud.config.enabled=false",
        "eureka.client.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false"
})
@ContextConfiguration(classes = PaymentOutboxPostgresTest.JpaConfiguration.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PaymentOutboxPostgresTest {

    @Configuration(proxyBeanMethods = false)
    @EntityScan(basePackageClasses = PaymentOutboxEvent.class)
    @EnableJpaRepositories(basePackageClasses = IPaymentOutboxRepository.class)
    static class JpaConfiguration {
    }

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", POSTGRES::getDriverClassName);
    }

    @Autowired
    private IPaymentOutboxRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactions;

    @BeforeEach
    void cleanDatabase() {
        transactions = new TransactionTemplate(transactionManager);
        transactions.executeWithoutResult(status -> repository.deleteAllInBatch());
    }

    @Test
    void selectsOnlyDuePendingRecordsInIdOrder() {
        PaymentOutboxEvent due = event("due");
        PaymentOutboxEvent atBoundary = event("boundary");
        atBoundary.recordFailure(NOW.minusSeconds(1));
        PaymentOutboxEvent delayed = event("delayed");
        delayed.recordFailure(NOW);
        PaymentOutboxEvent sent = event("sent");
        sent.markSent();
        PaymentOutboxEvent quarantined = event("quarantined");
        quarantined.quarantine();

        transactions.executeWithoutResult(status -> {
            for (PaymentOutboxEvent candidate : List.of(due, atBoundary, delayed, sent, quarantined)) {
                repository.saveAndFlush(candidate);
            }
        });

        List<String> selected = transactions.execute(status -> ready(10));
        assertThat(selected).containsExactly("due", "boundary");
    }

    @Test
    void secondPublisherSkipsRowLockedByFirstPublisher() throws Exception {
        insert("first");
        insert("second");
        CountDownLatch firstHasLock = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<List<String>> first = executor.submit(() -> transactions.execute(status -> {
                List<String> selected = ready(1);
                firstHasLock.countDown();
                await(releaseFirst);
                return selected;
            }));

            assertThat(firstHasLock.await(10, TimeUnit.SECONDS)).isTrue();

            Future<List<String>> second = executor.submit(() ->
                    transactions.execute(status -> ready(1)));

            // The second transaction must complete while the first still holds its row lock.
            assertThat(second.get(10, TimeUnit.SECONDS)).containsExactly("second");
            releaseFirst.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).containsExactly("first");
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
            executor.awaitTermination(10, TimeUnit.SECONDS);
        }

        // Neither publisher changed the status; both rows become eligible again after commit.
        List<String> afterRelease = transactions.execute(status -> ready(10));
        assertThat(afterRelease).containsExactly("first", "second");
    }

    @Test
    void rolledBackInsertIsNotVisibleToPublisher() {
        transactions.executeWithoutResult(status -> {
            repository.saveAndFlush(event("rolled-back"));
            status.setRollbackOnly();
        });

        List<String> selected = transactions.execute(status -> ready(10));
        assertThat(selected).isEmpty();
    }

    @Test
    void uniqueOrderReferenceRejectsDuplicateOutboxRecords() {
        insert("same-order");

        assertThatThrownBy(() -> insert("same-order"))
                .isInstanceOf(DataIntegrityViolationException.class);

        List<String> selected = transactions.execute(status -> ready(10));
        assertThat(selected).containsExactly("same-order");
    }

    private void insert(String reference) {
        transactions.executeWithoutResult(status -> repository.saveAndFlush(event(reference)));
    }

    private List<String> ready(int pageSize) {
        return repository.findReadyToPublish(
                        PaymentOutboxEvent.OutboxStatus.PENDING, NOW, PageRequest.of(0, pageSize))
                .stream().map(PaymentOutboxEvent::getOrderReference).toList();
    }

    private static PaymentOutboxEvent event(String reference) {
        Payment payment = Payment.builder()
                .orderReference(reference)
                .amount(new BigDecimal("10.00"))
                .paymentMethod(PaymentMethod.PAYPAL)
                .customerFirstname("Test")
                .customerLastname("Customer")
                .customerEmail("customer@example.test")
                .build();
        return new PaymentOutboxEvent(payment, NOW, "integration-test");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to release test transaction");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test transaction interrupted", ex);
        }
    }
}
