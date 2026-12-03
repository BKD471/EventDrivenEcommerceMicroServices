#!/usr/bin/env python3
"""Render manifests offline and check deployment contracts. Does not contact Kubernetes."""
from pathlib import Path
import subprocess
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

migrations = list(yaml.safe_load_all(subprocess.check_output(
    ["kubectl", "kustomize", str(ROOT / "deploy/k8s/migrations")], text=True)))
require(len(migrations) == 3 and all(obj["kind"] == "Job" for obj in migrations), "Expected three migration Jobs")
print("Migrations: three separately rendered Jobs; no cluster contacted.")
