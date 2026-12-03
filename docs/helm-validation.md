# Helm implementation and validation

The application and migration charts in `deploy/helm/` are the source for Kubernetes releases. The application chart owns service DNS names, configuration, networking and batch schedules. The migration chart has a separate lifecycle so an operator can see which database failed before releasing new application code. CI and the render scripts consume the same chart templates. For installation, upgrades and migration from a previous deployment, see the [Helm deployment guide](kubernetes.md). For an Argo CD installation, see the [GitOps example](helm-gitops.md).

## Executed checks

| Check | Observed result |
|---|---|
| Java 21 clean Maven verification | 419 unit and slice tests across 78 reports, zero failures, errors or skips. All eight application archives and the shared library passed the packaging check. |
| Chart validation | Helm 3.19.4 strict lint and packaging succeeded for both charts. Development and production renders each produced seven private Deployments and two CronJobs in the 25-resource application release, plus three migration hooks. |
| Migration lifecycle | Real Helm install and upgrade against three separate disposable PostgreSQL databases completed. Flyway created the application and Batch schemas, then successfully checked existing migration history on upgrade. |
| Application installation | All seven Deployments reached readiness in one Helm release on kind. Local PostgreSQL, Redis and Kafka supplied dependencies. Initial startup exposed an unconditional Schema Registry Basic auth setting. The Config Server default now supports registries without Basic auth, and the notification service started successfully. |
| Application upgrade and rollback | A Helm upgrade changed the order CronJob schedule from 00:30 UTC to 00:45 UTC. Helm rollback restored 00:30 UTC. |
| Report execution and repeats | Schedules were suspended for the test. A Job was created manually from each CronJob template. Both processes exited successfully and Spring Batch recorded completed order and payment reports. On a second invocation for the same UTC day, both Jobs exited successfully and each database still contained exactly one execution for its report. |
| HTTP smoke check | A product catalog read succeeded against the empty test database, the gateway reported ready, and an unauthenticated product request through the gateway was rejected. |
| Optional production resources | The local Kubernetes API accepted a server-side dry run with ingress and its controller allowance, autoscaling, disruption budget and PostgreSQL CA mounts enabled. |

## Scope of the checks

The integration environment used local containers and test credentials. Workload identity, cloud storage, real SMTP, authenticated Schema Registry traffic, identity-provider-issued tokens, cloud ingress and a complete checkout still need target-environment testing. The Argo CD Application is a configuration example. The release lifecycle above was exercised using the Helm CLI. Existing infrastructure-dependent `*ApplicationTests` are outside the unit/slice selection.

Database backups, cross-service authorization and the existing notification DLQ archival failure path also need review before production. The [initial implementation record](kubernetes-implementation.md) describes those findings and earlier isolated Redis and PostgreSQL coordination checks.
