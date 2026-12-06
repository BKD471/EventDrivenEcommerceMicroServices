{{- define "ecommerce.v1.configmap" -}}
apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ .Values.service.name }}-config
  namespace: {{ .Release.Namespace }}
  labels:
    {{- include "ecommerce.v1.labels" (dict "name" .Values.service.name "root" .) | nindent 4 }}
data:{{- if not .Values.config }} {}{{- end }}
  {{- range $key, $value := .Values.config }}
  {{ $key }}: {{ $value | quote }}
  {{- end }}
{{- end -}}
