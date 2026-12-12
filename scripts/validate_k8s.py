#!/usr/bin/env python3
"""Validate each independent Helm release offline; never contacts Kubernetes."""
from pathlib import Path
import json
import os
import subprocess
import tarfile
import tempfile

import yaml

ROOT = Path(__file__).resolve().parents[1]
HELM = os.environ.get("HELM", "helm")
SERVICES = {
    "config-server": ("config-server", 8888),
    "api-gateway": ("api-gateway", 8222),
    "customer-service": ("customer", 8090),
    "product-service": ("product", 8050),
    "order-service": ("order", 8070),
    "payment-service": ("payment", 8060),
    "notification-service": ("notification", 8040),
}
SQL = {"product-service", "order-service", "payment-service"}
REPORTS = {"order-service", "payment-service"}
REGISTRY = "example.invalid/ecommerce"
TAG = "validation-123"


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def run(args, success=True):
    result = subprocess.run([str(a) for a in args], text=True, capture_output=True)
    if success and result.returncode:
        raise SystemExit(f"Command failed: {' '.join(map(str, args))}\n{result.stdout}{result.stderr}")
    if not success:
        require(result.returncode != 0, f"Expected rejection: {' '.join(map(str, args))}")
    return result.stdout


def objects(text):
    return [obj for obj in yaml.safe_load_all(text) if obj]


def chart(name):
    return ROOT / SERVICES[name][0] / "helm" / name


def command(name, environment="dev", overrides=(), source=None):
    return [HELM, "template", name, source or chart(name), "--namespace", f"ecommerce-{environment}",
            "--values", chart(name) / "environments" / environment / "values.yaml",
            "--set-string", f"image.registry={REGISTRY}", "--set-string", f"image.tag={TAG}", *overrides]


def render(name, environment="dev", overrides=(), source=None):
    return objects(run(command(name, environment, overrides, source)))


def resource_map(resources):
    result = {}
    for obj in resources:
        metadata = obj["metadata"]
        key = (obj["apiVersion"], obj["kind"], metadata.get("namespace"), metadata["name"])
        require(key not in result, f"Duplicate resource ownership: {key}")
        result[key] = obj
    return result


def kind(resources, resource_kind):
    return [obj for obj in resources if obj["kind"] == resource_kind]


def only(resources, resource_kind):
    found = kind(resources, resource_kind)
    require(len(found) == 1, f"Expected one {resource_kind}, got {len(found)}")
    return found[0]


def environment_values(container):
    return {item["name"]: item.get("value") for item in container.get("env", [])}


def check_pod(pod, context):
    security = pod["securityContext"]
    require(security["runAsNonRoot"] and security["runAsUser"] == 10001, f"{context}: must run non-root")
    require(security["seccompProfile"]["type"] == "RuntimeDefault", f"{context}: missing seccomp")
    require(pod["automountServiceAccountToken"] is False, f"{context}: unexpected API token")
    require(any(v.get("emptyDir") is not None and v["name"] == "tmp" for v in pod["volumes"]),
            f"{context}: missing writable /tmp volume")
    for container in pod["containers"]:
        security = container["securityContext"]
        require(security["readOnlyRootFilesystem"] and security["allowPrivilegeEscalation"] is False,
                f"{context}: insecure container filesystem or privilege escalation")
        require("ALL" in security["capabilities"]["drop"], f"{context}: capabilities not dropped")
        require({"requests", "limits"} <= container["resources"].keys(), f"{context}: missing resources")
        require("AWS_ACCESS_KEY_ID" not in environment_values(container), f"{context}: static AWS credentials")


