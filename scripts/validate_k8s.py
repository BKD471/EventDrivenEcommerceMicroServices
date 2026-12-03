#!/usr/bin/env python3
"""Render manifests offline and check deployment contracts. Does not contact Kubernetes."""
from pathlib import Path
import subprocess
import tempfile
import yaml

ROOT = Path(__file__).resolve().parents[1]
EXPECTED = {"customer-service", "product-service", "order-service", "payment-service",
            "notification-service", "api-gateway", "config-server"}

def require(condition, message):
    if not condition:
        raise SystemExit(message)

for environment in ("dev", "production"):
    rendered = subprocess.check_output(
        [str(ROOT / "scripts/render-k8s.sh"), environment, "example.invalid/ecommerce", "validation-123"], text=True)
    objects = [obj for obj in yaml.safe_load_all(rendered) if obj]
    for obj in objects:
        require(set(obj["metadata"]) <= {"name", "namespace", "labels", "annotations"}, "Unknown resource metadata field")
    deployments = {obj["metadata"]["name"]: obj for obj in objects if obj["kind"] == "Deployment"}
    services = {obj["metadata"]["name"]: obj for obj in objects if obj["kind"] == "Service"}
    accounts = {obj["metadata"]["name"] for obj in objects if obj["kind"] == "ServiceAccount"}
    require(set(deployments) == EXPECTED, f"{environment}: missing/extra deployment")
    require(set(services) == EXPECTED, f"{environment}: missing/extra service")
    require(not any(obj["kind"] in ("Secret", "Ingress") for obj in objects), "Secrets/ingress must be provisioned explicitly")
    for name, deployment in deployments.items():
        pod = deployment["spec"]["template"]["spec"]
        require(pod["serviceAccountName"] in accounts, f"{name}: missing service account")
        require(pod["securityContext"]["runAsNonRoot"], f"{name}: must run non-root")
        require(pod["terminationGracePeriodSeconds"] >= 60, f"{name}: insufficient shutdown grace")
        require(deployment["spec"]["replicas"] == 1, f"{name}: validate correctness before scaling defaults")
        container = pod["containers"][0]
        require(container["image"].startswith("example.invalid/ecommerce/") and container["image"].endswith(":validation-123"),
                f"{name}: image substitution failed")
        require(container["securityContext"]["readOnlyRootFilesystem"], f"{name}: writable root filesystem")
        for probe in ("startupProbe", "readinessProbe", "livenessProbe"):
            require(probe in container, f"{name}: missing {probe}")
        require("requests" in container["resources"] and "limits" in container["resources"], f"{name}: missing resources")
        require(services[name]["spec"]["type"] == "ClusterIP", f"{name}: unexpected public service")
        require(services[name]["spec"]["selector"].items() <= deployment["spec"]["template"]["metadata"]["labels"].items(),
                f"{name}: service selector does not match pods")
        env = {item["name"]: item.get("value") for item in container.get("env", [])}
        if name != "config-server":
            require(env["SPRING_PROFILES_ACTIVE"] == "k8s", f"{name}: wrong profile")
            require(env["SPRING_CONFIG_IMPORT"] == "configserver:http://config-server:8888", f"{name}: wrong Config Server")
        require(not env.get("AWS_ACCESS_KEY_ID"), f"{name}: permanent AWS credentials in manifest")
    print(f"{environment}: validated {len(objects)} resources, seven private application deployments")

    reports = {obj["metadata"]["name"]: obj["spec"] for obj in objects if obj["kind"] == "CronJob"}
    require(set(reports) == {"order-daily-report", "payment-daily-report"}, "Missing report schedules")
    for module in ("order", "payment"):
        schedule = reports[f"{module}-daily-report"]
        job = schedule["jobTemplate"]["spec"]
        worker = job["template"]["spec"]
        api_env = {e["name"]: e.get("value") for e in deployments[f"{module}-service"]["spec"]["template"]["spec"]["containers"][0]["env"]}
        require(api_env.get(f"{module.upper()}_REPORT_BATCH_ENABLED") == "false", "Embedded and external schedules overlap")
        require(schedule["concurrencyPolicy"] == "Forbid" and schedule["timeZone"] == "Etc/UTC", "Invalid schedule policy")
        require(worker["restartPolicy"] == "Never" and job["backoffLimit"] == 0, "Unexpected worker retry")
        require(worker["containers"][0]["args"] == ["--daily-report"], "Wrong report entrypoint")

    migrations = list(yaml.safe_load_all(subprocess.check_output(
        [str(ROOT / "scripts/render-migrations.sh"), environment, "example.invalid/ecommerce", "validation-123"], text=True)))
    require({j["metadata"]["name"] for j in migrations} == {"migrate-order", "migrate-payment", "migrate-product"}, "Expected three schema migrations")
    for job in migrations:
        require(job["kind"] == "Job" and job["metadata"]["annotations"]["helm.sh/hook"] == "pre-install,pre-upgrade",
                "Migrations must finish before installation or upgrade")
        require(job["spec"]["template"]["spec"]["containers"][0]["image"] == "example.invalid/ecommerce/migrations:validation-123", "Wrong migration image")

with tempfile.TemporaryDirectory() as output:
    for chart in (ROOT / "deploy/helm").iterdir():
        if not chart.is_dir():
            continue
        subprocess.run(["helm", "lint", "--strict", str(chart)], check=True)
        subprocess.run(["helm", "lint", "--strict", str(chart), "-f", str(chart / "values-production.yaml"),
                        "--set-string", "image.tag=validation-123"], check=True)
        subprocess.run(["helm", "package", str(chart), "--destination", output], check=True)
print("Both Helm charts passed lint, packaging and deployment contract checks.")
