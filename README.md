# ForgeFlow X

[![ci](https://github.com/NarahariHegde/ForgeFlowX/actions/workflows/ci.yml/badge.svg)](https://github.com/NarahariHegde/ForgeFlowX/actions/workflows/ci.yml)
[![security](https://github.com/NarahariHegde/ForgeFlowX/actions/workflows/security.yml/badge.svg)](https://github.com/NarahariHegde/ForgeFlowX/actions/workflows/security.yml)
![Java 25](https://img.shields.io/badge/Java-25-orange)
![Spring Boot 4.2](https://img.shields.io/badge/Spring_Boot-4.2-6db33f)
![React 19](https://img.shields.io/badge/React-19-61dafb)
![Python 3.12](https://img.shields.io/badge/Python-3.12-3776ab)

**Predictive maintenance from machine telemetry to finished, human-approved work.**
An anomaly model watches every machine. When a pattern lasts, it opens a recommendation; a maintenance planner
decides, the work order is prioritised by the machine's criticality, gets its spare parts set aside, is scheduled,
and is carried out by a technician. The right people are notified at each step, and the reports show how fast
the loop runs. Every step is recorded with who did it and when.

![Overview: the maintenance flow with live counts, work waiting for your role, fleet health and recent activity](docs/images/overview.png)

<table>
<tr>
<td width="50%"><img src="docs/images/case.png" alt="A case: step tracker, next step with the actions your role allows, evidence and work order"></td>
<td width="50%"><img src="docs/images/machine.png" alt="A machine: anomaly score over time against its threshold, open case and asset record"></td>
</tr>
<tr>
<td>Each case shows its five steps, what happens next and who does it</td>
<td>Each machine shows how its anomaly score got there</td>
</tr>
</table>

## Contents

- [How it works](#how-it-works) (and [how it runs in production](docs/architecture.md))
- [Run it](#run-it)
- [The web application](#the-web-application)
- [Tests](#tests)
- [CI/CD](#cicd)
- [Deploying to Kubernetes](#deploying-to-kubernetes)
- [How the services are built](#how-the-services-are-built)
- [Known limits](#known-limits)

## How it works

```mermaid
flowchart LR
    sim[Simulator / machines] -- telemetry --> scorer[Stream scorer<br/>Python]
    reg[(Model registry<br/>train, then a person promotes)] --> scorer
    scorer -- predictions --> mh[machine-health<br/>health + recommendations]
    scorer -- predictions --> ar[asset-registry<br/>machines + criticality]
    mh -- approved recommendations --> mt[maintenance<br/>work orders + history]
    mt -- criticality lookup<br/>HTTP + OAuth2 --> ar
    mt -- work orders --> inv[inventory<br/>spare parts + reservations]
    mh & mt & ar & inv -- events --> nt[notification<br/>in-app, e-mail, webhooks]
    mh & mt -- events --> rl[reliability<br/>maintenance KPIs]
    web[Web app + edge gateway] --> mh & ar & mt & nt & rl & inv
    kc[Keycloak] -. tokens .- web
```

Arrows between services are Kafka topics; the one synchronous call is maintenance → asset-registry.
People use the web application; it and every API call go through one edge gateway.
[docs/architecture.md](docs/architecture.md) shows how this runs in production: ingress and TLS, Kafka over
SASL_SSL with one user and ACLs per service, deny-by-default network policies, workload identities and monitoring.

| Who | Does |
|---|---|
| Maintenance planner | Approves or rejects recommendations, schedules and cancels work |
| Technician | Starts and completes scheduled work |
| Asset administrator | Confirms discovered machines and sets their criticality |
| Storekeeper | Adds spare parts, receives deliveries, records stock counts |
| Viewer | Follows everything, changes nothing |

| Part | Path | Responsibility |
|---|---|---|
| Intelligence plane (Python) | `intelligence/` | Telemetry quality rules, window features, anomaly detectors, training and evaluation, model registry, scoring API, stream scorer, fleet simulator |
| Platform chassis (Java library) | `services/platform-chassis/` | What every service must do the same way: security, error contract, transactional outbox, Kafka failure policy, defaults |
| asset-registry-service | `services/asset-registry-service/` | System of record for machines. Discovers machines from the stream; an administrator confirms them and sets criticality |
| machine-health-service | `services/machine-health-service/` | Predictions → machine health. Opens a recommendation when an alarm starts; a planner approves or rejects it |
| maintenance-service | `services/maintenance-service/` | Approved recommendation → work order, prioritised by asset criticality, tracked to completion |
| notification-service | `services/notification-service/` | Decides who must hear about what (decision needed, work scheduled, overdue, low stock, new machine) and delivers it in the app, by e-mail and to chat webhooks, with retries |
| reliability-service | `services/reliability-service/` | Maintenance KPIs from the event stream: time to decision, time to repair, alarm to fixed, on-time rate, per machine and per technician |
| inventory-service | `services/inventory-service/` | Spare parts store: stock, reservations against work orders (used on completion, returned on cancellation), a stock ledger, low-stock events |
| Web application + edge gateway | `web/` | React/TypeScript app for planners, technicians and asset administrators, served by nginx, which also routes, rate-limits and sets security headers for the API |
| Deployment | `deploy/helm/forgeflow/`, `docker-compose.yml`, `.github/workflows/` | Helm chart for Kubernetes, the local stack, and the CI/CD and security pipelines |
| Observability | `deploy/observability/`, `deploy/helm/forgeflow/files/alerts.yml` | Prometheus scrape config, alert rules (shared with the chart), Grafana dashboard, Jaeger for traces |

Java services: Java 25, Spring Boot 4.2, PostgreSQL, Kafka, Keycloak (OAuth2 / JWT). Web: React 19, TypeScript, Vite,
Tailwind CSS 4, TanStack Query, Radix primitives.

## Run it

```sh
docker compose up -d --build --wait

# Train. This registers a candidate and prints the evaluation report; it does not deploy anything.
docker compose run --rm intel train
# A person promotes it (or not). The scorer and the model API pick the new model up on their own.
docker compose run --rm intel promote --approver <you> --reason "gates passed, report reviewed"

# Replays a fleet, then drives the whole flow through the APIs with the right and the wrong roles.
scripts/e2e-smoke.sh
```

Then open http://localhost:3000 and sign in as `planner`, `tech`, `admin`, `store` or `viewer` (password `<name>-local`).
What each of them can do differs: only planners approve and schedule, technicians carry work orders out,
administrators edit assets, storekeepers keep the parts store, and viewers read. E-mail notifications are caught
by Mailpit at http://localhost:8025.

### The web application

Every alarm becomes one **case** that moves through five steps: *detected → approved → scheduled → started →
completed* (or stops at *rejected* / *cancelled*). The app is built around making that visible:

| Screen | What it answers |
|---|---|
| Overview (`/`) | How much work is at each step right now, what is waiting for *your* role, which machines are closest to trouble, and what happened last |
| Maintenance (`/maintenance`) | All cases as a board (one column per step) or a list; filter by text, "assigned to me", closed cases |
| Case drawer (`?case=<id>` on any page) | The step tracker with who did each step and when, what happens next and who does it, the evidence (score, sensors that deviate), the work order, and the full activity timeline. The actions your roles allow are right there |
| Machines (`/machines`, `/machines/<id>`) | Health of every machine; per machine the anomaly score over time against its threshold (with a table view), what deviates from normal, its asset record, and its whole maintenance history |
| Assets (`/assets`) | The register; unconfirmed machines first, and what each criticality means for work priority |
| Spare parts (`/parts`) | Stock against reorder points, receiving and stock counts, every movement with who made it. In a case, planners and technicians set parts aside for the work order |
| Reports (`/reports`) | Alarms, time to decision, time to repair, alarm to fixed and on-time rate for 7, 30 or 90 days; alarms against repairs per day; machines with the most alarms; technicians' load |
| Notifications (bell in the header) | What reached you, by role or by name: decisions to take, work to schedule, work assigned to you, overdue work, low stock, new machines. Each one opens its case or page |

Everything refreshes by itself every 15 seconds (the status dot in the header shows when data last arrived; click it
to refresh now). `Ctrl K` / `⌘ K` opens a command palette for pages, machines and open cases. Light and dark themes
follow the system unless chosen in the user menu. Links to a case or a filtered view can be shared.

The same from the command line:

```sh
TOKEN=$(curl -s localhost:8088/realms/forgeflow/protocol/openid-connect/token \
        -d grant_type=password -d client_id=forgeflow-cli -d username=planner -d password=planner-local \
        | python -c "import json,sys; print(json.load(sys.stdin)['access_token'])")
curl -H "authorization: Bearer $TOKEN" "localhost:8080/api/v1/recommendations?status=PENDING_APPROVAL"
curl -H "authorization: Bearer $TOKEN" -X POST localhost:8080/api/v1/recommendations/<id>/approve \
     -H 'content-type: application/json' -d '{"note": "schedule for Friday"}'
curl -H "authorization: Bearer $TOKEN" localhost:8082/api/v1/work-orders
```

Read endpoints beyond the basic lists, used by the web application:

| Endpoint | Returns |
|---|---|
| `GET :8082/api/v1/work-orders?status=OPEN,SCHEDULED&machine_id=…&recommendation_id=…&sort=PRIORITY\|RECENT` | Work orders, filtered and sorted |
| `GET :8082/api/v1/work-orders/{id}/history` | Every step of a work order, oldest first: opened, (re)scheduled, started, completed or cancelled, with actor and time |
| `GET :8082/api/v1/work-orders/summary` | Count per status, active count per priority, number overdue |
| `GET :8080/api/v1/recommendations?machine_id=…` | One machine's recommendations |
| `GET :8080/api/v1/recommendations/summary` | Count per status and since when the oldest decision has been waiting |
| `GET :8080/api/v1/machines/{id}/predictions?limit=336` | A machine's anomaly scores per window, oldest first (kept 30 days, `machine-health.prediction-history-retention`) |
| `GET :8083/api/v1/notifications?unread_only=true`, `…/unread-count`, `POST …/{id}/read`, `POST …/read-all` | The signed-in person's notifications and read state |
| `GET :8083/api/v1/notifications/deliveries` | E-mail and webhook deliveries with attempts and last error (planners, asset administrators) |
| `GET :8084/api/v1/reliability/{summary,trend,machines,technicians}?days=30` | Maintenance KPIs for the last `days` UTC days |
| `GET :8085/api/v1/parts?q=…&low_stock=true`, `POST …/parts`, `POST …/{pn}/receipts`, `POST …/{pn}/adjustments`, `GET …/{pn}/movements` | Spare parts, receiving, stock counts and the ledger |
| `GET/POST :8085/api/v1/reservations?work_order_id=…`, `DELETE …/{id}` | Parts set aside for a work order; refused when the store does not have enough |

| | URL |
|---|---|
| Web application (through the gateway) | http://localhost:3000 |
| Grafana (`admin` / `forgeflow-local-admin`) | http://localhost:3001 |
| Prometheus | http://localhost:9090 |
| Jaeger (traces) | http://localhost:16686 |
| machine-health | http://localhost:8080 |
| asset-registry | http://localhost:8081 |
| maintenance | http://localhost:8082 |
| notification | http://localhost:8083 |
| reliability | http://localhost:8084 |
| inventory | http://localhost:8085 |
| Mailpit (caught e-mail) | http://localhost:8025 |
| model API | http://localhost:8000 |
| Keycloak | http://localhost:8088 |
| PostgreSQL | localhost:55432 |

Each Java service serves its OpenAPI description at `/v3/api-docs`, probes at `/actuator/health/{liveness,readiness}`
and Prometheus metrics at `/actuator/prometheus`.

## Tests

```sh
docker build --target test intelligence      # Python: the build fails when a test fails
cd services && mvn verify                    # Java: unit tests + integration tests against a real PostgreSQL (needs Docker)
cd services && mvn test                      # Java unit tests only, no Docker
cd web && npm ci && npm run typecheck && npm test && npm run build
scripts/e2e-smoke.sh                         # the whole stack, through the real APIs and the gateway
```

## CI/CD

| Workflow | Runs on | What it does |
|---|---|---|
| [`ci.yml`](.github/workflows/ci.yml) | pull requests, `main`, tags `v*.*.*` | Python, Java (unit + integration with Testcontainers) and web tests; Helm lint and Kubernetes schema check; the full stack with a trained model and `scripts/e2e-smoke.sh`. On `main` and tags: images to GHCR with SBOM, build provenance and a vulnerability scan. On tags: a GitHub release |
| [`security.yml`](.github/workflows/security.yml) | pull requests, `main`, weekly | CodeQL for Java, TypeScript, Python and the workflows; dependency review on pull requests; secret scanning |
| [`deploy.yml`](.github/workflows/deploy.yml) | started by hand | Helm upgrade of a chosen version to `staging` or `production`, after approval by the environment's reviewers; rolls back on its own if the release does not become ready |
| [`dependabot.yml`](.github/dependabot.yml) | weekly | Grouped update PRs for Maven, npm, pip, Docker base images and actions |

Images are tagged with the full commit SHA, and releases also with `X.Y.Z` and `X.Y`.
To release: `git tag v1.0.0 && git push origin v1.0.0`, then run *deploy* with that version.

One-time repository setup: protect `main` (require the `ci` checks), and create the `staging` and `production`
environments with required reviewers and the secrets `KUBE_CONFIG` and `HELM_VALUES` (see the top of `deploy.yml`).

## Deploying to Kubernetes

```sh
helm upgrade --install forgeflow deploy/helm/forgeflow -n forgeflow --create-namespace \
     -f your-values.yaml --set image.tag=<commit sha>
```

`deploy/helm/forgeflow/ci/example-values.yaml` shows every value an environment must supply. The chart installs
the application only: Kafka, PostgreSQL and the identity provider are expected to exist, and passwords are read
from Secrets you create, never from values. What it sets up:

- **Ingress** with TLS only (optionally a cert-manager certificate) or a Gateway API `HTTPRoute`, in front of the edge gateway
- **Kafka over SASL_SSL**, with one user per workload. With Strimzi, it also declares the topics, dead-letter topics, and users with least-privilege ACLs
- **Deny-by-default NetworkPolicies** that allow only the connections each workload needs, and a ServiceAccount per workload with no API token
- Non-root, read-only containers with probes, disruption budgets, spread across nodes, and optional autoscaling
- Optional `ServiceMonitor`s and a `PrometheusRule` for the Prometheus Operator
- A suspended **model training** CronJob. Training only registers a candidate; promotion stays a person's decision

See [docs/architecture.md](docs/architecture.md) for how the pieces talk to each other.

From GitHub, the [`deploy`](.github/workflows/deploy.yml) workflow does the same for a published version, after
the environment's reviewers approve it (see [CI/CD](#cicd)).

## How the services are built

Every service has the same shape (hexagonal / ports and adapters):

```
domain/        immutable records and the business rules; no framework imports
application/   use cases and transaction boundaries; port/ holds the interfaces it needs from the outside
adapter/       web (REST), kafka (listeners, outbox publisher), persistence (SQL), HTTP clients
```

| Concern | How it is solved | Where |
|---|---|---|
| State change and event must not diverge | Transactional outbox: the event is written in the same database transaction and relayed to Kafka afterwards, in order, at least once | `platform-chassis/.../outbox` |
| Messages are redelivered | Idempotent consumers: a per-machine row lock plus "newer than what I have" for predictions; a unique key on the recommendation for work orders | `MachineHealthService`, `V1__maintenance.sql` |
| Two people edit the same thing | Optimistic locking with a version column; the loser gets HTTP 409 | `Jdbc*Repository.update` |
| Business invariants | Enforced twice: in the domain object and as a database constraint (one pending recommendation per machine, one work order per recommendation) | `V1__*.sql` |
| Workflow rules | State machine over a sealed command type, so every command must be handled | `maintenance/domain/WorkOrder.java` |
| Who did it | Taken from the JWT, never from the request body; role checks with `@PreAuthorize` | `platform-chassis/.../security`, controllers |
| What happened to a work order | An append-only activity table, written in the same transaction as each state change | `WorkOrderActivity`, `V2__work_order_activity.sql` |
| Poison messages | Retry with backoff, then the record goes to `<topic>.dlq.<version>`; malformed input skips the retries | `platform-chassis/.../kafka` |
| A dependency is down | maintenance → asset-registry has timeouts and retries, and degrades to a default priority instead of failing | `maintenance/adapter/assetregistry` |
| Data ownership | One database and one credential per service; services share events, not tables or classes | `deploy/postgres/init-databases.sh` |
| Stock is never oversold | Reservations lock the part row; a database check keeps reserved ≤ on hand; every change is a ledger entry | `inventory-service` |
| Notifications reach people once | A unique key per notification makes redelivered events harmless; deliveries are claimed with `SKIP LOCKED` and retried with backoff | `notification-service` |
| KPIs from events in any order | Case facts merge milestones order-independently and keep the earliest time; processed event ids are remembered | `reliability-service` |
| Errors | One format everywhere: RFC 9457 problem details | `PlatformExceptionHandler` |
| Schema | Versioned Flyway migrations, applied at start-up | `src/main/resources/db/migration` |
| Operability | Probes, Prometheus metrics (including outbox backlog), alert rules, distributed traces (OpenTelemetry), structured JSON logs, graceful shutdown, virtual threads, non-root layered images | chassis defaults, `services/Dockerfile`, `deploy/observability` |
| Single entry point | The gateway routes by path, limits requests per client, and sets a Content-Security-Policy; the services still verify every token themselves | `web/nginx/default.conf.template` |
| Browser sign-in | Authorization code flow with PKCE against Keycloak; tokens are kept for the tab only; the UI hides what a role may not do, and the services enforce it | `web/src/main.tsx`, `web/src/auth.ts` |
| Web app under a strict CSP | No inline styles or scripts, no `data:` URIs (fonts are files), dialogs are native `<dialog>` elements; pages load as separate chunks | `web/vite.config.ts`, `web/src/ui` |
| One workflow model in the UI | Recommendations and work orders are joined into cases; steps, timeline, next step and allowed actions all come from one tested module that mirrors the services' rules | `web/src/lib/cases.ts` |

### Decisions on the intelligence side

- **People decide twice.** Training only registers a candidate; promotion needs a named approver and a reason.
  An alarm only opens a recommendation; nothing happens without a planner's approval, and a decision cannot be changed.
- **Selection never sees the test period.** Detectors are fitted on healthy training windows, thresholds are
  calibrated and the champion is chosen on the validation period, and the release gates are decided on the later test period.
- **Fallback.** When predictions stop while telemetry continues, machine health comes from static engineering limits.
  That path can raise `WATCH` at most and never opens a recommendation.
- **New machines** are scored against the fleet until a day of quiet windows has given them their own baseline.

## Known limits

- The training data is simulated. The report's numbers say the pipeline works, not how it would do on a real plant.
- This Compose stack is a development environment: single-broker Kafka with plaintext listeners, Keycloak in
  `start-dev` mode with an imported realm, development passwords as defaults, no TLS, in-memory trace storage.
- The Helm chart and the CI workflow are validated (lint, schema check, YAML) but have not been run against a
  real cluster or on GitHub.
- The model API (port 8000) and the Prometheus endpoints are unauthenticated; they are only bound to localhost.
- Event payloads are JSON with a `schema_version` field; there is no schema registry enforcing compatibility.
- The scorer's per-machine windows and learned baselines are process-local and rebuilt after a restart.
- Machine-health keeps the latest telemetry reading per machine in memory (each instance reads the whole
  telemetry topic); after a restart the rule-based fallback has nothing to go on until new readings arrive.
- A trace does not continue from the request that changed something to the event it caused: the outbox relay starts a new trace.
- Alert rules are loaded into Prometheus, but no Alertmanager is configured to send them anywhere.
