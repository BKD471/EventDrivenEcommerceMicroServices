# Event-Driven E-Commerce Microservices

## Kubernetes support

A separate `k8s` profile, executable container images, seven service-owned Helm charts with independent upgrades/rollbacks, service-scoped migration hooks and daily report CronJobs, and runtime recovery improvements are available. See [deployment and configuration guide](docs/kubernetes.md) and [Helm validation record](docs/helm-validation.md), and [GitOps deployment](docs/helm-gitops.md). The default local `dev` profile and Compose infrastructure remain available.


## API access controls and optional Apigee demonstration

The Kubernetes API uses a method/path allowlist, JWT scopes and backend customer/order ownership checks. Internal Saga commands and administrative/report APIs stay outside the public gateway. Tokens need the documented issuer/audience and scopes; customer operations also need a trusted `customer_id` claim. See the [access-control contract and upgrade notes](docs/api-security.md).

The optional [Apigee partner catalog example](docs/apigee.md) adds reviewable proxy policies, application/product quotas and separate proxy packaging for enterprise API-management practice. It does not require Apigee for local application development or provision a paid organization. Local source checks and managed-platform verification are reported separately in that guide.


🚧 **Status: Under Active Development** 🚧

This repository contains a **Java and Spring Boot e-commerce backend** with customer, product, order, payment and
notification services. It combines **synchronous HTTP Saga orchestration** with **asynchronous Kafka notifications**,
payment outbox publication and scheduled recovery/reconciliation.

The project is currently **under development**, and features, APIs, and configurations may change. Cloud deployment
is planned. GitHub Actions builds/tests the services and validates the Helm charts; automated cloud deployment remains planned.

**Start here:** [Engineering case study](docs/engineering-case-study.md) — architecture, three implementation choices,
their trade-offs and links to existing failure-scenario tests.

---

## 📌 Overview

The architecture is **hybrid**: the order service coordinates inventory and payment operations through synchronous
HTTP calls, while Kafka decouples order/payment notification delivery. Local database transactions, idempotent
operations, compensating actions and recovery jobs manage failures across those boundaries.

Key goals:

- Loose coupling, scalability and fault tolerance between services
- Asynchronous processing
- Clear separation of responsibilities
- Cloud-native design
- Support for multiple environments (dev, staging, prod)
- Integration with third-party services
- Support for multiple data formats (JSON, Avro, etc.)
- Avro Schema Evolution Support
- Consumer quotas in the optional Apigee catalog demonstration; default gateway throttling remains planned
- GitHub Actions for automated tests and Helm validation; cloud deployment automation remains planned
- Cloud deployment (Planned for AWS)
- Security best practices (OAuth2, JWT, encryption)
- Error handling and retries
- Database per service & Circuit breaker pattern
- Saga orchestration and compensating actions for order transactions
- Event sourcing and CQRS exploration (planned; not part of the current checkout implementation)
- API versioning & documentation with Swagger/OpenAPI
- Unit and integration testing
- Centralized configuration management
- Service discovery and load balancing
- API gateway for routing and security
- Monitoring and logging (Prometheus, Grafana, Zipkin)

---

## 🧱 Architecture

- **Microservices** built with Spring Boot
- **Apache Kafka** used as the event broker
- **Avro** for schema evolution support
- **Spring Data JPA** for persistence
- **REST APIs** for external communication
- **Async event consumers & producers**
- **Centralized configuration** with Spring Cloud Config
- **Service discovery** with Spring Cloud Netflix Eureka
- **API Gateway** for routing requests
- **Monitoring & Logging** with Prometheus, Grafana, and Zipkin
- **Containerization** with Docker
- **CI** with GitHub Actions; automated cloud deployment remains planned
- **Unit & Integration Testing** with JUnit 5 and Mockito
- **Documentation** with Swagger/OpenAPI
- **Cloud Deployment** (AWS planned)
- **Security** with OAuth2/JWT
- **Error Handling & Retries** for robust event processing
- **Circuit Breaker Patterns** for resilience
- **Database per Service** pattern for data isolation
- **Saga Pattern** for managing distributed order transactions
- **Spring Batch** jobs for chunked, restartable saga recovery, compensation retries, payment outbox maintenance, product reservation cleanup nightly cross-service reconciliation, daily payment/sales reports and product catalog import/export with low-stock alerts, invoice backfill and data-retention purges
- **API Versioning** for backward compatibility
- **Consumer quotas** in the optional Apigee catalog proxy; no default Spring gateway rate limiter
- **Health Checks & Alerts** for proactive monitoring

