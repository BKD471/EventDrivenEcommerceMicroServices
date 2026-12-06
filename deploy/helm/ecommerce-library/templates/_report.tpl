{{- define "ecommerce.v1.report" -}}
{{- if .Values.reports.enabled }}
{{- $service := .Values.service }}
{{- $name := $service.name }}
{{- $module := $service.module }}
{{- $report := .Values.reports }}
---
apiVersion: batch/v1
kind: CronJob
metadata:
  name: {{ $module }}-daily-report
  namespace: {{ $.Release.Namespace }}
  labels:
    app.kubernetes.io/instance: {{ $.Release.Name }}
    app.kubernetes.io/part-of: ecommerce
spec:
  schedule: {{ $report.schedule | quote }}
  timeZone: Etc/UTC
  concurrencyPolicy: Forbid
  suspend: {{ $.Values.reports.suspend }}
  startingDeadlineSeconds: 1800
  successfulJobsHistoryLimit: 2
  failedJobsHistoryLimit: 3
  jobTemplate:
    spec:
      backoffLimit: 0
      activeDeadlineSeconds: 3600
      template:
        metadata:
          labels:
            app.kubernetes.io/name: {{ $module }}-daily-report
            app.kubernetes.io/instance: {{ $.Release.Name }}
            app.kubernetes.io/part-of: ecommerce
        spec:
          restartPolicy: Never
          serviceAccountName: {{ $name }}
          automountServiceAccountToken: false
          terminationGracePeriodSeconds: 90
          securityContext:
            runAsNonRoot: true
            runAsUser: 10001
            runAsGroup: 10001
            fsGroup: 10001
            seccompProfile: {type: RuntimeDefault}
          {{- with $.Values.imagePullSecrets }}
          imagePullSecrets: {{ toYaml . | nindent 12 }}
          {{- end }}
          {{- with $service.nodeSelector }}
          nodeSelector: {{ toYaml . | nindent 12 }}
          {{- end }}
          {{- with $service.tolerations }}
          tolerations: {{ toYaml . | nindent 12 }}
          {{- end }}
          {{- with $service.affinity }}
          affinity: {{ toYaml . | nindent 12 }}
          {{- end }}
          containers:
            - name: report
              image: {{ include "ecommerce.v1.image" (dict "root" $ "module" $service.module) | quote }}
              imagePullPolicy: {{ $.Values.image.pullPolicy }}
              args: ["--daily-report"]
              env:
              {{- if and $.Values.database.caConfigMap $service.databaseSecret }}
                - name: JDK_JAVA_OPTIONS
                  value: "-Duser.home=/var/run/db-tls"
              {{- end }}
                - {name: TZ, value: UTC}
              envFrom:
                - configMapRef: {name: {{ $name }}-config}
                - secretRef: {name: {{ $service.databaseSecret | quote }}}
              resources: {{ toYaml $service.resources | nindent 16 }}
              securityContext:
                allowPrivilegeEscalation: false
                readOnlyRootFilesystem: true
                capabilities: {drop: ["ALL"]}
              volumeMounts:
              {{- if and $.Values.database.caConfigMap $service.databaseSecret }}
                - name: database-ca
                  mountPath: /var/run/db-tls/.postgresql
                  readOnly: true
              {{- end }}
                - {name: tmp, mountPath: /tmp}
          volumes:
          {{- if and $.Values.database.caConfigMap $service.databaseSecret }}
            - name: database-ca
              configMap:
                name: {{ $.Values.database.caConfigMap | quote }}
                items: [{key: root.crt, path: root.crt}]
          {{- end }}
            - name: tmp
              emptyDir: {sizeLimit: 1Gi}
{{- end }}
{{- end -}}
