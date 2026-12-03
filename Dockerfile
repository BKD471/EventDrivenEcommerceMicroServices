# syntax=docker/dockerfile:1
# Supply digest-pinned BASE_* values in release builds.
ARG BASE_BUILD_IMAGE=maven:3.9.11-eclipse-temurin-21
ARG BASE_RUNTIME_IMAGE=eclipse-temurin:21-jre-jammy
FROM ${BASE_BUILD_IMAGE} AS build
WORKDIR /workspace
COPY . .
ARG MODULE
RUN --mount=type=cache,target=/root/.m2 case "$MODULE" in customer|product|order|payment|notification|api-gateway|config-server|discovery) ;; *) exit 2 ;; esac \
    && mvn -B -ntp -pl "$MODULE" -am -Dmaven.test.skip=true package \
    && mkdir /output \
    && cp "$MODULE"/target/*.jar /output/app.jar \
    && jar tf /output/app.jar | grep -q '^BOOT-INF/'

FROM ${BASE_RUNTIME_IMAGE} AS runtime
# JasperReports needs fonts when producing invoices. No shell is used as PID 1.
RUN apt-get update \
    && apt-get install --no-install-recommends -y fontconfig fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 ecommerce \
    && useradd --uid 10001 --gid 10001 --no-create-home --home-dir /tmp ecommerce
WORKDIR /app
COPY --from=build --chown=10001:10001 /output/app.jar /app/app.jar
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70.0 -Djava.awt.headless=true -Djava.io.tmpdir=/tmp"
STOPSIGNAL SIGTERM
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
