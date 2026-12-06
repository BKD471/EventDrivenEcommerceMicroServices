{{- define "ecommerce.v1.serviceaccount" -}}
{{- $name := .Values.service.name }}
{{- $service := .Values.service }}
---
apiVersion: v1
kind: ServiceAccount
metadata:
  name: {{ $name }}
  namespace: {{ $.Release.Namespace }}
  labels:
    {{- include "ecommerce.v1.labels" (dict "root" $ "name" $name) | nindent 4 }}
  {{- with $service.serviceAccountAnnotations }}
  annotations:
    {{- toYaml . | nindent 4 }}
  {{- end }}
automountServiceAccountToken: false
{{- end -}}
