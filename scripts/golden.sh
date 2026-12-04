#!/usr/bin/env bash
# P4-01 golden flow against the container stack: 503, timeout with commit, idempotent replay,
# duplicate webhook, real restart and reset. Uses its own compose project, ports and volume.
set -euo pipefail
cd "$(dirname "$0")/.."

export POSTGRES_PASSWORD=golden-local-only # throwaway database in its own volume
DC=(docker compose -p mockrift-golden -f compose.yaml -f infra/golden/compose.golden.yaml)
API=http://127.0.0.1:18080/api/v1
ADMIN_TOKEN=golden-local-only
MGMT_AUTH=(-H "Authorization: Bearer $ADMIN_TOKEN")
MOCK=http://127.0.0.1:18081/s/golden
RCV=http://127.0.0.1:19000/__received
SECRET=golden-signing-secret
BODY=$(mktemp)

# removes only project mockrift-golden; the normal `make up` stack is a different project
trap '"${DC[@]}" down -v --remove-orphans >/dev/null 2>&1 || true; rm -f "$BODY"' EXIT

diagnose() {
  echo "--- deliveries" >&2; curl -s "${MGMT_AUTH[@]}" "$API/sandboxes/${ID:-none}/deliveries?size=100" >&2 || true
  echo; echo "--- receiver" >&2; curl -s "$RCV" | jq -c '.[] | {eventId, attemptId, key: (.body | fromjson? | .key)}' >&2 || true
  echo "--- mockrift logs (tail)" >&2; "${DC[@]}" logs --no-color --tail 60 mockrift >&2 || true
}
fail() { echo "FAIL: $*" >&2; diagnose; exit 1; }
eq() { [ "$1" = "$2" ] || fail "$3: expected '$2', got '$1'"; }
wait_for() { local n=$1; shift; for _ in $(seq "$n"); do "$@" >/dev/null 2>&1 && return 0; sleep 1; done; return 1; }
# until_eq <tries> <want> <cmd...>: re-runs cmd each second until its output equals want
until_eq() { local n=$1 want=$2; shift 2; for _ in $(seq "$n"); do [ "$("$@" 2>/dev/null)" = "$want" ] && return 0; sleep 1; done; return 1; }
hooks() { curl -sf "$RCV" | jq --arg k "$1" '[.[] | select((.body | fromjson).key == $k)]'; }
hook_count() { hooks "$1" | jq length; }
transfer_state() { curl -sf "$MOCK/transfers/$1" | jq -r .status; }
# code=$(post_transfer '<json>' [curl args...]); body lands in $BODY
post_transfer() {
  local json=$1; shift
  curl -s -o "$BODY" -w '%{http_code}' -X POST -H 'Content-Type: application/json' -d "$json" "$@" "$MOCK/transfers"
}

# 1. stack
"${DC[@]}" down -v --remove-orphans >/dev/null 2>&1 || true
"${DC[@]}" up -d --build
wait_for 180 curl -sf "$API/health" || fail "mockrift did not become healthy"
wait_for 120 curl -sf "$RCV" || fail "receiver did not start"
echo "ok: stack up"

# 2. sandbox + example import + publish
ID=$(curl -sf -X POST -H 'Content-Type: application/json' -d '{"name":"Golden","slug":"golden"}' "${MGMT_AUTH[@]}" "$API/sandboxes" | jq -r .id)
code=$(curl -s -o /dev/null -w '%{http_code}' -X PUT -H 'Content-Type: application/json' \
  -d "{\"secret\":\"$SECRET\"}" "${MGMT_AUTH[@]}" "$API/sandboxes/$ID/callback-signing-secret")
eq "$code" 204 "signing secret"
curl -sf -X POST -H 'Content-Type: application/json' -d '{}' "${MGMT_AUTH[@]}" "$API/sandboxes/$ID/drafts" >/dev/null
ETAG=$(curl -sf -D - -o /dev/null "${MGMT_AUTH[@]}" "$API/sandboxes/$ID/revisions/1" | tr -d '\r' | awk -F': ' 'tolower($1)=="etag"{print $2}' | tr -d '"')
[ -n "$ETAG" ] || fail "no ETag"
sed 's#http://localhost:9000#http://receiver:9000#' examples/payment-provider/scenario-faults.yaml \
  | jq -Rs '{content: ., format: "auto"}' > "$BODY"
code=$(curl -s -o "$BODY.out" -w '%{http_code}' -X POST -H 'Content-Type: application/json' -H "If-Match: $ETAG" \
  --data-binary @"$BODY" "${MGMT_AUTH[@]}" "$API/sandboxes/$ID/drafts/1/import")
eq "$code" 200 "import status ($(cat "$BODY.out"))"
eq "$(jq '.errors | length' "$BODY.out")" 0 "import errors"
rm -f "$BODY.out"
code=$(curl -s -o "$BODY" -w '%{http_code}' -X POST "${MGMT_AUTH[@]}" "$API/sandboxes/$ID/drafts/1/publish")
eq "$code" 200 "publish ($(cat "$BODY"))"
echo "ok: example imported and published"

