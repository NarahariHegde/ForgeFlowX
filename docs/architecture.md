# Architecture: how ForgeFlow X runs in production

This page is about the running system: which workloads there are, who talks to whom, over what, and how
each connection is secured. The [README](../README.md) covers what the product does. The Helm chart in
[`deploy/helm/forgeflow`](../deploy/helm/forgeflow) puts this design into practice.

## Workloads

| Workload | Kind | Owns | Talks to |
|---|---|---|---|
| `web` | nginx: browser app and edge gateway | nothing (stateless) | the six services' HTTP APIs |
| `asset-registry` | Java service | machines, criticality (DB `asset_registry`) | Kafka |
| `machine-health` | Java service | machine health, recommendations (DB `machine_health`) | Kafka |
| `maintenance` | Java service | work orders and their history (DB `maintenance`) | Kafka, `asset-registry` (HTTP) |
| `notification` | Java service | notifications, read state, delivery queue (DB `notification`) | Kafka, SMTP relay, chat webhooks |
| `reliability` | Java service | maintenance KPIs read model (DB `reliability`) | Kafka |
| `inventory` | Java service | spare parts, reservations, stock ledger (DB `inventory`) | Kafka |
| `scorer` | Python worker, exactly one | per-machine windows (in memory) | Kafka, model registry volume |
| `model-api` | Python HTTP API | nothing (reads the model registry) | model registry volume |
| `model-training` | CronJob, suspended | candidate models | model registry volume |

Every Java service has its own database and database user, and no service reads another's tables.
Data moves between services only as events, plus the one synchronous call shown below.

## Traffic

```mermaid
flowchart LR
    subgraph internet[Internet / plant network]
      browser[Browser]
      machines[Machines / gateways]
    end
    subgraph cluster[Kubernetes namespace forgeflow]
      ingress[Ingress controller<br/>TLS termination]
      web[web<br/>edge gateway]
      ar[asset-registry]
      mh[machine-health]
      mt[maintenance]
      nt[notification]
      rl[reliability]
      inv[inventory]
      scorer[scorer]
      api[model-api]
    end
    subgraph platform[Platform services]
      kafka[(Kafka<br/>SASL_SSL + ACLs)]
      pg[(PostgreSQL<br/>one DB per service)]
      idp[Identity provider<br/>OIDC]
      otel[OTel collector]
    end
    smtp[SMTP relay / chat webhooks]

    browser -- HTTPS --> ingress --> web
    browser -. OIDC code + PKCE .-> idp
    web -- /api/v1/* --> ar & mh & mt & nt & rl & inv
    mt -- HTTP + OAuth2 client credentials --> ar
    machines -- telemetry --> kafka
    kafka <--> scorer & ar & mh & mt & nt & rl & inv
    nt --> smtp
    ar & mh & mt & nt & rl & inv --> pg
    ar & mh & mt & nt & rl & inv -. JWKS .-> idp
    ar & mh & mt & nt & rl & inv -. OTLP traces .-> otel
```

### North-south: people to the platform

1. The browser connects to the **Ingress** over HTTPS only (HTTP is redirected to HTTPS). With
   `ingress.certManager.clusterIssuer` set, cert-manager requests and renews the certificate. A Gateway API
   `HTTPRoute` is available as an alternative (`gatewayApi.enabled`).
2. The Ingress forwards everything to **`web`**, the edge gateway. It serves the single-page app and routes each
   `/api/v1/<resource>` prefix to the service that owns it:

   | Path | Service |
   |---|---|
   | `/api/v1/machines`, `/api/v1/recommendations` | machine-health |
   | `/api/v1/assets` | asset-registry |
   | `/api/v1/work-orders` | maintenance |
   | `/api/v1/notifications` | notification |
   | `/api/v1/reliability` | reliability |
   | `/api/v1/parts`, `/api/v1/reservations` | inventory |

   Any other `/api/` path gets 404 and is never forwarded. The gateway rate-limits each client, caps request
   bodies, and sets a strict Content-Security-Policy and the other security headers.
3. **Identity.** The browser signs in at the identity provider with the authorization code flow and PKCE. It
   then sends the access token on every API call. The gateway does **not** decide access: every service checks
   the token's signature (keys from the provider's JWKS endpoint), issuer, expiry and realm roles on every
   request, so a request that gets past the gateway is still not trusted.

### East-west: service to service

**Events are the default.** A service changes its own database and writes the event to an **outbox table in the
same transaction**. A relay then publishes it to Kafka. An event is therefore never lost when Kafka is down,
and never sent for a change that rolled back. Consumers are idempotent (deduplication by event id or by
status guards), so redelivery is safe. A message that cannot be processed goes to `<topic>.dlq.v1` after
retries, so it does not block the partition.

