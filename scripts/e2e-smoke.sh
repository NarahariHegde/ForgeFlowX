#!/usr/bin/env bash
# End-to-end smoke test against the running Compose stack (needs curl and python).
# Service calls go to the services directly; one step checks the same routes through the gateway.
#
#   telemetry -> scorer -> prediction -> machine-health: recommendation (planner approves)
#             -> maintenance: work order, priority from asset-registry (planner schedules, technician completes)
#             -> inventory: reserved parts are used on completion; low stock is announced
#             -> notification: the right people hear about each step (in the app and by e-mail)
#             -> reliability: the case shows up in the maintenance KPIs
#
# Usage: docker compose up -d --build   (and a promoted model, see README), then  scripts/e2e-smoke.sh
set -euo pipefail
cd "$(dirname "$0")/.."

KEYCLOAK=http://localhost:8088/realms/forgeflow
HEALTH=http://localhost:8080 ASSETS=http://localhost:8081 MAINT=http://localhost:8082
NOTIFY=http://localhost:8083 RELIABILITY=http://localhost:8084 STORE=http://localhost:8085 MAILPIT=http://localhost:8025
JSON='content-type: application/json'

step() { printf '\n== %s\n' "$*"; }
fail() { printf 'FAILED: %s\n' "$*" >&2; exit 1; }
field() { python -c "import json,sys; d=json.load(sys.stdin); print(d$1)"; }

token() { # user password
  curl -fsS "$KEYCLOAK/protocol/openid-connect/token" -d grant_type=password -d client_id=forgeflow-cli \
       -d "username=$1" -d "password=$2" | field "['access_token']"
}
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
expect() { # expected-status description curl-args...
  local want=$1 what=$2; shift 2
  local got; got=$(status "$@")
  [ "$got" = "$want" ] || fail "$what: expected HTTP $want, got $got"
  echo "ok   $what -> $got"
}
poll() { # description command...   (retries until the command prints something)
  local what=$1 out; shift
  for _ in $(seq 1 60); do
    out=$("$@" 2>/dev/null || true)
    if [ -n "$out" ]; then echo "$out"; return 0; fi
    sleep 2
  done
  fail "timed out waiting for $what"
}

step "services are ready"
for url in $HEALTH $ASSETS $MAINT $NOTIFY $RELIABILITY $STORE; do
  poll "$url readiness" sh -c "curl -fsS $url/actuator/health/readiness | grep -o UP" >/dev/null
  echo "ok   $url"
done

step "tokens from the identity provider"
PLANNER=$(token planner planner-local); TECH=$(token tech tech-local)
ADMIN=$(token admin admin-local); VIEWER=$(token viewer viewer-local); STOREKEEPER=$(token store store-local)
echo "ok   planner, tech, admin, viewer, store"

step "requests without a valid identity are refused"
expect 401 "no token" "$HEALTH/api/v1/machines"
expect 401 "forged token" -H "authorization: Bearer not.a.token" "$MAINT/api/v1/work-orders"
expect 200 "viewer may read" -H "authorization: Bearer $VIEWER" "$HEALTH/api/v1/machines"

step "the edge gateway serves the app and routes the API"
WEB=http://localhost:3000
expect 200 "app shell" "$WEB/"
expect 200 "deep link falls back to the app" "$WEB/machines/press-07"
curl -fsS "$WEB/config.json" | grep -q '"oidc_client_id":"forgeflow-web"' || fail "runtime config is not served"
curl -fsSI "$WEB/" | grep -qi '^content-security-policy:' || fail "security headers are missing"
expect 401 "API through the gateway still needs a token" "$WEB/api/v1/work-orders"
for path in machines recommendations assets work-orders notifications reliability/summary parts; do
  expect 200 "gateway routes /api/v1/$path" -H "authorization: Bearer $VIEWER" "$WEB/api/v1/$path"
done
expect 404 "unknown API path is not forwarded" -H "authorization: Bearer $VIEWER" "$WEB/api/v1/internal"

step "replay a fleet the model has never seen"
FLEET="E$(date +%d%H%M%S)"
docker compose --profile demo run --rm simulator simulate --machines 4 --days 6 --rate 4000 --fleet "$FLEET" 2>&1 \
  | grep -E "scheduled fault|finished" || fail "simulator did not run"

step "an alarm becomes a recommendation awaiting a decision"
pending() {
  curl -fsS -H "authorization: Bearer $VIEWER" "$HEALTH/api/v1/recommendations?status=PENDING_APPROVAL&limit=200" \
    | python -c "
import json,sys
for r in json.load(sys.stdin):
    if r['machine_id'].startswith('$FLEET'): print(r['id'], r['machine_id']); break"
}
read -r REC MACHINE < <(poll "a pending recommendation for fleet $FLEET" pending)
echo "ok   recommendation $REC for machine $MACHINE"

