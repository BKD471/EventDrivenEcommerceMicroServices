{{- define "ecommerce.v1.migration" -}}
{{- if .Values.migration.enabled }}
{{- $db := .Values.service.module }}
---
apiVersion: batch/v1
kind: Job
metadata:
  name: migrate-{{ $db }}
  namespace: {{ $.Release.Namespace | quote }}
  annotations:
    helm.sh/hook: pre-install,pre-upgrade
    helm.sh/hook-delete-policy: before-hook-creation
  labels: &labels
    app.kubernetes.io/part-of: ecommerce
    app.kubernetes.io/name: migrate-{{ $db }}
    app.kubernetes.io/component: migration
    app.kubernetes.io/instance: {{ $.Release.Name | quote }}
spec:
  backoffLimit: {{ $.Values.migration.backoffLimit }}
  activeDeadlineSeconds: {{ $.Values.migration.activeDeadlineSeconds }}
  template:
    metadata:
      labels: *labels
    spec:
      restartPolicy: Never
      automountServiceAccountToken: false
      {{- with $.Values.imagePullSecrets }}
      imagePullSecrets:
        {{- toYaml . | nindent 8 }}
      {{- end }}
      securityContext:
        runAsNonRoot: true
        runAsUser: 10001
        runAsGroup: 10001
        fsGroup: 10001
        seccompProfile:
          type: RuntimeDefault
      containers:
        - name: migrate
          image: {{ include "ecommerce.v1.migrationImage" $ | quote }}
          imagePullPolicy: {{ $.Values.migration.image.pullPolicy }}
          envFrom:
            - secretRef:
                name: {{ default $.Values.service.databaseSecret $.Values.migration.databaseSecret | quote }}
          env:
            - name: MIGRATION_SERVICE
              value: {{ $db | quote }}
            - name: DB_SSL_MODE
              value: {{ $.Values.config.DB_SSL_MODE | quote }}
            {{- if $.Values.database.caConfigMap }}
            - name: JAVA_TOOL_OPTIONS
              value: "-Duser.home=/var/run/db-tls"
            {{- end }}
          resources:
            {{- toYaml $.Values.migration.resources | nindent 12 }}
          securityContext:
            allowPrivilegeEscalation: false
            readOnlyRootFilesystem: true
            capabilities:
              drop: ['ALL']
          volumeMounts:
            - name: tmp
              mountPath: /tmp
            {{- if $.Values.database.caConfigMap }}
            - name: database-ca
              mountPath: /var/run/db-tls/.postgresql
              readOnly: true
            {{- end }}
      volumes:
        - name: tmp
          emptyDir:
            sizeLimit: 256Mi
        {{- with $.Values.database.caConfigMap }}
        - name: database-ca
          configMap:
            name: {{ . | quote }}
            items:
              - key: root.crt
                path: root.crt
        {{- end }}
{{- end }}
{{- end -}}
