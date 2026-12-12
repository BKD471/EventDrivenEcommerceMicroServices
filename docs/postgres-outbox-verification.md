# PostgreSQL outbox verification

The payment outbox publisher uses a pessimistic write lock with Hibernate's skip-locked hint. Unit tests can exercise send failures and state transitions, but cannot establish how PostgreSQL behaves with overlapping database transactions. This test suite exercises the actual Spring Data repository against a disposable PostgreSQL 16 container.

## Run locally

Prerequisites: Java 21, Docker with a working daemon, and access to Maven repositories and the PostgreSQL container image.

From the repository root:

```sh
./mvnw -B -ntp -pl payment -am -Dtest=PaymentOutboxPostgresTest -Dsurefire.failIfNoSpecifiedTests=false -Dspring.cloud.config.enabled=false -Deureka.client.enabled=false test
```

The existing pull-request validation workflow selects `*Test` classes, so it also selects this suite. Docker is required; the tests do not silently skip when Docker is unavailable.

## Evidence and limits

| Scenario | Expected invariant |
| --- | --- |
| Due, delayed, sent and quarantined records | Only due pending records are selected, in ascending ID order, including the exact retry boundary. |
| Two concurrent publisher transactions | The second transaction selects an unlocked row before the first releases its lock. |
| Rolled-back outbox insertion | No eligible record remains after rollback. |
| Duplicate order reference | PostgreSQL rejects the second insertion; the first row remains. |

The tests use synthetic data, Hibernate-created schema and explicit transaction boundaries. They do not verify Flyway migration parity, real Kafka delivery, atomic payment-state/outbox updates as a pair, crash-after-ack behavior, production capacity or exactly-once processing. An outbox remains at-least-once across the broker/database boundary.

## Interpreting results

Inspect Maven Surefire reports under `payment/target/surefire-reports/` and the pull-request Actions run. Report a result only after a completed execution. Record the tested commit, database version, environment and test outcomes before citing this experiment in a portfolio. No production metrics are implied.
