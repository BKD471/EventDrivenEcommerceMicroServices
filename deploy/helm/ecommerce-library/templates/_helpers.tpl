{{- define "ecommerce.v1.labels" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/part-of: ecommerce
app.kubernetes.io/instance: {{ .root.Release.Name }}
app.kubernetes.io/managed-by: {{ .root.Release.Service }}
{{- end -}}

{{- define "ecommerce.v1.image" -}}
{{- $tag := required "Set image.tag to the application release tag" .root.Values.image.tag | toString -}}
{{- if and (eq .root.Values.environment "production") (has $tag (list "dev" "latest" "release-required")) -}}
{{- fail "Set image.tag to a specific release tag for production" -}}
{{- end -}}
{{- printf "%s/%s:%s" (trimSuffix "/" .root.Values.image.registry) .module $tag -}}
{{- end -}}

{{- define "ecommerce.v1.environment" -}}
- name: SPRING_PROFILES_ACTIVE
  value: {{ ternary "native" "k8s" (eq .name "config-server") | quote }}
- name: EUREKA_CLIENT_ENABLED
  value: "false"
- name: MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED
  value: "true"
- name: MANAGEMENT_ENDPOINT_HEALTH_SHOW_DETAILS
  value: never
- name: MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE
  value: health,info,prometheus
- name: SERVER_SHUTDOWN
  value: graceful
- name: SPRING_LIFECYCLE_TIMEOUT_PER_SHUTDOWN_PHASE
  value: 30s
{{- if ne .name "config-server" }}
- name: CONFIG_SERVER_URL
  value: http://config-server:8888
- name: SPRING_CONFIG_IMPORT
  value: configserver:http://config-server:8888
{{- end }}
{{- if and (dig "enabled" false (.root.Values.reports | default dict)) (not .worker) (has .name (list "order-service" "payment-service")) }}
- name: {{ .service.module | upper }}_REPORT_BATCH_ENABLED
  value: "false"
{{- end }}
{{- range $key, $use := .service.sharedSecretKeys }}
- name: {{ $key }}
  valueFrom:
    secretKeyRef:
      name: {{ $.root.Values.secrets.shared }}
      key: {{ $key }}
      optional: {{ eq $use "optional" }}
{{- end }}
{{- end -}}

{{- define "ecommerce.v1.migrationImage" -}}
{{- $tag := default .Values.image.tag .Values.migration.image.tag | toString -}}
{{- if and (eq .Values.environment "production") (has $tag (list "dev" "latest" "release-required")) -}}
{{- fail "Set migration.image.tag to a specific release tag for production" -}}
{{- end -}}
{{- $registry := default .Values.image.registry .Values.migration.image.registry -}}
{{- printf "%s/migrations:%s" (trimSuffix "/" $registry) $tag -}}
{{- end -}}
