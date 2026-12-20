#!/bin/sh
# End-to-end smoke test against a running Compose stack, through nginx (same path as the UI).
# Covers confirmation, rejection, timeout recovery and Central unavailability with recovery.
#
# Usage, from the repository root, after `docker compose up -d --build --wait`:
#   sh scripts/smoke-test.sh
# Variables: API (default http://localhost:3000/api/v1), COMPOSE (default "docker compose"; add -p/--env-file if
# the stack was started with them), WAIT_SECONDS (default 120). Needs curl, sed and grep.
# Fictional seed data only. The scenarios can be re-run: terminal operations release their installments.
set -eu

API=${API:-http://localhost:3000/api/v1}
COMPOSE=${COMPOSE:-docker compose}
WAIT_SECONDS=${WAIT_SECONDS:-120}
RUN=$(date +%s)
BODY=$(mktemp)
CENTRAL_STOPPED=no

cleanup() {
  if [ "$CENTRAL_STOPPED" = yes ]; then $COMPOSE start central-mock >/dev/null 2>&1 || true; fi
  rm -f "$BODY"
}
trap cleanup EXIT

fail() { echo "FAIL: $*" >&2; echo "Last response: $(cat "$BODY")" >&2; exit 1; }
step() { echo "--- $*"; }

# First value of a JSON string field in the last response body.
field() { grep -o "\"$1\":\"[^\"]*\"" "$BODY" | head -n 1 | cut -d '"' -f 4; }

# Calls the API, stores the body and prints the HTTP status.
call() { curl -sS -o "$BODY" -w '%{http_code}' -H 'Content-Type: application/json' "$@"; }

expect_status() { [ "$1" = "$2" ] || fail "expected HTTP $2, got $1"; }

authorize() {
  status=$(call -X POST "$API/authorizations" -d "{\"beneficiaryId\":\"$1\",\"agreementId\":\"$2\"}")
  case $status in 200|201) echo "opt-in $1/$2: HTTP $status" ;; *) fail "opt-in $1/$2 returned $status" ;; esac
}

# submit BENEFICIARY INSTALLMENT KEY -> sets OPERATION_ID; prints the immediate state.
submit() {
  status=$(call -X POST "$API/operations" -H "Idempotency-Key: $3" -d "{\"beneficiaryId\":\"$1\",\
\"installmentIds\":[\"$2\"],\"assigneeCreditor\":\"Banco Smoke (ficticio)\",\
\"destinationAccount\":{\"bank\":\"909\",\"branch\":\"0009\",\"account\":\"90009-9\"}}")
  expect_status "$status" 202
  OPERATION_ID=$(field id)
  echo "submitted $2: operation $OPERATION_ID, status $(field status), failure $(field lastIntegrationFailure)"
}

# wait_for OPERATION_ID PATTERN: polls the detail until its body matches the grep pattern.
wait_for() {
  deadline=$(($(date +%s) + WAIT_SECONDS))
  while [ "$(date +%s)" -lt "$deadline" ]; do
    status=$(call "$API/operations/$1")
    expect_status "$status" 200
    if grep -q "$2" "$BODY"; then return 0; fi
    sleep 2
  done
  fail "operation $1 did not match $2 within ${WAIT_SECONDS}s"
}

events() {
  status=$(call "$API/operations/$1/events")
  expect_status "$status" 200
  grep -o '"type":"[A-Z_]*"' "$BODY" | cut -d '"' -f 4 | tr '\n' ' '
}

step "Unauthorized schedule is refused (business error)"
status=$(call "$API/beneficiaries/BEN-404/schedule")
expect_status "$status" 403
echo "HTTP 403, code $(field code)"

step "1. Confirmation (BEN-001, PAR-0104)"
authorize BEN-001 CONV-001
submit BEN-001 PAR-0104 "smoke-$RUN-confirm"
first=$OPERATION_ID
submit BEN-001 PAR-0104 "smoke-$RUN-confirm"
[ "$OPERATION_ID" = "$first" ] || fail "identical retry created another operation"
echo "identical retry returned the same operation"
wait_for "$first" '"status":"CONFIRMED"'
echo "CONFIRMED; events: $(events "$first")"
status=$(call "$API/beneficiaries/BEN-001/schedule")
grep -q '"installmentId":"PAR-0104"[^}]*"creditor":"Banco Smoke (ficticio)"' "$BODY" \
  || fail "PAR-0104 receiving creditor was not changed by the confirmation"
echo "PAR-0104 is now received by Banco Smoke (ficticio)"

step "2. Rejection (BEN-002, PAR-0302)"
authorize BEN-002 CONV-003
submit BEN-002 PAR-0302 "smoke-$RUN-reject"
wait_for "$OPERATION_ID" '"status":"REJECTED"'
echo "REJECTED, reason: $(field rejectionReason); events: $(events "$OPERATION_ID")"
status=$(call "$API/beneficiaries/BEN-002/schedule")
if grep -q '"installmentId":"PAR-0302"[^}]*"creditor":"Banco Smoke' "$BODY"; then
  fail "a rejection changed the receiving account"
fi
echo "PAR-0302 kept its original receiving account"

step "3. Timeout recovery (BEN-003, PAR-0402): the first 202 is lost"
authorize BEN-003 CONV-004
submit BEN-003 PAR-0402 "smoke-$RUN-timeout"
[ "$(field lastIntegrationFailure)" = CENTRAL_TIMEOUT ] || fail "expected a CENTRAL_TIMEOUT on the first attempt"
wait_for "$OPERATION_ID" '"status":"CONFIRMED"'
echo "CONFIRMED after automatic resubmission; events: $(events "$OPERATION_ID")"

step "4. Central unavailable while an operation is pending (BEN-001, PAR-0201)"
authorize BEN-001 CONV-002
submit BEN-001 PAR-0201 "smoke-$RUN-unavailable"
pending=$OPERATION_ID
$COMPOSE stop central-mock >/dev/null 2>&1
CENTRAL_STOPPED=yes
echo "central-mock stopped"
status=$(call "$API/beneficiaries/BEN-001/schedule")
expect_status "$status" 503
echo "schedule lookup: HTTP 503, code $(field code) (technical, nothing changed)"
wait_for "$pending" '"lastIntegrationFailure":"CENTRAL_UNAVAILABLE"'
echo "operation still $(field status) with failure CENTRAL_UNAVAILABLE (not rejected)"
$COMPOSE start central-mock >/dev/null 2>&1
CENTRAL_STOPPED=no
echo "central-mock started"
wait_for "$pending" '"status":"CONFIRMED"'
echo "CONFIRMED after the Central returned; events: $(events "$pending")"

echo "--- All smoke scenarios passed"
