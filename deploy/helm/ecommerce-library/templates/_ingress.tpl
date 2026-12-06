{{- define "ecommerce.v1.ingress" -}}
{{- if .Values.ingress.enabled }}
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: {{ .Values.service.name }}
  namespace: {{ .Release.Namespace }}
  labels:
    {{- include "ecommerce.v1.labels" (dict "root" . "name" .Values.service.name) | nindent 4 }}
  {{- with .Values.ingress.annotations }}
  annotations: {{ toYaml . | nindent 4 }}
  {{- end }}
spec:
  ingressClassName: {{ required "Set ingress.className" .Values.ingress.className | quote }}
  tls:
    - hosts:
        - {{ required "Set ingress.host" .Values.ingress.host | quote }}
      secretName: {{ required "Set ingress.tlsSecret" .Values.ingress.tlsSecret | quote }}
  rules:
    - host: {{ .Values.ingress.host | quote }}
      http:
        paths:
          - path: /api/v1
            pathType: Prefix
            backend:
              service:
                name: api-gateway
                port:
                  name: http
---
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata:
  name: {{ .Values.service.name }}-from-ingress-controller
  namespace: {{ .Release.Namespace }}
  labels:
    {{- include "ecommerce.v1.labels" (dict "root" . "name" .Values.service.name) | nindent 4 }}
spec:
  podSelector:
    matchLabels:
      app.kubernetes.io/name: api-gateway
      app.kubernetes.io/instance: {{ .Release.Name }}
  policyTypes: [Ingress]
  ingress:
    - from:
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: {{ required "Set ingress.controllerNamespace" .Values.ingress.controllerNamespace | quote }}
      ports:
        - protocol: TCP
          port: {{ .Values.service.port }}
{{- end }}
{{- end -}}
