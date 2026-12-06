{{- define "ecommerce.v1.deployment" -}}
{{- $name := .Values.service.name }}
{{- $service := .Values.service }}
{{- $context := dict "root" $ "name" $name "service" $service }}
---
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ $name }}
  namespace: {{ $.Release.Namespace }}
  labels:
    {{- include "ecommerce.v1.labels" $context | nindent 4 }}
spec:
  {{- if not $service.autoscaling.enabled }}
  replicas: {{ $service.replicaCount }}
  {{- end }}
  revisionHistoryLimit: 3
  progressDeadlineSeconds: 600
  minReadySeconds: 10
  strategy:
    type: RollingUpdate
    rollingUpdate: {maxUnavailable: 0, maxSurge: 1}
  selector:
    matchLabels:
      app.kubernetes.io/name: {{ $name }}
      app.kubernetes.io/instance: {{ $.Release.Name }}
  template:
    metadata:
      labels:
        {{- include "ecommerce.v1.labels" $context | nindent 8 }}
      annotations:
        checksum/config: {{ include "ecommerce.v1.configmap" $ | sha256sum }}
        prometheus.io/scrape: "true"
        prometheus.io/path: /actuator/prometheus
        prometheus.io/port: {{ $service.port | quote }}
    spec:
      serviceAccountName: {{ $name }}
      automountServiceAccountToken: false
      terminationGracePeriodSeconds: 90
      {{- with $.Values.imagePullSecrets }}
      imagePullSecrets: {{ toYaml . | nindent 8 }}
      {{- end }}
      {{- with $service.nodeSelector }}
      nodeSelector: {{ toYaml . | nindent 8 }}
      {{- end }}
      {{- with $service.affinity }}
      affinity: {{ toYaml . | nindent 8 }}
      {{- end }}
      {{- with $service.tolerations }}
      tolerations: {{ toYaml . | nindent 8 }}
      {{- end }}
      securityContext:
        runAsNonRoot: true
        runAsUser: 10001
        runAsGroup: 10001
        fsGroup: 10001
        seccompProfile: {type: RuntimeDefault}
      containers:
        - name: {{ $name }}
          image: {{ include "ecommerce.v1.image" (dict "root" $ "module" $service.module) | quote }}
          imagePullPolicy: {{ $.Values.image.pullPolicy }}
          ports:
            - name: http
              containerPort: {{ $service.port }}
          env:
          {{- if and $.Values.database.caConfigMap $service.databaseSecret }}
            - name: JDK_JAVA_OPTIONS
              value: "-Duser.home=/var/run/db-tls"
          {{- end }}
            {{- include "ecommerce.v1.environment" $context | nindent 12 }}
          envFrom:
            - configMapRef:
                name: {{ $name }}-config
            {{- with $service.databaseSecret }}
            - secretRef:
                name: {{ . }}
            {{- end }}
          resources: {{ toYaml $service.resources | nindent 12 }}
          securityContext:
            allowPrivilegeEscalation: false
            readOnlyRootFilesystem: true
            capabilities: {drop: ["ALL"]}
          startupProbe:
            httpGet: {path: /actuator/health/liveness, port: http}
            periodSeconds: 5
            failureThreshold: 60
            timeoutSeconds: 2
          livenessProbe:
            httpGet: {path: /actuator/health/liveness, port: http}
            periodSeconds: 10
            failureThreshold: 3
            timeoutSeconds: 2
          readinessProbe:
            httpGet: {path: /actuator/health/readiness, port: http}
            periodSeconds: 5
            failureThreshold: 3
            timeoutSeconds: 2
          volumeMounts:
          {{- if and $.Values.database.caConfigMap $service.databaseSecret }}
            - name: database-ca
              mountPath: /var/run/db-tls/.postgresql
              readOnly: true
          {{- end }}
            - name: tmp
              mountPath: /tmp
      volumes:
      {{- if and $.Values.database.caConfigMap $service.databaseSecret }}
        - name: database-ca
          configMap:
            name: {{ $.Values.database.caConfigMap | quote }}
            items: [{key: root.crt, path: root.crt}]
      {{- end }}
        - name: tmp
          emptyDir: {sizeLimit: 1Gi}
{{- end -}}