step "the asset registry discovered the machine; an administrator marks it critical"
poll "asset $MACHINE" sh -c "curl -fsS -H 'authorization: Bearer $VIEWER' $ASSETS/api/v1/assets/$MACHINE | grep -o DISCOVERED" >/dev/null
BODY='{"facility_id":"plant-north","name":"Smoke test press","criticality":"CRITICAL","lifecycle":"ACTIVE","version":0}'
expect 403 "viewer cannot change assets" -X PUT -H "authorization: Bearer $VIEWER" -H "$JSON" -d "$BODY" "$ASSETS/api/v1/assets/$MACHINE"
expect 200 "asset-admin confirms the asset" -X PUT -H "authorization: Bearer $ADMIN" -H "$JSON" -d "$BODY" "$ASSETS/api/v1/assets/$MACHINE"
expect 409 "stale version is refused" -X PUT -H "authorization: Bearer $ADMIN" -H "$JSON" -d "$BODY" "$ASSETS/api/v1/assets/$MACHINE"

step "only a planner can approve, and only once"
expect 403 "technician cannot approve" -X POST -H "authorization: Bearer $TECH" -H "$JSON" -d '{}' "$HEALTH/api/v1/recommendations/$REC/approve"
DECIDED_BY=$(curl -fsS -X POST -H "authorization: Bearer $PLANNER" -H "$JSON" -d '{"note":"smoke test"}' \
  "$HEALTH/api/v1/recommendations/$REC/approve" | field "['decision']['decided_by']")
[ "$DECIDED_BY" = planner ] || fail "decision recorded for '$DECIDED_BY', expected the token's user"
echo "ok   approved; decided_by comes from the token: $DECIDED_BY"
expect 409 "second decision is refused" -X POST -H "authorization: Bearer $PLANNER" -H "$JSON" -d '{"note":"again"}' "$HEALTH/api/v1/recommendations/$REC/reject"

step "the storekeeper stocks a spare part"
PART="SMK-$FLEET"
NEW_PART="{\"part_number\":\"$PART\",\"name\":\"Hydraulic seal kit\",\"unit\":\"pcs\",\"location\":\"A-1\",\"reorder_point\":1,\"on_hand\":3}"
expect 403 "a technician cannot add parts" -X POST -H "authorization: Bearer $TECH" -H "$JSON" -d "$NEW_PART" "$STORE/api/v1/parts"
expect 201 "storekeeper adds the part" -X POST -H "authorization: Bearer $STOREKEEPER" -H "$JSON" -d "$NEW_PART" "$STORE/api/v1/parts"
expect 409 "the same part number twice is refused" -X POST -H "authorization: Bearer $STOREKEEPER" -H "$JSON" -d "$NEW_PART" "$STORE/api/v1/parts"

step "the approval becomes a work order, prioritised by the asset's criticality"
work_order() {
  curl -fsS -H "authorization: Bearer $VIEWER" "$MAINT/api/v1/work-orders?recommendation_id=$REC" | python -c "
import json,sys
for w in json.load(sys.stdin):
    if w['recommendation_id'] == '$REC': print(w['id'], w['priority'], w['status'])"
}
read -r WO PRIORITY WO_STATUS < <(poll "a work order for recommendation $REC" work_order)
echo "ok   work order $WO priority=$PRIORITY status=$WO_STATUS"
[ "$PRIORITY" = URGENT ] || fail "expected URGENT (asset is CRITICAL); the call to asset-registry did not work"

step "parts are set aside for the work order, never more than the store has"
reserve() { echo "{\"work_order_id\":\"$WO\",\"part_number\":\"$PART\",\"quantity\":$1}"; }
# The store learns about the work order from Kafka: wait until it accepts a reservation.
poll "the store to know work order $WO" sh -c "[ \$(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'authorization: Bearer $PLANNER' -H '$JSON' -d '$(reserve 2)' $STORE/api/v1/reservations) = 201 ] && echo yes" >/dev/null
echo "ok   planner reserved 2 pcs of $PART"
expect 409 "reserving more than is available is refused" -X POST -H "authorization: Bearer $PLANNER" -H "$JSON" -d "$(reserve 5)" "$STORE/api/v1/reservations"
expect 403 "a viewer cannot reserve" -X POST -H "authorization: Bearer $VIEWER" -H "$JSON" -d "$(reserve 1)" "$STORE/api/v1/reservations"
curl -fsS -H "authorization: Bearer $VIEWER" "$STORE/api/v1/parts/$PART" | python -c "
import json,sys
p=json.load(sys.stdin)
assert (p['on_hand'],p['reserved'],p['available'])==(3,2,1) and p['low_stock'], p" || fail "stock after the reservation"
echo "ok   3 on hand, 2 reserved, 1 available: low stock"

