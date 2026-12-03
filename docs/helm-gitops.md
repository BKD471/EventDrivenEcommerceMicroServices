# Deploying with Argo CD

Use one Argo CD Application for the seven ecommerce services, scheduled reports and three database migrations. Its two Git sources select the application and migration charts at the same reviewed commit. Argo CD renders the charts with Helm and owns synchronization and deployment history. For environments using the Helm CLI, the release order is the migration chart followed by the application chart. Choose one controller for each namespace. [Argo CD Helm integration](https://argo-cd.readthedocs.io/en/stable/user-guide/helm/)

## Configure the Application

1. Create and label the destination namespace as described in the [deployment guide](kubernetes.md). Provision the three database Secrets, application credentials, workload identities and registry access in that namespace. The first migration needs working database endpoints and credentials before workloads are applied.
2. Copy [application.example.yaml](../deploy/gitops/application.example.yaml) into your environment configuration. Set the Argo CD namespace, AppProject, destination, Git URL, full commit SHA, image registry and immutable release tag. The YAML anchors keep the two charts on the same commit and images on the same release. The AppProject must permit these Git and cluster destinations.
3. Supply your application configuration as a reviewed Helm values file in the source repository or via the application chart's `valuesObject`. Replace the sample hosts, bucket names, OIDC settings and other environment placeholders. For different migration database owners, set `database.secrets.order`, `.payment` and `.product` in the migration source. For PostgreSQL certificate verification set `database.sslMode: verify-full` and `database.caConfigMap` to a ConfigMap with a `root.crt` entry. Configure certificate trust in the application separately. The migration root CA is public certificate material. Database passwords belong in the referenced Secrets.
4. Register the edited Application and start a **full sync**. The example uses manual sync so an operator chooses when the database steps start. The Argo CD installation must support `spec.sources` and Helm `valuesObject`. [Multiple sources](https://argo-cd.readthedocs.io/en/stable/user-guide/multiple_sources/)

```sh
kubectl --context "$ARGO_CONTEXT" apply -f application.yaml
argocd app diff ecommerce
argocd app sync ecommerce
argocd app wait ecommerce --sync --health --timeout 1800
```

## Migration ordering and recovery

The same three Jobs carry Helm `pre-install,pre-upgrade` hooks. Argo CD maps these annotations to its **PreSync** phase. During a full sync, each Job runs Flyway against its own database, then the workload phase can start after all Jobs succeed. The ordering comes from the hook phase, independent of the order of sources in the Application. Selective sync skips hooks, so use full sync for releases. Keep the charts on compatible Helm annotations when adding hooks. Argo CD ignores Helm hooks when native Argo CD hooks are also defined. [Hook mapping](https://argo-cd.readthedocs.io/en/stable/user-guide/helm/) · [Sync phases](https://argo-cd.readthedocs.io/en/stable/user-guide/sync-waves/)

Migration Jobs use fixed names and `before-hook-creation` so the next run can use the new immutable Job spec. The previous attempt remains available for logs until it is replaced. A sync may migrate one database before a different database fails. Inspect the Job and database history, resolve the failure, and run a full sync again. Flyway validates history and applies outstanding versions. Archive the previous attempt's logs before retrying. Existing databases need a reviewed baseline as described in the deployment guide.

```sh
kubectl --context "$WORKLOAD_CONTEXT" -n ecommerce-production get jobs -l app.kubernetes.io/component=migration
kubectl --context "$WORKLOAD_CONTEXT" -n ecommerce-production logs job/migrate-order
```

A failed PreSync blocks the new application rollout and leaves any completed SQL changes in place. Use backward-compatible migrations while the previous application can still be serving. Recover an application revision through a reviewed Git change and a full sync. Preserve forward database history and use the database recovery procedure where data restoration is needed.
