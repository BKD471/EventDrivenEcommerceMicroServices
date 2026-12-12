# Deploy services independently with Helm

This migration runs the existing Java 21 / Spring Boot services on Kubernetes while preserving the default local `dev` profile and Docker Compose workflow. It does not provision an AWS account, an EKS cluster, databases, Kafka, identity provider, or production secrets.

Each of the seven services owns an application chart inside its module and is installed as a separate Helm release. Order and Payment own their daily report CronJobs; Product, Order and Payment each own their database migration hook. A shared library supplies reusable templates without creating a shared release. The optional [Argo CD configuration](helm-gitops.md) uses one Application per service. The [Helm validation record](helm-validation.md) distinguishes current checks from earlier validation.

## Chart ownership and release boundaries

Keeping a chart beside its service code makes configuration and deployment ownership explicit. The release boundary is what provides independent upgrades: Helm upgrades and rolls back a named release, so separate directories inside one umbrella release would still couple the services. Each service here is installed as its own release. [Helm rollback](https://helm.sh/docs/helm/helm_rollback/)

| Helm release | Chart directory | Additional owned workload |
|---|---|---|
| `config-server` | `config-server/helm/config-server` | — |
| `api-gateway` | `api-gateway/helm/api-gateway` | Optional Ingress |
| `customer-service` | `customer/helm/customer-service` | — |
| `product-service` | `product/helm/product-service` | `migrate-product` hook |
| `order-service` | `order/helm/order-service` | `migrate-order` hook, `order-daily-report` CronJob |
| `payment-service` | `payment/helm/payment-service` | `migrate-payment` hook, `payment-daily-report` CronJob |
| `notification-service` | `notification/helm/notification-service` | — |

Each chart has `Chart.yaml`, `Chart.lock`, `values.yaml`, `values.schema.json`, `templates/`, and `environments/{dev,test,production}/values.yaml`. Its Deployment, Service, ServiceAccount, ConfigMap and ingress NetworkPolicy belong only to that release. Namespace creation, external Secrets, databases, Kafka and cloud resources remain platform prerequisites.

`deploy/helm/ecommerce-library` contains the common workload templates. Helm library charts share definitions and are not installable applications. Each application chart carries a pinned library archive in `charts/`, allowing the same deployment standards without one umbrella release. [Helm library charts](https://helm.sh/docs/topics/library_charts/)

Upgrade the library intentionally: bump its version, update the dependency in the selected service's `Chart.yaml`, run `helm dependency update PATH_TO_THAT_CHART`, and review/commit its new lock and archive with the service chart version bump. Remove superseded archives from that chart. Revalidate it before release. Other charts retain their existing archives. Do not automatically rebuild every dependency during a service deployment; a lock records dependency versions, while the committed archive preserves the actual template content.

Independent releases isolate Kubernetes changes. They do not remove runtime dependencies: consumers still use Config Server, fixed Service DNS, APIs and Kafka events. Maintain compatible API/event contracts and use expand/contract database changes when services run different versions. An Order rollback restores Order resources, not another service, database schema, Kafka messages or other external side effects.

## Architecture and decisions

```mermaid
flowchart LR
    Client --> HTTPS[HTTPS ingress]
    subgraph Kubernetes
      HTTPS --> Gateway[API gateway: scopes and route allowlist]
      Gateway --> Customer
      Gateway --> Product
      Gateway --> Order
      Order --> Customer
      Order --> Product
      Order --> Payment
      Config[Config Server: native configuration]
      Notification
      OrderSchedule[Order report CronJob] --> OrderReport[One-shot order Pod]
      PaymentSchedule[Payment report CronJob] --> PaymentReport[One-shot payment Pod]
    end
    Order --> Kafka
    Payment --> Kafka
    Kafka --> Notification
    Customer --> DynamoDB
    Notification --> DynamoDB
    OrderReport --> Aurora
    PaymentReport --> Aurora
    Flyway[Migration hooks] --> Aurora
    Product --> Aurora
    Order --> Aurora
    Payment --> Aurora
    Product --> S3
    Notification --> S3
    Notification --> SMTP
```

- Seven Deployments: gateway, customer, product, order, payment, notification, Config Server. Each has a ClusterIP Service, ServiceAccount, resources, three health probes, read-only root filesystem, non-root UID 10001, writable `/tmp`, and 90-second termination grace.
- Eureka is retained for local development and remains buildable. Kubernetes uses Service DNS directly, so no Eureka deployment is required. Internal REST requests go directly to the target service.
- Config Server remains to minimize changes. Its native `k8s` configuration is baked into the image. Config changes require a new image/restart; Kubernetes does not automatically refresh running Spring environments.
- Aurora/PostgreSQL, DynamoDB, S3, Kafka, Schema Registry, Redis, SMTP and OIDC identity remain external dependencies. No Kafka/Redis/database StatefulSets or Axon cluster are included. Retain a Confluent-compatible Schema Registry for the existing Avro serializers.
- One application replica is the default. HPA, PDB and Ingress resources are enabled through chart values after environment and failure validation. A one-replica PDB with `minAvailable: 1` would block voluntary maintenance, so size replica counts and disruption budgets together.
- The Kubernetes gateway and Customer/Order/Product/Payment services validate JWTs. The gateway permits only explicit public method/path combinations and scopes; Customer/Order enforce resource ownership before cached reads. Internal and administrative operations use private backend access. See the [identity contract, endpoint matrix and upgrade notes](api-security.md). OIDC discovery/JWKS connectivity is required; local development behavior is unchanged.

## Prerequisites

Java 21, Maven wrapper, Docker/BuildKit, Helm 3.19.4 (the tested CLI), kubectl, Kubernetes 1.27+ for CronJob time zones, and Python with `scripts/requirements-k8s.txt` for offline checks. A cluster must have sufficient CPU/memory, a NetworkPolicy-capable CNI, registry access, and network access to all external dependencies. Install an ingress controller only if using the optional Ingress.

Use separate databases and AWS resources for development and production. Each service NetworkPolicy restricts ingress to application Pods in the same namespace and the `monitoring` namespace; it does not implement an egress allowlist. Review AWS security groups, routes, DNS and VPC endpoints for actual network placement. Do not assume a namespace is network isolation.

## Build and validate locally

Run from the repository root:

```bash
./mvnw -B -ntp -Dtest='*Test' -Dsurefire.failIfNoSpecifiedTests=false   -Dspring.cloud.config.enabled=false -Deureka.client.enabled=false clean verify
python3 scripts/verify-packaging.py
python3 -m venv .venv
.venv/bin/pip install -r scripts/requirements-k8s.txt
PYTHON=.venv/bin/python scripts/validate-k8s.sh
scripts/build-images.sh REGISTRY/ecommerce RELEASE_TAG
```

`*Test` selects unit and slice tests; the existing `*ApplicationTests` need external infrastructure and are intentionally a separate gate. `clean` removes stale compiled artifacts that could otherwise create ambiguous executable entrypoints. Images are built locally; the scripts do not push or deploy. Use a unique release tag and preferably immutable registry tags/digests. Supply reviewed digest-pinned `BASE_BUILD_IMAGE` / `BASE_RUNTIME_IMAGE` for release builds. `DOCKER_PLATFORM=linux/amd64` or `linux/arm64` can target the cluster architecture.

Push the application images and `migrations` to the registry using your registry's authentication workflow. Each service selects its own image tag; publishing Order does not require retagging or deploying the other six services. The CI workflow builds/tests/renders and builds the migration image, but has no deployment credentials and does not publish.

## Configuration

Set non-secret endpoints under `config` in the owning service's site values. Helm merges chart defaults, the chosen environment preset and your site values in that order. Install one instance of each service in a shared environment namespace; a second environment needs another namespace because Spring uses fixed Service DNS names. Each service has its own ConfigMap and checksum, so changing Order configuration rolls Order only. Restart affected services after rotating externally managed Secrets. Config Server configuration remains a separate shared runtime dependency. All `replace-me`, `example.com` and `example.invalid` values are placeholders and must be replaced. The production presets enable Redis TLS and Kafka SASL_SSL where configured; supply matching broker credentials and CA trust.

| Configuration | Meaning |
|---|---|
| `AWS_REGION` | Region used by DynamoDB/S3 SDK clients; default `ap-south-1` |
| `CUSTOMER_TABLE_NAME`, `NOTIFICATION_TABLE_NAME` | Existing DynamoDB tables with the schema expected by the application |
| `PRODUCT_IMAGES_BUCKET`, `INVOICE_BUCKET`, `DLQ_BUCKET` | Existing S3 buckets; product bucket also holds catalog imports/exports |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_SSL_ENABLED` | Shared Redis cache and notification lease store |
| `KAFKA_BOOTSTRAP_SERVERS`, `KAFKA_SECURITY_PROTOCOL`, `KAFKA_SASL_MECHANISM` | Broker discovery and security |
| `SCHEMA_REGISTRY_URL` | Confluent-compatible schema registry endpoint |
| `OIDC_ISSUER_URI`, `OIDC_AUDIENCE` | Issuer URL and required JWT audience (`ecommerce-api` by default), consistent across gateway and Customer/Order/Product/Payment |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_FROM`, `MAIL_AUTH`, `MAIL_STARTTLS_ENABLED` | SMTP server/sender and security settings |
| `INVOICE_PUBLIC_BASE_URL` | Customer-visible HTTPS base URL for invoice links |
| `DB_SSL_MODE` | PostgreSQL TLS mode (`require` by default); use `verify-full` and a mounted CA when supported |
| `DB_POOL_MAX_SIZE`, `DB_POOL_MIN_IDLE` | Per-Pod Hikari pool bounds (10 / 2 by default) |

The two example env files live under `deploy/k8s/examples/`. Copy them to ignored `*.local.env` files, fill them using your secret-management workflow, then create:

- `ecommerce-secrets`: `ORDER_SERVICE_PASSWORD`, `INVOICE_BACKFILL_TOKEN`, `MAIL_USERNAME`, `MAIL_PASSWORD`; optional Redis and Kafka/Schema Registry credentials as shown in the example.
- `order-db`, `payment-db`, `product-db`: service-specific `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`.

Example commands (run against the intended context):

```bash
kubectl --context YOUR_CONTEXT create namespace ecommerce-dev
kubectl --context YOUR_CONTEXT label namespace ecommerce-dev \
  pod-security.kubernetes.io/enforce=restricted pod-security.kubernetes.io/audit=restricted \
  pod-security.kubernetes.io/warn=restricted
kubectl --context YOUR_CONTEXT -n ecommerce-dev create secret generic ecommerce-secrets   --from-env-file=ecommerce-secrets.local.env
kubectl --context YOUR_CONTEXT -n ecommerce-dev create secret generic order-db --from-env-file=order-db.local.env
kubectl --context YOUR_CONTEXT -n ecommerce-dev create secret generic payment-db --from-env-file=payment-db.local.env
kubectl --context YOUR_CONTEXT -n ecommerce-dev create secret generic product-db --from-env-file=product-db.local.env
```

For production, prefer an approved external-secret/CSI integration that creates these same names. RBAC and encryption at rest for Kubernetes Secrets are cluster responsibilities. SQL migration hooks default to the owning service DB Secret. Use a separate migration-owner role and a restricted application role where required; set `migration.databaseSecret` to the pre-existing owner-role Secret. An empty value falls back to `service.databaseSecret`.

The `k8s` profile uses the AWS SDK default credentials chain. Associate `customer-service`, `product-service`, and `notification-service` ServiceAccounts with individual EKS Pod Identity roles (or IRSA where appropriate). Pod Identity injects its own projected token; the disabled default API token is unrelated. The AWS STS module is included for IRSA. Follow the AWS setup and SDK requirements for [Pod Identity](https://docs.aws.amazon.com/eks/latest/userguide/pod-id-minimum-sdk.html) or [IRSA](https://docs.aws.amazon.com/eks/latest/userguide/iam-roles-for-service-accounts-minimum-sdk.html). Do not mount developer AWS profiles or set permanent access keys. Customer needs its DynamoDB operations; product needs S3 catalog/image operations; notification needs DynamoDB and S3 invoice/DLQ operations. Review exact actions and resource ARNs from the code. Order/payment obtain DB credentials from their Kubernetes Secrets and do not need AWS access just to connect to PostgreSQL.

Custom Kafka factories now pass `spring.kafka.properties.*` through to clients. SASL/SCRAM/PLAIN and TLS can be configured via those properties. AWS MSK IAM requires an appropriate client authentication library/configuration, which is not bundled automatically. For a registry requiring HTTP Basic authentication, set `config.SCHEMA_REGISTRY_BASIC_AUTH_CREDENTIALS_SOURCE: USER_INFO` and provide `SCHEMA_REGISTRY_BASIC_AUTH_USER_INFO` in the shared Secret. Without basic authentication the default URL credential source accepts a plain registry endpoint. Automatic topic creation is off in `k8s`: provision `order-topic`, `payment-topic`, `order-notifications-dlq`, and `payment-notifications-dlq` first (defaults: ten partitions, replication three, business-topic min ISR two). Use counts appropriate for your broker cluster.

Each service site values file can contain just the keys that differ from the selected preset. For example, the Order fragment below configures Schema Registry authentication and its report schedule. Supply the remaining endpoints listed above for an actual environment.

```yaml
config:
  KAFKA_BOOTSTRAP_SERVERS: broker.example.net:9093
  SCHEMA_REGISTRY_URL: https://schemas.example.net
  SCHEMA_REGISTRY_BASIC_AUTH_CREDENTIALS_SOURCE: USER_INFO
  OIDC_ISSUER_URI: https://identity.example.net/realms/shop
reports:
  schedule: "45 0 * * *"
```

## Database migrations

Product, Order and Payment each run one explicit migration Job as a `pre-install,pre-upgrade` hook in their own release. An Order upgrade runs only the Order migration hook before rolling out Order. Application Pods use `ddl-auto: validate`, disable Flyway execution, and never initialize Batch tables. The migration image contains clean production baselines without demo catalog rows or random historical dates; legacy local product migrations remain untouched.

For empty databases, V1 creates the application schema and V2 creates Spring Batch 5.1 metadata. History is stored in `ecommerce_k8s_schema_history`. Migrate is repeatable; clean and automatic baseline are disabled. Keep applied SQL immutable and add new numbered migrations for future changes.

The migration image pins Flyway 9.22.3 to match the application's existing major version. Validation against PostgreSQL 16.16 succeeded, but Flyway warns that PostgreSQL 15 is its latest tested version. Qualify your exact database engine version and a supported Flyway upgrade before a production rollout. Set `config.DB_SSL_MODE: verify-full` and `database.caConfigMap` to a pre-existing ConfigMap containing `root.crt` when PostgreSQL certificate verification is required. The owning service, its migration hook and its report worker use those TLS settings. The CA ConfigMap and database Secret must exist before a pre-install hook starts.

**Existing databases require an adoption review.** Back up and stop old workers, compare tables, constraints, columns and sequence increments with the V1 SQL, and verify existing Batch metadata matches V2. Use an explicit Flyway baseline at version 1 if only the application schema already exists, or version 2 if both application and Batch schemas exist and match. Do not baseline an empty/partial schema, automatically repair history, reset sequences, or replay legacy product seed migrations. Legacy product `flyway_schema_history` can remain; the Kubernetes history uses a distinct name. This review cannot be automated safely without inspecting your live schema.

An operator can invoke the image's `/flyway/flyway` entrypoint with a private env file containing `FLYWAY_URL`, `FLYWAY_USER`, `FLYWAY_PASSWORD`, `FLYWAY_TABLE=ecommerce_k8s_schema_history` and the appropriate `FLYWAY_LOCATIONS` to run the explicit `baseline` command. The normal `/flyway/migrate.sh` entrypoint only permits migration.

## Helm install and upgrade

Create the namespace, database Secrets, shared Secret, CA ConfigMaps, workload identities and external resources first. Install Config Server and wait for it before installing its consumers. Each release has its own published application tag and site values file. SQL charts also need a published `migrations` image: an empty `migration.image.tag` uses the application tag, or set it explicitly to a compatible migration image tag.

This production example bootstraps Config Server, then installs or upgrades Order. Set the variables to the intended context, namespace, registry and independently selected tags. The site files are operator inputs containing the real endpoints.

```bash
set -e
: "${CTX:?cluster context}" "${NS:?namespace}" "${REGISTRY:?registry prefix}"
: "${CONFIG_TAG:?config-server image tag}" "${ORDER_TAG:?order image tag}" "${MIGRATION_TAG:?migration image tag}"
helm upgrade --install config-server config-server/helm/config-server \
  --kube-context "$CTX" -n "$NS" \
  -f config-server/helm/config-server/environments/production/values.yaml -f site-config-server.yaml \
  --set-string image.registry="$REGISTRY",image.tag="$CONFIG_TAG" --wait --timeout 12m
helm upgrade --install order-service order/helm/order-service \
  --kube-context "$CTX" -n "$NS" \
  -f order/helm/order-service/environments/production/values.yaml -f site-order.yaml \
  --set-string image.registry="$REGISTRY",image.tag="$ORDER_TAG" \
  --set-string migration.image.registry="$REGISTRY",migration.image.tag="$MIGRATION_TAG" \
  --wait --timeout 12m
helm --kube-context "$CTX" -n "$NS" status order-service
kubectl --context "$CTX" -n "$NS" get deployments,cronjobs,jobs
```

Use the same command structure for the other five release/chart pairs in the ownership table. Supply a migration image for Product and Payment too. All three SQL services need their hooks complete before their APIs become ready. Ensure the required downstream APIs are available before serving checkout traffic. There is no command that upgrades an umbrella release.

Check `kubectl logs job/migrate-order` in the release namespace when an Order migration fails. Archive logs before retrying because the next attempt replaces that hook Job. Fix the cause, then retry only `helm upgrade --install order-service ...`. Other service releases are unaffected by the command. Previously applied SQL changes remain in the database even if the application rollout fails.

To roll back Order resources, first confirm the earlier application is compatible with the current database schema and API/event contracts, then:

```bash
helm --kube-context "$CTX" -n "$NS" history order-service
helm --kube-context "$CTX" -n "$NS" rollback order-service REVISION --wait --timeout 12m
```

Rollback changes the Order Deployment, configuration and report schedule together. It does not run a down migration or change the other six releases. Hooks run on install/upgrade, not Helm rollback. A manually launched report Job already running is not rewritten by a CronJob update; account for in-flight jobs when changing report code.

For a preview use `scripts/render-k8s.sh order-service production REGISTRY TAG`, or `helm template` with the same namespace, environment and site values as the deployment. The render script's `all` selector concatenates seven independent chart renders for inspection; it is not a release. `scripts/render-migrations.sh order-service production REGISTRY TAG` previews that service's hook only. Use Helm release commands for lifecycle management.

Optional Ingress belongs to the Gateway chart and uses `ingress.enabled`; it requires a host, TLS Secret, class and controller namespace. The chart supplies the corresponding gateway NetworkPolicy allowance. Each service's disruption budget and autoscaling use `service.pdb.enabled` and `service.autoscaling.enabled`. Validate a signed request against the real issuer before opening ingress.

### Daily report workers

The Order chart schedules `order-daily-report`; the Payment chart schedules `payment-daily-report`. Both schedules use UTC. Each starts its corresponding service image with `--daily-report`, connects directly to its database, executes the existing Spring Batch report and exits. Spring uses the UTC day as the job identity. The API Deployments disable their embedded daily report schedules. Saga processing, outbox and other service timers continue in their owning applications. The report process uses the ConfigMap and its database Secret without the application's shared credentials.

Use `reports.schedule` in the owning service's values for cadence. Use `reports.suspend: true` to pause external schedules during cutover. With `reports.enabled: false` the services fall back to embedded scheduling. The 30-minute start deadline bounds missed runs, `Forbid` limits overlap per CronJob and `backoffLimit: 0` leaves a failed Kubernetes Job for investigation. Check `kubectl describe cronjob`, Job logs and Batch history before a manual retry. For an earlier day generate a Job manifest with `kubectl create job --from=cronjob/order-daily-report UNIQUE-NAME --dry-run=client -o yaml`, add `REPORT_DATE=YYYY-MM-DD` to the report container before creating it, and check the exit status and report rows. The database advisory lock and completed-instance check also apply to manual starts.

### Transition from an existing umbrella or manifest deployment

A fresh namespace avoids ownership conflicts with existing Services, Deployments and ConfigMaps. Provision the target namespace and external Secret references first. Before pointing two installations at live databases or Kafka, drain old workers and stop their timers and consumers. Validate a database backup and the adoption baseline. Confirm old migration Jobs are inactive and archive their logs. Install the seven service charts with Order and Payment report scheduling suspended, confirm service readiness and OIDC/API behavior, switch traffic, then enable the report schedules in a Helm upgrade. Plan any required backfill for the transition window. Keep the old deployment definition available for recovery. The old `ecommerce` umbrella release and `ecommerce-migrations` release cannot coexist with these charts in the same namespace: Service, Deployment and hook names overlap. Do not use Helm takeover flags or relabel objects while the old release can still reconcile, roll back or uninstall them. A same-namespace migration requires a separately reviewed ownership-transfer plan. Retain the old chart/version for recovery until cutover is complete.

Prometheus must discover Pods or use a PodMonitor matching the included labels. Annotation metadata is supplied but requires an annotation-aware scrape configuration; annotations alone do not install monitoring. Use `/actuator/prometheus`. The five business services write JSON to stdout under `k8s`; gateway and Config Server use Spring Boot's default console formatting. Use Alloy or another supported Kubernetes log collector. No Promtail workload is introduced. Tracing is off until `TRACING_ENABLED=true` and a reachable `ZIPKIN_ENDPOINT` are configured.

Before scaling, measure JVM/container memory and DB connections. A synchronous Batch job holds one additional PostgreSQL connection for its advisory lock while job work uses other pooled connections. Keep the pool above one connection and budget all replicas against database limits. Optional HPA requires Metrics Server; Kafka consumer scaling should use lag and respect topic partition counts. Ten partitions cap active consumers per group at ten with the present listener concurrency.

## Runtime reliability and limits

- Notification processing now acquires a renewable Redis owner lease, sends/persists, marks DONE conditionally for that same owner, then acknowledges Kafka. Busy or unknown claim results retry. Failures release only the owner's lease; mail errors propagate. Lease defaults to two minutes and DONE retention to 30 days (`notification.delivery.lease`, `.retention`). Keep Redis durable and tune retention beyond the intended replay horizon.
- This provides at-least-once delivery: a crash after SMTP accepted mail but before completion may send a duplicate; Redis loss/expiry or replay beyond retention can also repeat work. SMTP has no atomic transaction with Redis/DynamoDB. Migration uses new `delivery:v2:` keys so old prematurely marked DONE records are not trusted; replay can repeat previously delivered mail.
- In `k8s`, each Spring Batch job name is protected by a PostgreSQL session advisory lock through its synchronous launch. Another replica cannot launch that job concurrently. A new owner marks abandoned running executions/steps failed and resumes the interrupted parameters. All launchers must use the managed proxy; do not run old uncoordinated workers or alternate asynchronous launchers against the same metadata.
- Calendar reports/reconciliation/catalog jobs use stable UTC day identifiers; invoice backfill uses a UTC hour identifier. Repeated completion attempts are rejected by Spring Batch. Fixed-delay maintenance/saga work retains new run IDs and its existing idempotent/row-lock behavior.
- Advisory locks release on DB session loss. They do not fence an old JVM that continues external work after losing its connection; preserve business idempotency and run failure-injection tests before scaling. Metadata/file purges are repeat-safe maintenance and may run on multiple replicas.
- Catalog export now streams a fresh complete temporary file and uploads it within one restartable step. Retry regenerates data and overwrites the same S3 key; no checkpoint depends on a dead Pod's filesystem. Each attempt reflects the catalog during that attempt, not a historical snapshot. Large exports need transaction duration/resource measurements.
- Catalog import follow-up moves use the file key in the returned Batch execution. When recovery resumes an earlier file, the newly discovered file remains pending instead of being archived without processing.
- Existing order saga claims, payment outbox and inventory locks remain. HTTP timeout units are corrected. Database schema rollback is not implied by `kubectl rollout undo`; use backward-compatible migrations.

## Validation and release gates

See the [Helm validation record](helm-validation.md) for actual executed checks. Before production, run a real order flow with your AWS resources, valid/invalid JWTs, authenticated SMTP, Kafka/SASL and Schema Registry. Kill Pods during payment publication, notification delivery and catalog export; test two replicas and validate stock, payment, email and batch outcomes. Test database backup/restore, workload identity permissions, certificate trust, secret rotation, and resource-specific user authorization.
