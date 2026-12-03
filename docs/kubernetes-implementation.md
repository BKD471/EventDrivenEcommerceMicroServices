# Historical validation of the initial Kubernetes implementation

This record describes commit `a9e3281`, before Helm replaced Kustomize. See the [current Helm validation record](helm-validation.md). Recorded on 2026-12-03. Use the [deployment guide](kubernetes.md) for configuration values, commands and operational procedures.

The repository now includes Kubernetes packaging, deployment manifests, environment configuration, explicit database migration Jobs and runtime changes needed for Pod restarts and multiple replicas. The existing local development workflow remains available. A production cluster and its external dependencies have not been provisioned or deployed by this work.

## Implementation status

The continuation reviewed the existing uncommitted implementation and retained working changes. It completed missing integration work, corrected issues found by rendering, builds and smoke tests, and added validation and documentation.

| Area | Completed work |
|---|---|
| Packaging | Executable Spring Boot archives for all eight applications, a reusable Java 21 multi-stage Dockerfile, a separate migration image, non-root runtime and build scripts. Eureka remains buildable for local use. |
| Kubernetes resources | Seven Deployments with private Services and ServiceAccounts; development and production Kustomize overlays; startup, readiness and liveness probes; resource bounds; graceful shutdown; read-only root filesystems and writable temporary storage. |
| Network and operations | Application ingress NetworkPolicy, restricted Pod security namespace labels, metrics endpoints and console logging. Ingress, HPA and PDB remain explicit optional examples. |
| Configuration | Dedicated `k8s` Config Server configuration, Kubernetes Service DNS, required Config Server import, per-service database Secrets, shared configuration and credential references, Redis TLS/authentication and Kafka/Schema Registry security property support. |
| AWS integration | Kubernetes uses the AWS SDK default credentials chain; legacy developer credential/Secrets Manager configuration is excluded from this profile. SDK STS support is included for IRSA. ServiceAccounts are ready for environment-specific workload identity associations. |
| Database lifecycle | Three explicit migration Jobs, clean application schema baselines and Spring Batch metadata SQL. Application startup validates schemas without changing them. Existing database adoption requires a reviewed baseline. |
| Gateway | Kubernetes JWT validation checks signature, issuer, expiry and audience. Health/metrics remain available internally; public API routes require authentication. Local behavior is preserved. |
| Notifications | Renewable Redis leases distinguish processing from completed delivery, compare ownership before completion/release, and retry conflicting claims. Email failures propagate, and failed DLQ publication is not treated as successful recovery. |
| Batch and catalog | Kubernetes job launches use PostgreSQL advisory locks and abandoned execution recovery. Calendar jobs use stable identifiers. Catalog export rebuilds its temporary file on retry instead of depending on a previous Pod's disk. |
| Automation and documentation | Scripts validate rendered manifests and executable archives. CI runs unit/slice tests, packaging checks, manifest validation and a migration image build. The deployment guide documents configuration, architecture decisions, migration/adoption steps and release gates. |

During final validation, fixes included correcting invalid ConfigMap metadata, avoiding a nested Kustomize migration-render directory, explicitly passing the in-cluster Config Server URL, and isolating payment security slice tests from infrastructure-dependent beans. The image-build script was corrected for macOS Bash 3.2's empty-array behavior with `set -u`. Final review also fixed a catalog import recovery bug: archive operations now use the returned execution's file key, so recovering file A cannot incorrectly archive newly requested file B. Two regression tests cover completion and retry exhaustion.

## Architecture decisions

Kubernetes Service DNS replaces Eureka only for the `k8s` profile. Config Server is retained to keep service configuration consistent with the existing application design; its configuration is packaged into its image, so changes require rebuilding/restarting the affected services. Eureka and the original profile configuration remain available outside Kubernetes.

PostgreSQL/Aurora, DynamoDB, S3, Kafka, Schema Registry, Redis, SMTP and OIDC are external dependencies. The manifests do not install replacement development databases or brokers inside a production cluster. Secret examples contain placeholders, and actual credentials belong in the environment's secret-management system.

Database changes are a separate release step. Startup-time schema generation and Flyway execution are disabled in Kubernetes, so multiple Pods cannot compete to mutate schemas. The migration image uses a distinct `ecommerce_k8s_schema_history` table and refuses automatic baseline/clean operations. Existing databases require schema comparison and a deliberate baseline before deployment.

One replica is the default until the target environment passes failure and scale testing. Advisory locks coordinate synchronous Batch launches, while existing saga, outbox and inventory coordination remain in place. PostgreSQL session loss can release a lock before an old JVM stops external work; this is not strict fencing. Notification delivery is at least once: SMTP acceptance cannot be committed atomically with Redis and DynamoDB, so a crash at that boundary can still produce duplicate mail.

## Preservation of local development

- The default `dev` profile, Docker Compose files and local Eureka workflow are retained.
- Local Config Server import still defaults to `http://localhost:8888`; the Kubernetes manifests explicitly supply their Service URL.
- Legacy AWS credential lookup and database configuration remain active outside `k8s`; Kubernetes selects workload identity and Boot-managed Hikari pools instead.
- Existing local product migrations and seed data are unchanged. The new migration image uses its own clean baselines.
- File logging remains available outside Kubernetes; Kubernetes uses stdout logging with its read-only container filesystem.
- Redis properties were corrected to Spring Boot 3's `spring.data.redis` namespace across existing environments. This is a configuration compatibility correction, not removal of local Redis support.
- Notification failure handling and restart-safe catalog export improve application behavior across environments. Gateway authentication and cluster Batch coordination are profile-specific.

## Validation performed

Checks used disposable local PostgreSQL/Redis containers and an isolated kind cluster. No AWS account, production database or production Kubernetes context was used.

