#!/usr/bin/env python3
"""Check runnable Boot archives after Maven package, without starting applications."""
from pathlib import Path
import zipfile

root = Path(__file__).resolve().parents[1]
modules = ("customer", "product", "order", "payment", "notification", "api-gateway", "config-server", "discovery")
for module in modules:
    jars = list((root / module / "target").glob("*.jar"))
    if len(jars) != 1:
        raise SystemExit(f"Expected exactly one application JAR for {module}, found {len(jars)}")
    with zipfile.ZipFile(jars[0]) as archive:
        names = archive.namelist()
        manifest = archive.read("META-INF/MANIFEST.MF").decode()
        if "Main-Class:" not in manifest or "Start-Class:" not in manifest or not any(n.startswith("BOOT-INF/classes/") for n in names):
            raise SystemExit(f"{module} is not an executable Spring Boot JAR")
        if not any("micrometer-registry-prometheus-" in n for n in names):
            raise SystemExit(f"{module} does not package the Prometheus registry")
        if module == "api-gateway" and not any("spring-boot-actuator-" in n for n in names):
            raise SystemExit("Gateway does not package Actuator")
common = list((root / "common/target").glob("common-*.jar"))
if len(common) != 1:
    raise SystemExit("Expected the common library JAR")
with zipfile.ZipFile(common[0]) as archive:
    if any(n.startswith("BOOT-INF/") for n in archive.namelist()):
        raise SystemExit("common must remain a normal dependency JAR")
print("Verified 8 executable application JARs with metrics and the common library JAR.")