step "the work order is planned and carried out by the right roles"
TOMORROW=$(python -c "import datetime; print(datetime.date.today() + datetime.timedelta(days=1))")
SCHEDULE="{\"assignee\":\"tech\",\"scheduled_for\":\"$TOMORROW\"}"
expect 409 "cannot start before scheduling" -X POST -H "authorization: Bearer $TECH" "$MAINT/api/v1/work-orders/$WO/start"
expect 403 "technician cannot schedule" -X POST -H "authorization: Bearer $TECH" -H "$JSON" -d "$SCHEDULE" "$MAINT/api/v1/work-orders/$WO/schedule"
expect 200 "planner schedules" -X POST -H "authorization: Bearer $PLANNER" -H "$JSON" -d "$SCHEDULE" "$MAINT/api/v1/work-orders/$WO/schedule"
expect 200 "technician starts" -X POST -H "authorization: Bearer $TECH" "$MAINT/api/v1/work-orders/$WO/start"
expect 200 "technician completes" -X POST -H "authorization: Bearer $TECH" -H "$JSON" -d '{"note":"replaced hydraulic seal"}' "$MAINT/api/v1/work-orders/$WO/complete"
expect 409 "a completed order cannot be cancelled" -X POST -H "authorization: Bearer $PLANNER" -H "$JSON" -d '{"note":"late"}' "$MAINT/api/v1/work-orders/$WO/cancel"

step "completing the work used the reserved parts"
consumed() {
  curl -fsS -H "authorization: Bearer $VIEWER" "$STORE/api/v1/reservations?work_order_id=$WO" | python -c "
import json,sys
r=json.load(sys.stdin)
if r and all(x['status']=='CONSUMED' for x in r): print('yes')"
}
poll "the reservation to be consumed" consumed >/dev/null
curl -fsS -H "authorization: Bearer $VIEWER" "$STORE/api/v1/parts/$PART" | python -c "
import json,sys
p=json.load(sys.stdin)
assert (p['on_hand'],p['reserved'])==(1,0), p" || fail "stock after completion"
KINDS=$(curl -fsS -H "authorization: Bearer $VIEWER" "$STORE/api/v1/parts/$PART/movements" | python -c "
import json,sys
print(' '.join(m['kind'] for m in reversed(json.load(sys.stdin))))")
[ "$KINDS" = "RECEIVED RESERVED CONSUMED" ] || fail "unexpected stock ledger: $KINDS"
echo "ok   ledger: $KINDS"

step "the right people were notified"
notified() { # token kind match
  curl -fsS -H "authorization: Bearer $1" "$NOTIFY/api/v1/notifications?limit=200" | python -c "
import json,sys
for n in json.load(sys.stdin):
    if n['kind']=='$2' and any('$3' in (f or '') for f in (n['case_id'], n['machine_id'], n['title'])): print(n['id']); break"
}
DECISION=$(poll "planner: decision needed" notified "$PLANNER" DECISION_NEEDED "$REC")
echo "ok   planner was asked to decide on $MACHINE"
poll "technician: work scheduled" notified "$TECH" WORK_SCHEDULED "$MACHINE" >/dev/null
echo "ok   the assigned technician was told about the scheduled work"
poll "storekeeper: low stock" notified "$STOREKEEPER" LOW_STOCK "Hydraulic seal kit" >/dev/null
echo "ok   the storekeeper was told the part is low"
[ -z "$(notified "$TECH" DECISION_NEEDED "$REC")" ] || fail "a technician received a planner's notification"
echo "ok   a technician does not see the planner's decisions"
expect 204 "planner marks it read" -X POST -H "authorization: Bearer $PLANNER" "$NOTIFY/api/v1/notifications/$DECISION/read"
expect 404 "another person cannot mark it" -X POST -H "authorization: Bearer $TECH" "$NOTIFY/api/v1/notifications/$DECISION/read"
mailed() {
  curl -fsS "$MAILPIT/api/v1/search?query=to:planner@forgeflow.local" | python -c "
import json,sys
if any('$MACHINE' in m['Subject'] for m in json.load(sys.stdin)['messages']): print('yes')"
}
poll "an e-mail to the planner about $MACHINE" mailed >/dev/null
echo "ok   the planner also got an e-mail (Mailpit)"

step "the case counts in the maintenance KPIs"
kpis() {
  curl -fsS -H "authorization: Bearer $VIEWER" "$RELIABILITY/api/v1/reliability/machines?days=7" | python -c "
import json,sys
for m in json.load(sys.stdin):
    if m['machine_id']=='$MACHINE' and m['alarms']>=1 and m['completed']>=1: print('yes')"
}
poll "$MACHINE in the reliability report" kpis >/dev/null
curl -fsS -H "authorization: Bearer $VIEWER" "$RELIABILITY/api/v1/reliability/summary?days=7" | python -c "
import json,sys
s=json.load(sys.stdin)
assert s['alarms']>=1 and s['approved']>=1 and s['completed']>=1 and s['mean_hours_alarm_to_fixed'] is not None, s" || fail "reliability summary"
[ "$(curl -fsS -H "authorization: Bearer $VIEWER" "$RELIABILITY/api/v1/reliability/trend?days=7" | field '.__len__()')" = 7 ] || fail "trend is not one entry per day"
expect 400 "a period of 0 days is refused" -H "authorization: Bearer $VIEWER" "$RELIABILITY/api/v1/reliability/summary?days=0"
echo "ok   summary, trend and per-machine figures include the case"

step "the case history says what happened, when and by whom"
HISTORY=$(curl -fsS -H "authorization: Bearer $VIEWER" "$MAINT/api/v1/work-orders/$WO/history" | python -c "
import json,sys
print(' '.join(a['kind'] + ':' + a['actor'] for a in json.load(sys.stdin)))")
echo "     $HISTORY"
case "$HISTORY" in
  "OPENED:system:"*" SCHEDULED:planner STARTED:tech COMPLETED:tech") echo "ok   history" ;;
  *) fail "unexpected work order history" ;;