| Check | Result and scope |
|---|---|
| Clean Java 21 Maven reactor | Successful `clean verify` across all 11 reactor entries: **416 tests in 77 reports, zero failures, errors or skips**, including the two final catalog recovery regressions. |
| Test selection | `-Dtest='*Test'` runs unit and slice tests. Existing `*ApplicationTests` require external infrastructure and were intentionally excluded; this is not a full external-system integration result. |
| Executable packaging | Passed: eight Boot archives with Prometheus dependencies, gateway Actuator and an ordinary shared-library archive. |
| Container builds | The common Dockerfile built Config Server, gateway and product validation images. The separate Flyway migration image also built successfully. These exercise representative applications; they are not evidence that all seven application images were pushed or deployed. |
| Offline manifest validation | Development and production each rendered and validated 24 resources, including seven private application Deployments. Three migration Jobs rendered separately. |
| Kubernetes API validation | Server-side dry runs accepted both overlays and the three migration Jobs against the temporary kind Kubernetes v1.37.0 API server. |
| PostgreSQL migrations | V1 application schema and V2 Batch metadata migrations succeeded for separate order, payment and product databases on PostgreSQL 16.16. |
| Hibernate mappings | Actual application entity mappings passed Hibernate schema validation against all three migrated databases. |
| Redis lease behavior | Real Redis checks verified competing claims, completed delivery, owner-checked mutations and recovery after lease expiration. |
| PostgreSQL job coordination | A real PostgreSQL check through a proxied launcher refused a concurrent launch and permitted a later launch after ownership was released. |
| In-cluster startup | The final rebuilt Config Server, gateway and product images rolled out successfully and reached readiness in the temporary cluster. Product used the migrated database and local Redis; the gateway was configured with a local discovery endpoint for this smoke test. Catalog/reservation scheduled work and AWS metadata lookup were disabled for this limited startup test. |
| In-cluster HTTP | Gateway readiness returned 200/UP; Prometheus returned 200 with metrics; `/api/v1/products` returned 401 for both missing and invalid tokens. Product readiness returned 200/UP and its direct product endpoint returned 200 with an empty catalog. |
| JWT tests | Unit tests exercised authenticated/unauthenticated route behavior and a real signed token against a local discovery/JWKS endpoint, including audience rejection. This does not validate the deployment's eventual identity provider. |
| Repository checks | `git diff --check` passed during final review. |

The migration image currently uses Flyway 9.22.3, consistent with the application's existing Flyway generation. Although migrations succeeded on PostgreSQL 16.16, Flyway emitted a warning that its latest tested PostgreSQL major is 15. Select and validate the Flyway/PostgreSQL version combination for the target environment before production. The read-only migration container also warned that it could not write default report files; SQL migrations completed successfully and logs retained their results.

Validation evidence was recorded locally in `tests-final.log`, `images-final.log`, `migration-{order,payment,product}.log`, `hibernate-{order,payment,product}.log`, `redis-lease.log`, `cluster-lock.log`, `server-validation.log`, `server-production.log`, `server-migrations.log` and `cluster-http-final.log`. These are execution artifacts, not application source files or required deployment inputs. Server-side dry runs validate API admission; they do not prove NetworkPolicy enforcement by the eventual cluster CNI.

The final clean build used an isolated copy outside the Desktop/Documents folders because stale duplicate generated `target` artifacts reappeared in the original validation directory. The isolated build and archive checks passed without changing application source to accommodate those artifacts. The final test log supersedes the earlier 414-test run.

The temporary `codex-ecommerce-validation` kind cluster and the dedicated PostgreSQL/Redis validation containers were removed after the final smoke test. The validation used an isolated kubeconfig. Existing local development containers and Compose configuration were left in place; local validation images remain available in Docker's cache.

## Remaining environment and production gates

The following require the target environment and were not completed by local validation:

1. Provision or select a cluster, registry, external databases, Redis, Kafka/Schema Registry, DynamoDB tables, S3 buckets, SMTP and OIDC provider. Replace every placeholder and create the required Secrets. No images have been published by the supplied scripts.
2. Associate workload identity roles with the three AWS-using ServiceAccounts, verify exact IAM resource permissions, and validate TLS trust, routing, security groups and secret rotation. Kafka MSK IAM needs an additional authentication library if that mechanism is selected.
3. Review existing database schemas and backups before adopting the new migration history. Validate a supported Flyway/database version combination and use separate migration/application database roles where required.
4. Run a complete order/payment/inventory/notification flow against real AWS resources, authenticated Kafka and Schema Registry, SMTP and the actual OIDC provider. Existing infrastructure-dependent application tests remain a separate gate.
5. Exercise Pod interruption during publication, mail delivery, catalog import/export and Batch processing; validate recovery and duplicates with two replicas before enabling autoscaling. Measure memory, temporary disk, connection pools, Kafka lag and large catalog processing.
6. Review resource-specific authorization before public exposure. Gateway authentication alone does not prove that one customer cannot access another customer's resources. Configure HTTPS ingress and its NetworkPolicy allowance only after this review.
7. Install and verify monitoring, alerting, log collection, backup/restore and rollback procedures. A Kubernetes application rollback does not undo database migrations.

These are deployment inputs and production acceptance checks, rather than evidence of a completed production rollout.

## Known pre-existing issue found during review

`NotificationConsumerImpl.consumePaymentDlqMessages` and `consumeOrderDlqMessages` catch `IOException` from S3 archival and return without propagating failure. A later acknowledgment on the same Kafka partition can advance beyond that unarchived record. This predates the Kubernetes implementation and remains unresolved. Before production, make archive failure trigger retry, define an explicit DLQ-consumer recovery policy, and test an S3 outage followed by later records. The new failure check on publication **to** a DLQ does not fix this separate archival path.
