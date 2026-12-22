{{- define "forgeflow.labels" -}}
app.kubernetes.io/part-of: forgeflow
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end }}

{{- define "forgeflow.selector" -}}
app.kubernetes.io/instance: {{ .root.Release.Name }}
app.kubernetes.io/name: {{ .name }}
{{- end }}

{{- define "forgeflow.image" -}}
{{- $registry := required "image.registry is required" .root.Values.image.registry -}}
{{ $registry }}/{{ .image }}:{{ .root.Values.image.tag | default .root.Chart.AppVersion }}
{{- end }}

{{- define "forgeflow.jwkSetUri" -}}
{{- $issuer := required "oidc.issuerUri is required" .Values.oidc.issuerUri -}}
{{ .Values.oidc.jwkSetUri | default (printf "%s/protocol/openid-connect/certs" $issuer) }}
{{- end }}

{{- define "forgeflow.tokenUri" -}}
{{ .Values.oidc.tokenUri | default (printf "%s/protocol/openid-connect/token" .Values.oidc.issuerUri) }}
{{- end }}

{{/* Origin (scheme://host[:port]) of the identity provider, for the Content-Security-Policy. */}}
{{- define "forgeflow.oidcOrigin" -}}
{{- $u := urlParse .Values.oidc.issuerUri -}}
{{ $u.scheme }}://{{ $u.host }}
{{- end }}

{{/* Every container: no root, no privilege escalation, no capabilities, read-only root filesystem. */}}
{{- define "forgeflow.containerSecurityContext" -}}
allowPrivilegeEscalation: false
readOnlyRootFilesystem: true
capabilities:
  drop: [ALL]
{{- end }}

{{/* The images declare a numeric non-root user, which the kubelet can verify. */}}
{{- define "forgeflow.podSecurityContext" -}}
runAsNonRoot: true
seccompProfile:
  type: RuntimeDefault
{{- end }}

{{- define "forgeflow.scheduling" -}}
{{- with .Values.imagePullSecrets }}
imagePullSecrets:
  {{- toYaml . | nindent 2 }}
{{- end }}
{{- with .Values.nodeSelector }}
nodeSelector:
  {{- toYaml . | nindent 2 }}
{{- end }}
{{- with .Values.tolerations }}
tolerations:
  {{- toYaml . | nindent 2 }}
{{- end }}
{{- end }}

{{/* Dead-letter topic of a topic: forgeflow.a.b.v1 -> forgeflow.a.b.dlq.v1 (same rule as DeadLetterTopics.java). */}}
{{- define "forgeflow.dlq" -}}
{{ regexReplaceAll "^(.*)\\.(v[0-9]+)$" . "${1}.dlq.${2}" }}
{{- end }}

{{/*
Kafka connection settings for one workload: bootstrap servers, protocol and, for SASL, the workload's own
user (named after the workload) and password. Both the Java services and the Python workers read these.
Call with (dict "root" $ "name" <workload> "kafka" <workload kafka values>).
*/}}
{{- define "forgeflow.kafkaEnv" -}}
{{- $sec := .root.Values.kafka.security }}
- name: KAFKA_BOOTSTRAP_SERVERS
  value: {{ required "kafka.bootstrapServers is required" .root.Values.kafka.bootstrapServers | quote }}
- name: KAFKA_SECURITY_PROTOCOL
  value: {{ $sec.protocol | quote }}
{{- if hasPrefix "SASL_" $sec.protocol }}
- name: KAFKA_SASL_MECHANISM
  value: {{ $sec.saslMechanism | quote }}
- name: KAFKA_SASL_USERNAME
  value: {{ printf "forgeflow-%s" .name | quote }}
- name: KAFKA_SASL_PASSWORD
  valueFrom:
    secretKeyRef: { name: {{ .kafka.passwordSecret.name }}, key: {{ .kafka.passwordSecret.key }} }
{{- end }}
{{- if and (hasSuffix "SSL" $sec.protocol) $sec.caSecret.name }}
- name: KAFKA_SSL_CA_FILE
  value: /etc/forgeflow/kafka-ca/ca.crt
{{- end }}
{{- end }}

{{- define "forgeflow.kafkaCaMount" -}}
{{- $sec := .Values.kafka.security }}
{{- if and (hasSuffix "SSL" $sec.protocol) $sec.caSecret.name }}
- { name: kafka-ca, mountPath: /etc/forgeflow/kafka-ca, readOnly: true }
{{- end }}
{{- end }}

{{- define "forgeflow.kafkaCaVolume" -}}
{{- $sec := .Values.kafka.security }}
{{- if and (hasSuffix "SSL" $sec.protocol) $sec.caSecret.name }}
- name: kafka-ca
  secret:
    secretName: {{ $sec.caSecret.name }}
    items: [{ key: {{ $sec.caSecret.key }}, path: ca.crt }]
{{- end }}
{{- end }}

{{/* One Kubernetes identity per workload. None of them talks to the Kubernetes API, so no token is mounted. */}}
{{- define "forgeflow.serviceAccount" -}}
apiVersion: v1
kind: ServiceAccount
metadata:
  name: forgeflow-{{ .name }}
  labels:
    {{- include "forgeflow.labels" .root | nindent 4 }}
    {{- include "forgeflow.selector" . | nindent 4 }}
automountServiceAccountToken: false
{{- end }}
