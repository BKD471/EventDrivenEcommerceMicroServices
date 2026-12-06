{{- define "ecommerce.v1.networkpolicy" -}}
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata:
  name: {{ .Values.service.name }}-ingress
  namespace: {{ .Release.Namespace }}
  labels:
    {{- include "ecommerce.v1.labels" (dict "root" . "name" .Values.service.name) | nindent 4 }}
spec:
  podSelector:
    matchLabels:
      app.kubernetes.io/name: {{ .Values.service.name }}
      app.kubernetes.io/instance: {{ .Release.Name }}
  policyTypes: [Ingress]
  ingress:
    - from:
        - podSelector:
            matchLabels:
              app.kubernetes.io/part-of: ecommerce
    - from:
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: {{ .Values.monitoringNamespace | quote }}
      ports:
        - protocol: TCP
          port: {{ .Values.service.port }}
{{- end -}}