def check_service(name, environment, resources, check_runtime_config=True):
    module, port = SERVICES[name]
    for obj in resources:
        metadata = obj["metadata"]
        require(metadata["namespace"] == f"ecommerce-{environment}", f"{name}: wrong namespace")
        require(metadata["labels"]["app.kubernetes.io/instance"] == name, f"{name}: wrong release owner")
        require(obj["kind"] not in {"Secret", "Namespace", "Ingress", "ClusterRole", "ClusterRoleBinding"},
                f"{name}: unexpected shared or public resource")
    deployment = only(resources, "Deployment")
    service = only(resources, "Service")
    account = only(resources, "ServiceAccount")
    config = only(resources, "ConfigMap")
    require(deployment["metadata"]["name"] == service["metadata"]["name"] == account["metadata"]["name"] == name,
            f"{name}: chart must own exactly its named service")
    require(config["metadata"]["name"] == f"{name}-config", f"{name}: shared ConfigMap ownership")
    require(all(isinstance(value, str) for value in config["data"].values()), f"{name}: non-string ConfigMap data")
    template = deployment["spec"]["template"]
    pod = template["spec"]
    check_pod(pod, name)
    require(deployment["spec"]["replicas"] == 1, f"{name}: expected conservative replica default")
    require(pod["serviceAccountName"] == name and pod["terminationGracePeriodSeconds"] >= 60,
            f"{name}: wrong account or shutdown grace")
    container = pod["containers"][0]
    require(container["image"] == f"{REGISTRY}/{module}:{TAG}", f"{name}: wrong application image")
    require(container["ports"][0]["containerPort"] == port, f"{name}: wrong application port")
    require({"startupProbe", "readinessProbe", "livenessProbe"} <= container.keys(), f"{name}: missing probes")
    require(service["spec"]["type"] == "ClusterIP", f"{name}: unexpected public service")
    require(service["spec"]["selector"].items() <= template["metadata"]["labels"].items(), f"{name}: broken service selector")
    require(deployment["spec"]["selector"]["matchLabels"].items() <= template["metadata"]["labels"].items(),
            f"{name}: broken deployment selector")
    for policy in kind(resources, "NetworkPolicy"):
        selector = policy["spec"]["podSelector"]["matchLabels"]
        require(selector.get("app.kubernetes.io/name") == name and selector.get("app.kubernetes.io/instance") == name,
                f"{name}: network policy affects another release")
    require(kind(resources, "NetworkPolicy"), f"{name}: missing ingress policy")
    if name in {"customer-service", "order-service", "product-service", "payment-service"}:
        refs = {item["name"]: item.get("valueFrom", {}).get("secretKeyRef", {})
                for item in container.get("env", [])}
        require(refs.get("ORDER_SERVICE_PASSWORD", {}).get("key") == "ORDER_SERVICE_PASSWORD",
                f"{name}: internal API credential reference missing")
        require(refs["ORDER_SERVICE_PASSWORD"].get("optional", False) is False,
                f"{name}: internal API credential must be required")
        if check_runtime_config:
            require(config["data"].get("OIDC_ISSUER_URI") and config["data"].get("OIDC_AUDIENCE"),
                    f"{name}: backend JWT configuration missing")
    env = environment_values(container)
    require(env["EUREKA_CLIENT_ENABLED"] == "false", f"{name}: Eureka must be disabled")
    require(env["SPRING_PROFILES_ACTIVE"] == ("native" if name == "config-server" else "k8s"), f"{name}: wrong profile")
    if name != "config-server":
        require(env["SPRING_CONFIG_IMPORT"] == "configserver:http://config-server:8888", f"{name}: Config Server contract")
        refs = [ref["configMapRef"]["name"] for ref in container["envFrom"] if "configMapRef" in ref]
        require(refs == [f"{name}-config"], f"{name}: application must use its own config")
    require(template["metadata"]["annotations"].get("checksum/config"), f"{name}: missing config rollout checksum")

    jobs = kind(resources, "Job")
    require(len(jobs) == int(name in SQL), f"{name}: unexpected migration ownership")
    if jobs:
        job = jobs[0]
        require(job["metadata"]["name"] == f"migrate-{module}", f"{name}: wrong migration")
        require(job["metadata"]["annotations"]["helm.sh/hook"] == "pre-install,pre-upgrade", f"{name}: migration hook ordering")
        require(job["metadata"]["annotations"]["helm.sh/hook-delete-policy"] == "before-hook-creation", f"{name}: preserve migration evidence")
        migration_pod = job["spec"]["template"]["spec"]
        check_pod(migration_pod, f"{name} migration")
        migration = migration_pod["containers"][0]
        require(migration["image"] == f"{REGISTRY}/migrations:{TAG}", f"{name}: wrong migration image")
        require(environment_values(migration)["MIGRATION_SERVICE"] == module, f"{name}: migration targets another DB")
        require(migration["envFrom"] == [{"secretRef": {"name": f"{module}-db"}}], f"{name}: migration dependency must preexist")
        require(migration_pod["restartPolicy"] == "Never", f"{name}: unexpected migration restart policy")

    reports = kind(resources, "CronJob")
    require(len(reports) == int(name in REPORTS), f"{name}: unexpected report ownership")
    if reports:
        report = reports[0]
        require(report["metadata"]["name"] == f"{module}-daily-report", f"{name}: wrong report")
        schedule = report["spec"]
        job = schedule["jobTemplate"]["spec"]
        worker = job["template"]["spec"]
        check_pod(worker, f"{name} report")
        require(env.get(f"{module.upper()}_REPORT_BATCH_ENABLED") == "false", f"{name}: overlapping schedules")
        require(schedule["concurrencyPolicy"] == "Forbid" and schedule["timeZone"] == "Etc/UTC", f"{name}: schedule policy")
        require(worker["restartPolicy"] == "Never" and job["backoffLimit"] == 0, f"{name}: unexpected worker retry")
        require(worker["containers"][0]["args"] == ["--daily-report"], f"{name}: wrong worker entrypoint")
        require(worker["containers"][0]["image"] == container["image"], f"{name}: worker image differs from API")
        require(worker["containers"][0]["envFrom"] == [
            {"configMapRef": {"name": f"{name}-config"}}, {"secretRef": {"name": f"{module}-db"}}], f"{name}: wrong report dependencies")