# 3. reset with a fixed seed
RUN_JSON=$(curl -sf -X POST -H 'Content-Type: application/json' -d '{"seed":42}' "${MGMT_AUTH[@]}" "$API/sandboxes/$ID/runs/reset")
eq "$(jq -r .seed <<<"$RUN_JSON")" 42 "seed"
RUN=$(jq -r .id <<<"$RUN_JSON")
echo "ok: run $RUN"

# 4. first POST: simulated 503
code=$(post_transfer '{"referenceId":"ORDER-1"}')
eq "$code" 503 "first POST status"
eq "$(jq -r .error.code "$BODY")" SIMULATED_FAULT "first POST error code"
echo "ok: 503 SIMULATED_FAULT"

# 5. second POST: held 15 s, client gives up after 5 s
rc=0
post_transfer '{"referenceId":"ORDER-1"}' -H 'Idempotency-Key: golden-1' --max-time 5 >/dev/null || rc=$?
eq "$rc" 28 "client timeout exit code"
echo "ok: client timeout"

# 6. retry with the same key after the held response finished: original 202 replayed
sleep 12
HDR=$(mktemp)
code=$(post_transfer '{"referenceId":"ORDER-1"}' -H 'Idempotency-Key: golden-1' -D "$HDR")
eq "$code" 202 "replay status ($(cat "$BODY"))"
grep -qi '^idempotent-replayed: true' "$HDR" || fail "missing Idempotent-Replayed header"
rm -f "$HDR"
T1=$(jq -r .transferId "$BODY")
eq "$(curl -sf "${MGMT_AUTH[@]}" "$API/sandboxes/$ID/instances" | jq .total)" 1 "instances after timeout+replay"
echo "ok: committed timeout replayed, transfer $T1"

# 7. normal create, then success after 10 s
code=$(post_transfer '{"referenceId":"ORDER-2"}')
eq "$code" 202 "third POST status"
eq "$(jq -r .status "$BODY")" PROCESSING "initial state"
T2=$(jq -r .transferId "$BODY")
sleep 12
eq "$(transfer_state "$T2")" SUCCESS "state after 12s"
echo "ok: $T2 reached SUCCESS"

# 8. duplicate webhook: same event, two attempts, valid signature
until_eq 30 2 hook_count "$T2" || fail "expected 2 webhook calls for $T2"
eq "$(hooks "$T2" | jq '[.[].eventId] | unique | length')" 1 "distinct event ids"
eq "$(hooks "$T2" | jq '[.[].attemptId] | unique | length')" 2 "distinct attempt ids"
ts=$(hooks "$T2" | jq -r '.[0].timestamp')
body=$(hooks "$T2" | jq -r '.[0].body')
sig=$(hooks "$T2" | jq -r '.[0].signature')
calc="v1=$(printf '%s.%s' "$ts" "$body" | openssl dgst -sha256 -hmac "$SECRET" -hex | awk '{print $NF}')"
eq "$sig" "$calc" signature
echo "ok: duplicate webhook, signature verified"

# 9. restart while a transfer falls due
code=$(post_transfer '{"referenceId":"ORDER-3"}')
eq "$code" 202 "fourth POST status"
T3=$(jq -r .transferId "$BODY")
"${DC[@]}" stop mockrift
sleep 11
"${DC[@]}" start mockrift
wait_for 180 curl -sf "$API/health" || fail "mockrift did not come back after restart"
eq "$(curl -sf "${MGMT_AUTH[@]}" "$API/sandboxes/$ID/runs/active" | jq -r .id)" "$RUN" "run id after restart"
until_eq 30 SUCCESS transfer_state "$T3" || fail "$T3 did not reach SUCCESS after restart"
until_eq 60 2 hook_count "$T3" || fail "expected 2 webhook calls for $T3 after restart"
echo "ok: restart kept run, transfer and webhook"

# 10. reset keeps history, restarts counters
eq "$(curl -sf -X POST -H 'Content-Type: application/json' -d '{"seed":42}' "${MGMT_AUTH[@]}" "$API/sandboxes/$ID/runs/reset" | jq -r .resetFrom)" "$RUN" "resetFrom"
code=$(curl -s -o /dev/null -w '%{http_code}' "$MOCK/transfers/$T3")
eq "$code" 404 "old transfer after reset"
code=$(post_transfer '{}')
eq "$code" 503 "sequence counter after reset"
echo "ok: reset"

# 11. secret hygiene
leaks=$("${DC[@]}" logs mockrift 2>&1 | grep -c "$SECRET" || true)
eq "$leaks" 0 "signing secret occurrences in mockrift logs"
echo "ok: no secret in logs"

echo "GOLDEN FLOW PASSED"