### High-Level Flow

1. The order service validates the customer and persists an order in `PENDING`.
2. It reserves inventory and authorizes payment through synchronous HTTP calls.
3. It persists `CONFIRMING` before requesting payment confirmation; payment confirmation writes a payment outbox event in the same local transaction as the payment state.
4. The payment outbox publisher sends committed payment events to Kafka. The order service separately publishes its confirmation and then marks the order `COMPLETED`.
5. The notification service consumes Kafka events asynchronously; scheduled recovery resumes unfinished Sagas, while read-only reconciliation reports inconsistencies.

See the [checkout interaction diagram and trade-offs](docs/engineering-case-study.md#architecture-http-for-coordination-kafka-for-notifications).

### Order Saga

Order creation is orchestrated by the **order service** across the product and payment services. It is a sequence of
local service transactions rather than a distributed database transaction:

1. Validate the customer and persist the order with saga status `PENDING`.
2. Reserve inventory in the product service. Reservations are keyed by order reference and lock product rows during
   the stock check/decrement.
3. Create an idempotent payment authorization keyed by order ID, then persist the order as `CONFIRMING` to record durable confirmation intent.
4. Confirm payment idempotently. The payment state and a `payment_outbox_event` record commit in one local transaction; a scheduled publisher sends committed payment events to Kafka. Separately publish the order confirmation and mark the order `COMPLETED`. `CONFIRMING` is forward-only: uncertain confirmation outcomes and publication failures are retried rather than compensated. Outbox maintenance purges sent records and re-queues quarantined records when they become encodable (see below).
5. On a failure before `CONFIRMING`, cancel the payment and release the inventory reservation. Successful compensation
   marks the order `FAILED`; a failed compensation leaves it `COMPENSATION_REQUIRED` and the order service retries it.

Concurrency guarantees:

- Each saga run (creation, recovery, compensation retry) holds a persisted, expiring claim on the order
  (`claim_owner`, `claim_expires_at`); every state change is a conditional update that fails if the claim was lost or
  the order is no longer in the expected state, so replicas and slow requests cannot overwrite each other.
- Payment transitions lock the payment row. Cancelling an order with no payment yet stores a `CANCELLED` record that
  rejects a late authorization.
- Product reservations are serialized per order reference through `product_reservation_order` (migration
  `V5__create_product_reservation_orders.sql`). Releasing first leaves a `RELEASED` tombstone that rejects a late
  reservation, and reservation rows are locked before their status is checked.
- Payment confirmation is retried (idempotently) from the `CONFIRMING` status, so an uncertain confirmation outcome is
  reconciled instead of compensated. The order stores a customer snapshot for recovery, completed payments cannot be
  cancelled, and unencodable amounts are rejected up front. Outbox payload-mapping failures are quarantined; Kafka send
  failures remain pending with exponential backoff capped at 60 seconds, without a fixed attempt-count quarantine threshold.
- Order caches are evicted after every committed saga change, including failed creations and scheduled recovery.

Saga recovery runs as two Spring Batch jobs in the order service (`compensationRetryJob` for `COMPENSATION_REQUIRED`
and `staleOrderRecoveryJob` for `PENDING`/`CONFIRMING`), launched by `SagaRecoveryScheduler` on the existing
`order.saga.compensation-retry-delay` / `order.saga.recovery-delay` intervals. Each job reads claimable order ids in
keyset-paged chunks (`order.saga.batch.chunk-size`, default 50), retries transient database errors
(`retry-limit`, default 3), skips orders whose recovery fails (`skip-limit`, default 100) and is restarted from its last
processed id when a run fails. Per-run counts and duration are logged and exposed as the Micrometer counter
`order.saga.batch.items` (tags `job`, `outcome`). Batch metadata tables are created automatically
(`spring.batch.jdbc.initialize-schema: always`); set `order.saga.batch.enabled=false` to disable the schedulers.

The order API includes the saga status in `OrderResponse`. Stale `PENDING`/`CONFIRMING` orders are resumed from their
saved order lines by the batch jobs above; inventory and payment operations use order reference/order ID idempotency keys, and notification
consumers deduplicate events by order reference. Product reservation history is stored in the product database and
introduced with Flyway migration `V4__create_product_reservations.sql`.

Payment outbox maintenance runs as two Spring Batch jobs in the payment service, launched by
`OutboxMaintenanceScheduler`: `outboxPurgeJob` deletes `SENT` events older than `payment.outbox.batch.retention`
(default `7d`) in chunks, and `outboxReprocessQuarantinedJob` returns `QUARANTINED` events to `PENDING` (with a fresh
retry budget) once their payload can be encoded again; events that are still unpublishable stay quarantined. Both are
keyset-paged and restartable, and share `payment.outbox.batch.chunk-size` (default 500), `retry-limit` (3) and
`skip-limit` (100). They run on `payment.outbox.purge-delay` / `payment.outbox.reprocess-delay` (default 1 hour), emit
the Micrometer counter `payment.outbox.batch.items` (tags `job`, `outcome`), and can be disabled with
`payment.outbox.batch.enabled=false`. Batch metadata tables are created automatically.

Cross-service reconciliation runs nightly (`order.reconciliation.cron`, default `0 0 2 * * *`) as five read-only Spring Batch
jobs in the order service, launched by `ReconciliationScheduler`. `orderPaymentReconciliationJob` flags `COMPLETED` orders
that have no payment or no `COMPLETED` payment. `paymentOrderReconciliationJob` pages the payment service's
`GET /api/v1/payments/reconciliation` endpoint and flags `AUTHORIZED` payments whose order is missing or `FAILED` (a leaked
authorization hold). Orders and payments younger than `order.reconciliation.batch.min-age` (default `1h`) are ignored so
in-flight sagas are not reported. Findings are never auto-repaired: each is logged at WARN and counted in
`order.reconciliation.findings{type}`, alongside per-run `order.reconciliation.batch.items` counters. A failed payment lookup
is retried and then skipped, never reported as a finding. Three additional read-only jobs use the same schedule to compare
completed orders with confirmed product reservations, failed orders with unreleased reservations, and old active product
reservations with existing orders. The product service exposes these reservation views only to the authenticated
`ORDER_SERVICE`; the order service reports findings through the same `order.reconciliation.findings{type}` counter and
WARN logs. Product lookup failures are retried and then skipped, never reported as findings. All five jobs are
keyset-paged and restartable (`chunk-size` 100, `retry-limit` 3, `skip-limit` 100), and an interrupted run is resumed by
an hourly check (`order.reconciliation.restart-delay`). Reconciliation is read-only and never changes orders,
reservations, or stock. Disable with `order.reconciliation.batch.enabled=false`.

Daily reporting runs as two Spring Batch jobs that pre-aggregate `COMPLETED` records per day and payment method:
`dailyPaymentSummaryJob` (payment service, table `payment_daily_summary`) and `dailyOrderSalesJob` (order service, table
`order_daily_sales`). They run after midnight (`payment.report.cron` / `order.report.cron`, default `0 30 0 * * *`) and
regenerate the last `*.report.batch.lookback-days` complete days (default 3), so late confirmations are picked up; each day
is replaced in its own transaction, which makes reruns idempotent. A day is read from its `createdDate`. Jobs are
restartable (an interrupted run resumes via an hourly check, `*.report.restart-delay`), emit `*.report.batch.items`
counters and can be disabled with `*.report.batch.enabled=false`. Read the results with
`GET /api/v1/payments/reports/daily?from=&to=` and `GET /api/v1/orders/reports/daily?from=&to=` (ISO dates, inclusive).
The tables are created by Hibernate `ddl-auto: update`.

Product reservation cleanup runs as two Spring Batch jobs in the product service, launched by
`ReservationCleanupScheduler`. `reservationExpiryJob` examines `RESERVED` reservations older than
`product.reservation.batch.expiry-age` (default `1h`) and asks the order service (`GET
/api/v1/orders/reference/{reference}/saga-status`) for the order state. Because `RESERVED` is also the permanent state of
a completed order, stock is released only when the order is `FAILED` or unknown; in-flight and compensating orders are
left alone, `COMPLETED` orders are marked confirmed (`confirmed_at`) and never examined again, and a failed lookup never
releases anything. `reservationTombstonePurgeJob` deletes `RELEASED` tombstones (and their reservation rows) older than
`product.reservation.batch.tombstone-retention` (default `30d`); since a tombstone blocks late reservations for its order
reference, keep this longer than the longest time a saga can still be retried. Both jobs are keyset-paged and
restartable (`chunk-size` 100, `retry-limit` 3, `skip-limit` 100), run on `product.reservation.expiry-delay` (default
10 minutes) / `product.reservation.purge-delay` (default 1 day), emit the Micrometer counter
`product.reservation.batch.items` (tags `job`, `outcome`) and can be disabled with `product.reservation.batch.enabled=false`.
The order service URL comes from `application.config.order.url` (default `http://localhost:8222/api/v1/orders`). Migration
`V6__add_reservation_order_timestamps.sql` adds the `created_at`, `released_at` and `confirmed_at` columns.

Product catalog jobs run in the product service, launched by `CatalogScheduler`. `productExportJob` (cron
`product.catalog.export-cron`, default `0 0 3 * * *`) writes every product to a CSV (columns
`id,name,description,availableQuantity,price,categoryId,imageUrl`) and uploads it to S3 under `exports/`.
`productImportJob` is driven by polling the S3 prefix `imports/incoming/` (`product.catalog.import-delay`, default 15
minutes) rather than an HTTP endpoint: a blank `id` creates a product, an existing `id` updates name, description, price,
category and image, and invalid rows (unknown id or category, bad numbers) are skipped and logged. Stock of existing
products is never overwritten, because it is owned by purchases and reservations. Completed files move to
`imports/processed/`; files that still fail after `product.catalog.batch.max-import-attempts` (default 3) move to
`imports/failed/`, and interrupted runs resume where they stopped. `lowStockAlertJob` (cron
`product.catalog.low-stock-cron`, default `0 0 8 * * *`) logs a warning and increments `product.low_stock.alerts` for
products below `product.catalog.batch.low-stock-threshold` (default 10); there is no notification channel yet. All jobs
are keyset-paged and restartable (`chunk-size` 100, `retry-limit` 3, `skip-limit` 100), emit
`product.catalog.batch.items` (tags `job`, `outcome`) and can be disabled with `product.catalog.batch.enabled=false`.

Invoice backfill runs hourly (`payment.invoice.cron`) as `invoiceBackfillJob` in the payment service. Invoices are
generated by the notification service during acknowledged Kafka processing; delivery failures now propagate for retry.
Backfill also covers historical payments with missing invoices. The job checks `COMPLETED` payments created between `payment.invoice.batch.lookback`
(default `7d`) and `min-age` (default `15m`) ago, asks the notification service (`GET /api/v1/invoices/{orderReference}`)
whether the S3 object exists, and for missing ones calls `POST /api/v1/invoices/{orderReference}/regenerate`, which
rebuilds the PDF, uploads it and emails the customer. Invoices are now stored under the deterministic key
`invoices/{orderReference}.pdf` (previously a random UUID), so retries overwrite instead of duplicating. The notification
endpoints are internal (not routed by the gateway) and are disabled until the same secret is set in
`invoice.backfill.token` (notification) and `payment.invoice.batch.token` (payment), sent as `X-Internal-Token`; the
job does not run without it. The notification URL is `payment.invoice.batch.notification-url` (default
`http://localhost:8040/api/v1/invoices`). The job is chunked and restartable (`chunk-size` 50, `retry-limit` 3,
`skip-limit` 100) and emits `payment.invoice.batch.items` (tags `job`, `outcome`). The notification service's IAM role
needs `s3:GetObject` on the invoice bucket for the existence check.

Data retention. Every scheduled job run adds rows to the Spring Batch metadata tables, so the order, payment and
product services each purge them daily (`batch.metadata.purge.cron`, default `0 30 4 * * *`; `retention`, default
`30d`; `enabled`, default `true`). The shared `BatchMetadataPurger` in `common` deletes only `COMPLETED` and `ABANDONED`
executions that ended before the cutoff, with their steps, contexts, parameters and orphaned job instances; `FAILED`,
`STOPPED` and running executions are kept because the schedulers restart them. The product service also deletes old
catalog files from S3 (`CatalogFilePurgeScheduler`, `product.catalog.purge-cron`, default `0 0 5 * * *`): exports after
`product.catalog.purge.export-retention` (`14d`), processed imports after `processed-retention` (`30d`) and failed
imports after `failed-retention` (`90d`), counted in `product.catalog.files.purged`. Not covered: notification records
in DynamoDB (use a DynamoDB TTL attribute) and the DLQ bucket (use an S3 lifecycle rule), since neither has a batch
runtime; the daily summary tables only gain one row per day and payment method.

The orchestration uses synchronous HTTP calls between services, while order/payment notifications remain Kafka events.
This provides compensating consistency, not atomic cross-service commits; downstream payment gateways and future
side effects must support equivalent idempotent authorization/cancellation semantics.

---

## 🧩 Modules (Planned / In Progress)

| Module          | Description                                                                   | Status         |
|-----------------|-------------------------------------------------------------------------------|----------------|
| `ecommerce-bom` | Dependency & version management                                               | ✅ Done         |
| `common`        | Shared DTOs, utilities, base classes                                          | ✅ Done         |
| `config-server` | Centralized configuration for services                    | 🚧 In Progress |
| `discovery`     | Service registration and discovery                                              | ✅ Done         |
| `api-gateway`   | Request routing and service load balancing | 🚧 In Progress |
| `order`         | Order creation & management                                                   | 🚧 In Progress |
| `customer`      | Customer creation & management                                                | 🚧 In Progress |
| `product`       | Product catalog and inventory reservations                                                      | 🚧 In Progress |
| `payment`       | Payment processing                                                            | 🚧 In Progress |
| `notification`  | Email / notification handling                                                 | 🚧 In Progress |

---

## 🛠️ Tech Stack

- **Java 21**
- **Spring Boot 3.x**
- **Apache Kafka**
- **Avro Schema Registry**
- **Spring Data JPA**
- **Spring Batch**
- **Aurora PostgreSQL**
- **AWS DynamoDB**
- **AWS Secrets Manager**
- **AWS S3**
- **Jasper PDF**
- **Grafana**
- **Prometheus**
- **ZipKin**
- **Promtail**
- **Loki**
- **JUnit 5 & Mockito**
- **REST APIs with Spring Web MVC; Spring WebFlux at the gateway**
- **Build Tool: Maven**
- **Maven (Multi-module project)**
- **Swagger**
- **Docker**
- **Saga Pattern**
- **OAuth2 / JWT**
- **Circuit Breaker Patterns**
- **Optional Apigee quota policy example** (managed-platform validation pending)
- **Error Handling & Retries**
- **Database per Service**

---

## 📂 Project Structure

| Path | Purpose |
| --- | --- |
| `pom.xml`, `ecommerce-bom/` | Maven reactor and dependency/version management |
| `common/` | Shared schemas, DTOs and utilities |
| `customer/`, `product/`, `order/`, `payment/`, `notification/` | Business services |
| `config-server/`, `discovery/`, `api-gateway/` | Configuration, discovery and routing |
| `docker-compose.yml` | Local infrastructure configuration |
| `prometheus/`, `loki/`, `promtail/` | Observability configuration |
| `docs/engineering-case-study.md` | Architecture, implementation trade-offs and test evidence |