| Topic | Producer | Consumers | Key |
|---|---|---|---|
| `forgeflow.telemetry.machine-readings.v1` | machines / simulator | scorer, machine-health | machine_id |
| `forgeflow.predictions.machine-anomaly.v1` | scorer | machine-health, asset-registry | machine_id |
| `forgeflow.maintenance.recommendations.v1` | machine-health | maintenance, notification, reliability | machine_id |
| `forgeflow.maintenance.work-orders.v1` | maintenance | notification, reliability, inventory | machine_id |
| `forgeflow.assets.machines.v1` | asset-registry | notification | machine_id |
| `forgeflow.inventory.parts.v1` | inventory | notification | part_number |

Keying by machine keeps every event about one machine in order. Events carry `event_id`, `schema_version`,
`event_type` and `occurred_at`. Consumers ignore fields they do not know (tolerant reader), so a producer can
add fields without a coordinated release.

**One synchronous call.** When maintenance opens a work order, it asks asset-registry for the machine's
criticality to set the priority. It authenticates with its own OAuth2 client (client credentials grant), so
asset-registry sees a service identity, not a user. If the call fails, the work order still opens with a
default priority, and the alert `AssetRegistryLookupsFailing` fires.

**Kafka security.** In production every client connects with `SASL_SSL`: TLS to the brokers (the CA comes from
`kafka.security.caSecret`) and SCRAM-SHA-512 as its **own Kafka user** `forgeflow-<workload>`. With
`kafka.strimzi.enabled`, the chart declares each topic (with its DLQ) as a `KafkaTopic` and each user as a
`KafkaUser`. Each user's ACLs come from the `kafka.produces` / `kafka.consumes` values of its workload, so it
may read only the topics it consumes, write only its own topics and the dead-letter topics of what it reads,
and use only its own consumer group. The Java services and the Python workers read the same variables:
`KAFKA_SECURITY_PROTOCOL`, `KAFKA_SASL_MECHANISM`, `KAFKA_SASL_USERNAME`, `KAFKA_SASL_PASSWORD`,
`KAFKA_SSL_CA_FILE`. Locally they default to `PLAINTEXT`.

### Network policy: deny by default

The chart starts every pod of the release with **no inbound and no outbound traffic**, then allows exactly:

| From | To | Port |
|---|---|---|
| ingress controller namespace | web | 8080 |
| web | each service | its HTTP port |
| maintenance | asset-registry | 8081 |
| monitoring namespace | services, model-api | metrics endpoint |
| services | Kafka, PostgreSQL, identity provider, trace collector | as configured in `networkPolicy.egress` |
| scorer | Kafka | as configured |
| notification | SMTP relay, webhook endpoints | listed per environment in `services.notification.egress` |
| every pod | cluster DNS | 53 |

Nothing in the cluster can call model-api unless its namespace is listed in `networkPolicy.modelApiClientNamespaces`.

### Workload identity and hardening

Each workload has its own ServiceAccount with no API token mounted, because none of them talks to the
Kubernetes API. Every container runs as a non-root user with a read-only root filesystem, no Linux
capabilities, no privilege escalation and the RuntimeDefault seccomp profile. Secrets (database passwords,
Kafka passwords, the OAuth2 client secret, SMTP credentials) are referenced from existing Kubernetes Secrets
and never stored in values.

## Reliability of the platform itself

- **Rollouts** never reduce capacity (`maxUnavailable: 0`). PodDisruptionBudgets keep services up during node
  drains, and replicas are spread across nodes. Services finish in-flight requests before they stop.
- **Probes**: liveness only checks that the process works; readiness also checks the database, so a pod without
  its database gets no traffic and is not restarted in a loop.
- **Scaling**: Java services can scale out with an HPA. The scorer is deliberately a single replica (`Recreate`),
  because its sliding windows are per process.
- **Scheduled work** in notification-service (reminders, delivery dispatch) is safe with several replicas. Rows
  are claimed with `FOR UPDATE SKIP LOCKED`, so each notification is delivered once.

## Observability

- **Metrics**: every service exposes Prometheus metrics. With the Prometheus Operator, the chart creates
  `ServiceMonitor`s and a `PrometheusRule` with the same alert rules as the local stack
  ([`files/alerts.yml`](../deploy/helm/forgeflow/files/alerts.yml)): service down, outbox backlog, server
  errors, consumer lag, failing asset lookups and failing notification deliveries.
- **Traces**: OTLP to a collector. The trace id is propagated through HTTP calls, and the gateway's request id
  is forwarded with each call.
- **Logs**: structured JSON (ECS) on stdout, for the cluster's log pipeline.

## Model lifecycle

The `model-training` CronJob is suspended by default. Started by hand
(`kubectl create job --from=cronjob/model-training ...`), it trains a **candidate**. Promotion is always a
person's decision, recorded with their name and reason. The scorer and model-api load the newly promoted
model on their own. The model registry is a volume. With pods on several nodes it needs `ReadWriteMany`
storage.
