# Kept on the application's Flyway 9 line. Override with a reviewed, pinned compatible image.
ARG FLYWAY_IMAGE=flyway/flyway:9.22.3
FROM ${FLYWAY_IMAGE}
USER root
COPY deploy/k8s/migrations/sql /flyway/sql
COPY deploy/k8s/migrations/migrate.sh /flyway/migrate.sh
RUN chmod 0555 /flyway/migrate.sh
USER 10001:10001
ENTRYPOINT ["/flyway/migrate.sh"]
