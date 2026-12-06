# Independent service deployment with Argo CD

Use one Argo CD Application per service. Each selects its own chart path, Git commit, image tag and environment values. Argo CD renders Helm templates and manages synchronization/history; it does not create the Helm CLI release history. Choose one manager for each set of resources. Use Git changes and Argo CD sync for an Argo-managed service, rather than `helm upgrade` or `helm rollback`. [Argo CD Helm integration](https://argo-cd.readthedocs.io/en/stable/user-guide/helm/)

The [example manifest](../deploy/gitops/application.example.yaml) contains seven separate Application documents. Order owns its migration and report within its Application; updating Order's pin does not update the other six pins. There is no multi-source umbrella Application.

## Configure the Applications

1. Create and label the workload namespace as described in the [deployment guide](kubernetes.md). Provision the database Secrets, shared application credentials, any CA ConfigMaps, workload identities and registry access. Migration hooks need these external resources before the first sync.
2. Copy the example into your environment repository. Set each Application's Argo CD namespace, AppProject, destination, Git URL, full commit SHA, registry and immutable image tag. Set compatible migration image tags for Product, Order and Payment. Pins are deliberately separate; promote only the service being released.
3. Add the real service configuration through a reviewed site values file in that source revision or `helm.valuesObject`. Replace endpoint, bucket and OIDC placeholders. For separate database owners set `migration.databaseSecret`; for certificate verification set `config.DB_SSL_MODE: verify-full` and `database.caConfigMap` to a pre-existing ConfigMap containing `root.crt`. Credentials remain in Secrets.
4. Register the Applications, sync Config Server first, and wait until it is healthy. Then perform a full sync for each consumer. The example uses manual sync, so creating these Application objects does not launch the database migrations immediately. The Argo CD installation must support Helm `valuesObject`.

```sh
kubectl --context "$ARGO_CONTEXT" apply -f applications.yaml
argocd app diff config-server
argocd app sync config-server
argocd app wait config-server --sync --health --timeout 900
argocd app diff order-service
argocd app sync order-service
argocd app wait order-service --sync --health --timeout 1800
```

Continue with the other service names in the ownership table in the deployment guide. Make downstream services ready before serving checkout traffic. These are separate Applications: a sync wave inside one Application does not establish readiness ordering across all seven. Bootstrap that dependency explicitly or use a separately configured and tested orchestration mechanism.

The example keeps each Application name equal to `helm.releaseName`. If adding environment suffixes for multiple environments managed by one Argo CD instance, change both consistently and retain the fixed Kubernetes Service names within separate workload namespaces. This avoids differences between the Helm instance label and Argo CD's default instance label. [Release name and tracking labels](https://argo-cd.readthedocs.io/en/stable/user-guide/helm/#helm-release-name)

## Migration ordering and recovery

Each SQL service's `pre-install,pre-upgrade` Helm Job maps to Argo CD's PreSync phase. Its database migration must succeed before that Application applies its workloads. Full sync executes the hook; selective sync skips hooks. Argo CD treats installs/upgrades as sync operations, so a later full sync may run the migration again; Flyway validates history and applies only outstanding versions. Do not mix native Argo hook annotations into these templates without reviewing the mapping. [Hook mapping](https://argo-cd.readthedocs.io/en/stable/user-guide/helm/#helm-hooks) · [Sync phases](https://argo-cd.readthedocs.io/en/stable/user-guide/sync-waves/)

Jobs use fixed names and `before-hook-creation`, leaving an attempt available for logs until the next one replaces it. An Order migration failure blocks Order's new workload sync, while other Applications retain their own state. Archive logs, inspect the database history, fix the cause and perform another full sync for Order. Existing databases need the reviewed baseline described in the deployment guide.

```sh
kubectl --context "$WORKLOAD_CONTEXT" -n ecommerce-production logs job/migrate-order
argocd app diff order-service
argocd app sync order-service
```

Recover application code/configuration through a reviewed Git change to that service's previous compatible pins and a full sync. This can rerun PreSync against the earlier migration image; verify that image understands the current Flyway history, or retain a compatible forward migration image pin. A rollback does not undo schema/data changes. Use backward-compatible database changes and preserve migration history. Shared API/event contracts, Config Server and external dependencies still require compatibility across service versions.