esac
expect 404 "history of an unknown work order" -H "authorization: Bearer $VIEWER" "$MAINT/api/v1/work-orders/00000000-0000-0000-0000-000000000000/history"
expect 400 "an unknown status filter is refused" -H "authorization: Bearer $VIEWER" "$MAINT/api/v1/work-orders?status=DONE"
MINE=$(curl -fsS -H "authorization: Bearer $VIEWER" "$MAINT/api/v1/work-orders?machine_id=$MACHINE&status=COMPLETED&sort=RECENT" | field "[0]['id']")
[ "$MINE" = "$WO" ] || fail "work orders by machine and status did not find $WO"
echo "ok   work orders narrowed down by machine and status"
curl -fsS -H "authorization: Bearer $VIEWER" "$MAINT/api/v1/work-orders/summary" | python -c "
import json,sys
s=json.load(sys.stdin)
assert set(s['by_status'])=={'OPEN','SCHEDULED','IN_PROGRESS','COMPLETED','CANCELLED'}, s
assert s['by_status']['COMPLETED']>=1 and 'overdue' in s, s" || fail "work order summary"
echo "ok   work order summary names every status"

step "the machine's own view: score trend, its recommendations, totals"
POINTS=$(curl -fsS -H "authorization: Bearer $VIEWER" "$HEALTH/api/v1/machines/$MACHINE/predictions?limit=48" | python -c "
import json,sys
p=json.load(sys.stdin)
assert p and all(a['window_end']<b['window_end'] for a,b in zip(p,p[1:])), 'not oldest first'
assert any(x['alert_state']=='alarm' for x in p), 'the alarm is not in the trend'
print(len(p))") || fail "score trend"
echo "ok   $POINTS scored windows, oldest first, including the alarm"
expect 404 "trend of an unknown machine" -H "authorization: Bearer $VIEWER" "$HEALTH/api/v1/machines/no-such-machine/predictions"
FOR_MACHINE=$(curl -fsS -H "authorization: Bearer $VIEWER" "$HEALTH/api/v1/recommendations?machine_id=$MACHINE" | python -c "
import json,sys
print(' '.join(sorted({r['machine_id'] for r in json.load(sys.stdin)})))")
[ "$FOR_MACHINE" = "$MACHINE" ] || fail "recommendations by machine returned '$FOR_MACHINE'"
echo "ok   recommendations narrowed down by machine"
curl -fsS -H "authorization: Bearer $VIEWER" "$HEALTH/api/v1/recommendations/summary" | python -c "
import json,sys
s=json.load(sys.stdin)
assert set(s['by_status'])=={'PENDING_APPROVAL','APPROVED','REJECTED'} and s['by_status']['APPROVED']>=1, s" || fail "recommendation summary"
echo "ok   recommendation summary"

step "every state change reached Kafka through the outbox"
sleep 3
EVENTS=$(MSYS_NO_PATHCONV=1 docker compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic forgeflow.maintenance.work-orders.v1 --from-beginning --timeout-ms 8000 2>/dev/null \
  | grep "$WO" | python -c "
import json,sys
print(' '.join(json.loads(l)['event_type'] for l in sys.stdin))")
echo "     $EVENTS"
[ "$EVENTS" = "work_order_opened work_order_scheduled work_order_in_progress work_order_completed" ] \
  || fail "unexpected work order events"

printf '\nALL CHECKS PASSED\n'
