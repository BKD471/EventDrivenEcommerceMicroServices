# Helm implementation and validation

Seven application charts live beside the service code under each module's `helm/` directory. Each selects a committed dependency archive of `deploy/helm/ecommerce-library`. Service configuration and resource ownership are independent. SQL migration hooks and daily report CronJobs belong to their owning service release. CI and render scripts consume these same charts. See the [deployment guide](kubernetes.md) and [GitOps example](helm-gitops.md).

## Current service release split

The release split changes Helm resources, validation scripts and deployment documentation. Java application behavior is unchanged; the Java suite was not rerun for this chart-only change. The following checks completed on 6 December 2026 with Helm 3.19.4 and a disposable kind cluster running Kubernetes 1.37.0.

| Check | Observed result |
|---|---|
| Offline charts and packages | All 21 service/environment combinations passed strict lint and rendering. Each environment contains 40 uniquely owned resources: seven Deployments, Services, ServiceAccounts, ConfigMaps and NetworkPolicies, three migration hooks and two report CronJobs. All seven packaged charts rendered identically to their source charts without rebuilding dependencies. |
| Validation and review | Checked service identity, selectors, configuration checksums, production tag rejection, migration credentials/image/CA overrides, report ownership, HPA/PDB and Gateway ingress. Empty ConfigMaps exposed a YAML edge case; it was fixed in the library and all seven bundled archives, with a regression check added. |
| Independent installation | All seven separately named Helm releases reached `deployed` status and all seven Deployments became ready using disposable PostgreSQL, Redis and Kafka dependencies. Each SQL release completed its own migration hook. |
| Order-only upgrade | Upgraded Order from revision 1 to 2, changing its image tag, DB pool configuration and report schedule from 00:30 to 00:45 UTC. Order received a new pod and migration Job. The other six release revisions, manifest hashes, Deployment generations, pod UIDs and restart counts were unchanged; Product and Payment migration Jobs were unchanged too. |
| Order-only rollback | Rolled Order back to revision 1, creating revision 3. Its manifest hash and 00:30 UTC schedule matched the original. The Order migration hook did not rerun. The other six releases and pods remained unchanged by the same checks. |
| Service-owned report execution | Manually created Order and Payment Jobs from their own CronJobs; both completed. Repeating both Jobs succeeded and each database retained exactly one completed Batch execution for its report day. |
| Kubernetes API validation | Server-side dry runs accepted all seven production renders with HPA/PDB and database CA mounts enabled, plus Gateway ingress and its controller NetworkPolicy allowance. |

The Order upgrade used two tags pointing to the same previously validated application image to exercise rollout and ownership isolation. It did not qualify a new Java binary or test mixed-version business behavior. Runtime evidence compared release state before the upgrade, after it and after rollback.

## Earlier checks before the service release split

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

The integration environment used local containers and test credentials. Workload identity, cloud storage, real SMTP, authenticated Schema Registry traffic, identity-provider-issued tokens, cloud ingress and a complete checkout still need target-environment testing. The Argo CD Applications are configuration examples. The release lifecycle above was exercised using the Helm CLI. Existing infrastructure-dependent `*ApplicationTests` are outside the unit/slice selection.

Database backups, cross-service authorization and the existing notification DLQ archival failure path also need review before production. The [initial implementation record](kubernetes-implementation.md) describes those findings and earlier isolated Redis and PostgreSQL coordination checks.
