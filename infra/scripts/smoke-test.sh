#!/usr/bin/env bash
# End-to-end smoke test: Keycloak (real tokens) -> backend (JWT validation, role guards)
# -> PostgreSQL (RLS session context, audit chain). Requires `docker compose up -d` and a
# running backend (cd backend && ./mvnw spring-boot:run).
#
# Uses the LOCAL DEV ONLY `payroll-dev-cli` client (password grant) from the dev realm.
set -euo pipefail

API="${API:-http://localhost:8080}"
KC="${KC:-http://localhost:8081/realms/payroll}"
DEV_PASSWORD="${DEV_PASSWORD:-Dev-Only-Passw0rd!}"
fail=0

token() {
  curl -fsS -X POST "$KC/protocol/openid-connect/token" \
    --data-urlencode grant_type=password --data-urlencode client_id=payroll-dev-cli \
    --data-urlencode "username=$1" --data-urlencode "password=$DEV_PASSWORD" \
    | sed -E 's/.*"access_token":"([^"]+)".*/\1/'
}

# expect <description> <expected-status> <curl args...>
expect() {
  local desc="$1" want="$2"; shift 2
  local body status
  body=$(curl -sS -w '\n%{http_code}' "$@")
  status=${body##*$'\n'}; body=${body%$'\n'*}
  if [[ "$status" == "$want" ]]; then
    printf 'PASS  %-55s %s %s\n' "$desc" "$status" "${body:0:160}"
  else
    printf 'FAIL  %-55s got %s want %s %s\n' "$desc" "$status" "$want" "${body:0:300}"; fail=1
  fi
}

expect "health is public"                         200 "$API/actuator/health"
expect "API without token"                        401 "$API/api/v1/me"
expect "garbage token"                            401 -H "Authorization: Bearer nope" "$API/api/v1/me"

PM=$(token pm.place1); FIN=$(token finance.dev); ADMIN=$(token sysadmin.dev); HR=$(token hr.dev)

expect "pm.place1 /me -> PLACE scope, place 1"     200 -H "Authorization: Bearer $PM"    "$API/api/v1/me"
expect "hr.dev /me -> ALL scope"                   200 -H "Authorization: Bearer $HR"    "$API/api/v1/me"
expect "sysadmin.dev /me -> NONE scope"            200 -H "Authorization: Bearer $ADMIN" "$API/api/v1/me"
expect "pm.place1 audit verify -> forbidden"       403 -H "Authorization: Bearer $PM"    "$API/api/v1/audit/chain-verification"
expect "hr.dev audit verify -> forbidden"          403 -H "Authorization: Bearer $HR"    "$API/api/v1/audit/chain-verification"
expect "finance.dev audit verify -> chain valid"   200 -H "Authorization: Bearer $FIN"   "$API/api/v1/audit/chain-verification"
expect "sysadmin.dev audit verify -> chain valid"  200 -H "Authorization: Bearer $ADMIN" "$API/api/v1/audit/chain-verification"
expect "unmapped path -> denied"                   403 -H "Authorization: Bearer $ADMIN" "$API/actuator/env"

exit $fail