snapshots = {}
for environment in ("dev", "test", "production"):
    combined = []
    for name in SERVICES:
        resources = objects(run([ROOT / "scripts/render-k8s.sh", name, environment, REGISTRY, TAG]))
        check_service(name, environment, resources)
        snapshots[(environment, name)] = resources
        combined.extend(resources)
        run([HELM, "lint", "--strict", chart(name), "--values", chart(name) / "environments" / environment / "values.yaml",
             "--set-string", f"image.tag={TAG}"])
    mapped = resource_map(combined)
    all_render = objects(run([ROOT / "scripts/render-k8s.sh", "all", environment, REGISTRY, TAG]))
    require(resource_map(all_render) == mapped, "all must concatenate the seven independent release renders")
    print(f"{environment}: seven isolated releases, {len(mapped)} resources, three migration hooks, two report schedules")

# Pinned artifacts must be usable without rebuilding from mutable library source.
with tempfile.TemporaryDirectory() as output:
    for name in SERVICES:
        metadata = yaml.safe_load((chart(name) / "Chart.yaml").read_text())
        lock = yaml.safe_load((chart(name) / "Chart.lock").read_text())
        dependency = metadata["dependencies"][0]
        require(len(metadata["dependencies"]) == 1 and dependency["name"] == "ecommerce-library", f"{name}: wrong dependency")
        require(lock["dependencies"] == metadata["dependencies"], f"{name}: dependency lock differs")
        artifact = chart(name) / "charts" / f"ecommerce-library-{dependency['version']}.tgz"
        require(artifact.is_file(), f"{name}: missing pinned library artifact")
        with tarfile.open(artifact) as archive:
            library = yaml.safe_load(archive.extractfile("ecommerce-library/Chart.yaml"))
        require(library["type"] == "library" and library["version"] == dependency["version"], f"{name}: invalid library package")
        run([HELM, "package", chart(name), "--destination", output])
        package = Path(output) / f"{metadata['name']}-{metadata['version']}.tgz"
        require(render(name, source=package) == snapshots[("dev", name)], f"{name}: packaged chart changes rendering")

# A local config change must roll only this chart's Deployment; its stable selectors must survive upgrades.
for name in SERVICES:
    baseline = snapshots[("dev", name)]
    changed = render(name, overrides=["--set-string", "config.VALIDATION_MARKER=changed", "--set-string", "image.tag=validation-456"])
    before = only(baseline, "Deployment")
    after = only(changed, "Deployment")
    require(before["spec"]["selector"] == after["spec"]["selector"], f"{name}: upgrade changes immutable selector")
    require(before["spec"]["template"]["metadata"]["annotations"]["checksum/config"] !=
            after["spec"]["template"]["metadata"]["annotations"]["checksum/config"], f"{name}: config change does not roll pods")
    require(set(resource_map(baseline)) == set(resource_map(changed)), f"{name}: upgrade changes resource ownership")
    run(command(name, overrides=["--set-string", "service.name=other-service"]), success=False)
    run(command(name, "production", ["--set-string", "image.tag=latest"]), success=False)

for name in SERVICES.keys() - SQL:
    # Helm merges maps, so null each default key to exercise a truly empty config.
    defaults = yaml.safe_load((chart(name) / "values.yaml").read_text())["config"]
    empty_config = json.dumps(dict.fromkeys(defaults))
    resources = render(name, overrides=["--set-json", f"config={empty_config}"])
    config = only(resources, "ConfigMap")
    require(config["data"] == {}, f"{name}: empty config must render an empty data map")
    require(set(config["metadata"]) == {"name", "namespace", "labels"}, f"{name}: malformed empty-config metadata")
    # This case checks YAML shape only; intentionally empty config cannot start an API.
    check_service(name, "dev", resources, check_runtime_config=False)

