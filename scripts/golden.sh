#!/usr/bin/env bash
# Golden flow against the container stack (workbench v2): a mock from the payment template, a per-call scenario next
# to an unmodified call, idempotent replay, a signed webhook with a stable event id, a restart while a state change is
# due, a session reset, and no secret in the logs. Uses its own compose project, ports and volume.
set -euo pipefail
cd "$(dirname "$0")/.."

export MOCKRIFT_DB_PASSWORD=golden-local-only # throwaway database in its own volume
DC=(docker compose -p mockrift-golden -f compose.yaml -f compose.build.yaml -f infra/golden/compose.golden.yaml)
API=http://127.0.0.1:18080/api/v1
ADMIN_TOKEN=golden-local-only
MGMT_AUTH=(-H "Authorization: Bearer $ADMIN_TOKEN")
RCV=http://127.0.0.1:19000/__received
BODY=$(mktemp)

# removes only project mockrift-golden; the normal `make up` stack is a different project
trap '"${DC[@]}" down -v --remove-orphans >/dev/null 2>&1 || true; rm -f "$BODY"' EXIT

diagnose() {
  echo "--- deliveries" >&2; curl -s "${MGMT_AUTH[@]}" "$API/mocks/${ID:-none}/deliveries" >&2 || true
  echo; echo "--- receiver" >&2; curl -s "$RCV" | jq -c '.[] | {eventId, attemptId}' >&2 || true
  echo "--- mockrift logs (tail)" >&2; "${DC[@]}" logs --no-color --tail 60 mockrift >&2 || true
}
fail() { echo "FAIL: $*" >&2; diagnose; exit 1; }
eq() { [ "$1" = "$2" ] || fail "$3: expected '$2', got '$1'"; }
wait_for() { local n=$1; shift; for _ in $(seq "$n"); do "$@" >/dev/null 2>&1 && return 0; sleep 1; done; return 1; }
until_eq() { local n=$1 want=$2; shift 2; for _ in $(seq "$n"); do [ "$("$@" 2>/dev/null)" = "$want" ] && return 0; sleep 1; done; return 1; }
mgmt() { curl -sf "${MGMT_AUTH[@]}" -H 'Content-Type: application/json' "$@"; }
hooks() { curl -sf "$RCV" | jq --arg k "$1" '[.[] | select((.body | fromjson).data.record.id == $k)]'; }
hook_count() { hooks "$1" | jq length; }
# code=$(call METHOD PATH [json] [curl args...]); body lands in $BODY
call() {
  local method=$1 path=$2 json=${3:-}; shift 2; [ $# -gt 0 ] && shift
  local args=(-s -o "$BODY" -w '%{http_code}' -X "$method" -H 'Content-Type: application/json' "$@")
  [ -n "$json" ] && args+=(-d "$json")
  curl "${args[@]}" "$MOCK$path"
}
transfer_state() { curl -sf -H 'Mockrift-Session: golden' "$MOCK/transfers/$1" | jq -r .status; }

# 1. stack
"${DC[@]}" down -v --remove-orphans >/dev/null 2>&1 || true
"${DC[@]}" up -d --build
wait_for 180 curl -sf "$API/health" || fail "mockrift did not become healthy"
wait_for 120 curl -sf "$RCV" || fail "receiver did not start"
echo "ok: stack up"

# 2. a saved mock from the template, with a receiver
CREATED=$(mgmt -X POST -d '{"templateId":"payment-transfer","name":"Golden"}' "$API/mocks/from-template")
ID=$(jq -r .mock.id <<<"$CREATED"); SLUG=$(jq -r .mock.slug <<<"$CREATED"); SECRET=$(jq -r .signingSecret <<<"$CREATED")
MOCK=http://127.0.0.1:18081/s/$SLUG
REV=$(mgmt "$API/mocks/$ID" | jq .currentRevision)
code=$(curl -s -o "$BODY" -w '%{http_code}' -X PUT "${MGMT_AUTH[@]}" -H 'Content-Type: application/json' \
  -d "{\"baseRevision\":$REV,\"item\":{\"receivers\":[\"http://receiver:9000/hook\"]}}" "$API/mocks/$ID")
eq "$code" 200 "receiver saved ($(cat "$BODY"))"
echo "ok: mock $SLUG saved from the template"

# 3. a scenario for one call, and a call without it, at the same time
code=$(call POST /transfers '{"amount":"10","currency":"IDR"}' -H 'Mockrift-Session: golden' -H 'Idempotency-Key: golden-1')
eq "$code" 201 "plain call ($(cat "$BODY"))"
T1=$(jq -r .transferId "$BODY"); eq "$(jq -r .status "$BODY")" PROCESSING "initial state"
code=$(call POST /transfers '{"amount":"5"}' -H 'Mockrift-Session: golden' -H 'Mockrift-Scenario: insufficient-balance')
eq "$code" 402 "scenario call"
echo "ok: 201 without the scenario, 402 with it"

# 4. same key and body: the first answer is replayed and nothing new is created
HDR=$(mktemp)
code=$(call POST /transfers '{"amount":"10","currency":"IDR"}' -H 'Mockrift-Session: golden' -H 'Idempotency-Key: golden-1' -D "$HDR")
eq "$code" 201 "replay status"
grep -qi '^idempotent-replayed: true' "$HDR" || fail "missing Idempotent-Replayed header"
rm -f "$HDR"
eq "$(jq -r .transferId "$BODY")" "$T1" "replayed transfer id"
echo "ok: idempotent replay"

# 5. the transfer settles after 10 s and a signed webhook arrives with a stable event id
sleep 12
eq "$(transfer_state "$T1")" SUCCESS "state after 12 s"
until_eq 30 1 hook_count "$T1" || fail "expected a webhook for $T1"
ts=$(hooks "$T1" | jq -r '.[0].timestamp'); body=$(hooks "$T1" | jq -r '.[0].body'); sig=$(hooks "$T1" | jq -r '.[0].signature')
calc="v1=$(printf '%s.%s' "$ts" "$body" | openssl dgst -sha256 -hmac "$SECRET" -hex | awk '{print $NF}')"
eq "$sig" "$calc" signature
eq "$(jq -r .type <<<"$body")" transfer.completed "event type"
echo "ok: transfer settled, signed webhook verified"

# 6. restart while a transfer falls due: the state change and its webhook survive
code=$(call POST /transfers '{"amount":"7"}' -H 'Mockrift-Session: golden')
eq "$code" 201 "third POST status"
T2=$(jq -r .transferId "$BODY")
"${DC[@]}" stop mockrift
sleep 11
"${DC[@]}" start mockrift
wait_for 180 curl -sf "$API/health" || fail "mockrift did not come back after restart"
until_eq 30 SUCCESS transfer_state "$T2" || fail "$T2 did not reach SUCCESS after restart"
until_eq 60 1 hook_count "$T2" || fail "expected a webhook for $T2 after restart"
echo "ok: restart kept the transfer and its webhook"

# 7. the CI API: assert what the app called, reset the session
n=$(mgmt "$API/mocks/by-slug/$SLUG/sessions/golden/calls" | jq '.items | length')
[ "$n" -ge 4 ] || fail "expected at least 4 calls in the session, got $n"
mgmt -X POST "$API/mocks/by-slug/$SLUG/sessions/golden/reset" >/dev/null
code=$(curl -s -o /dev/null -w '%{http_code}' -H 'Mockrift-Session: golden' "$MOCK/transfers/$T1")
eq "$code" 404 "old transfer after reset"
echo "ok: calls asserted, session reset"

# 8. secret hygiene
leaks=$("${DC[@]}" logs mockrift 2>&1 | grep -c "$SECRET" || true)
eq "$leaks" 0 "signing secret occurrences in mockrift logs"
echo "ok: no secret in logs"

echo "GOLDEN FLOW PASSED"