for name in SQL:
    module = SERVICES[name][0]
    resources = render(name, overrides=["--set-string", "migration.databaseSecret=ddl-credentials",
                                       "--set-string", "migration.image.registry=example.invalid/schema",
                                       "--set-string", "migration.image.tag=migration-789",
                                       "--set-string", "database.caConfigMap=database-root-ca",
                                       "--set-string", "config.DB_SSL_MODE=verify-full"])
    migration = only(resources, "Job")["spec"]["template"]["spec"]["containers"][0]
    require(migration["envFrom"] == [{"secretRef": {"name": "ddl-credentials"}}], f"{name}: DDL secret override ignored")
    require(migration["image"] == "example.invalid/schema/migrations:migration-789", f"{name}: migration image override ignored")
    require(environment_values(migration)["DB_SSL_MODE"] == "verify-full", f"{name}: migration TLS policy mismatch")
    pods = [only(resources, "Deployment")["spec"]["template"]["spec"]]
    pods += [j["spec"]["jobTemplate"]["spec"]["template"]["spec"] for j in kind(resources, "CronJob")]
    for pod in pods:
        require({"secretRef": {"name": f"{module}-db"}} in pod["containers"][0]["envFrom"], f"{name}: DDL secret leaked to app")
    pods.append(only(resources, "Job")["spec"]["template"]["spec"])
    for pod in pods:
        require(any(v.get("configMap", {}).get("name") == "database-root-ca" for v in pod["volumes"]), f"{name}: CA not mounted")
        require(any(m["mountPath"] == "/var/run/db-tls/.postgresql" and m["readOnly"] for m in pod["containers"][0]["volumeMounts"]),
                f"{name}: wrong PostgreSQL CA path")
    migration_only = objects(run([ROOT / "scripts/render-migrations.sh", name, "dev", REGISTRY, TAG]))
    require(migration_only == kind(snapshots[("dev", name)], "Job"), f"{name}: migration renderer diverges")
    require(not kind(render(name, overrides=["--set", "migration.enabled=false"]), "Job"), f"{name}: cannot disable migration")
    run(command(name, "production", ["--set-string", "migration.image.tag=latest"]), success=False)

for name in REPORTS:
    resources = render(name, overrides=["--set", "reports.enabled=false"])
    require(not kind(resources, "CronJob"), f"{name}: report disable ignored")
    env = environment_values(only(resources, "Deployment")["spec"]["template"]["spec"]["containers"][0])
    require(env.get(f"{SERVICES[name][0].upper()}_REPORT_BATCH_ENABLED") != "false", f"{name}: embedded scheduler not restored")

scaled = render("order-service", overrides=["--set", "service.autoscaling.enabled=true", "--set", "service.pdb.enabled=true"])
require("replicas" not in only(scaled, "Deployment")["spec"], "HPA must control replicas without Helm overwriting them")
require(only(scaled, "HorizontalPodAutoscaler")["spec"]["scaleTargetRef"]["name"] == "order-service", "HPA target mismatch")
require(only(scaled, "PodDisruptionBudget")["spec"]["selector"]["matchLabels"]["app.kubernetes.io/name"] == "order-service", "PDB target mismatch")
exposed = render("api-gateway", overrides=["--set", "ingress.enabled=true", "--set-string", "ingress.host=shop.example.com",
                                         "--set-string", "ingress.tlsSecret=gateway-tls", "--set-string", "ingress.className=nginx",
                                         "--set-string", "ingress.controllerNamespace=ingress-nginx"])
ingress = only(exposed, "Ingress")["spec"]
require(ingress["rules"][0]["http"]["paths"][0]["backend"]["service"]["name"] == "api-gateway", "Ingress exposes wrong service")
require(ingress["tls"][0]["secretName"] == "gateway-tls", "Ingress TLS ignored")
run(command("api-gateway", overrides=["--set", "ingress.enabled=true"]), success=False)
run(command("order-service", overrides=["--set", "services.payment.enabled=true"]), success=False)
run(command("customer-service", overrides=["--set", "reports.enabled=true"]), success=False)
run([ROOT / "scripts/render-k8s.sh", "unknown", "dev", REGISTRY, TAG], success=False)
run([ROOT / "scripts/render-migrations.sh", "customer-service", "dev", REGISTRY, TAG], success=False)
print("All seven packaged charts passed 21 environment checks, release ownership, config rollout, migrations, reports, scaling, ingress and rejection checks.")
