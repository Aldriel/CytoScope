#!/usr/bin/env bash
# Checks one deployed application from outside. The daily monitor runs it (workflows/monitor.yml):
#
#   bash .github/production-monitor.sh cytoscope.maximeethier.com cytoscope
#
# The application opens only for a Metabolix account, so the check stops at its door:
#
#   1. the server of the application answers, over a valid certificate (/api/health);
#   2. the gate in front of it answers and knows the application (/auth/me);
#   3. a browser without a session is sent to metabolix.ca to sign in;
#   4. nothing of the application is served without a session.
#
# It does not sign in, so it does not use the application itself: the functional tests do that on
# every push, against a copy started from the same commit (workflows/ci.yml).
#
# Checks 3 and 4 fail when the application is no longer locked ("sudo gatectl status" on its
# server tells). Exit status: 0 when every check passes, 1 when one fails, 2 for a wrong call.

set -uo pipefail

host="${1:-}"
app="${2:-}"
if [[ -z "$host" || -z "$app" || $# -ne 2 ]]; then
  echo "usage: production-monitor.sh <host> <application>" >&2
  exit 2
fi

# The two addresses can be replaced to try the checks against a stand-in.
base="${MONITOR_BASE_URL:-https://$host}"
sign_in="${MONITOR_SIGN_IN_URL:-https://metabolix.ca/billing/launch.php?app=$app}"
# A server that is restarting gets a second and a third chance before the owner gets an email.
retries="${MONITOR_RETRIES:-2}"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
failed=0

# Requests $base$1 with the Accept header $2, without following a redirect. Leaves the status in
# $status ("000" when there was no answer), where a redirect leads in $location, the body in
# $work/body and what curl said in $work/error.
fetch() {
  local out
  : >"$work/body"
  out="$(curl -sS --max-time 30 --retry "$retries" --retry-delay 10 -H "Accept: $2" \
    -o "$work/body" -w '%{http_code} %{redirect_url}' "$base$1" 2>"$work/error")" || true
  status="${out%% *}"
  location="${out#* }"
  [[ "$status" =~ ^[0-9]{3}$ ]] || status=000
}

pass() {
  echo "  ok    $1"
}

# $1 what was expected, $2 what was found instead.
fail() {
  echo "  FAIL  $1"
  echo "        $2"
  failed=1
}

# What the last request answered, in one line.
answer() {
  if [[ "$status" == 000 ]]; then
    echo "no answer: $(tr '\n' ' ' <"$work/error")"
  else
    echo "status $status${location:+, to $location}: $(head -c 200 "$work/body" | tr '\n' ' ')"
  fi
}

echo "$base"

fetch /api/health 'application/json'
if [[ "$status" == 200 ]] &&
  grep -Eqi '"status"[[:space:]]*:[[:space:]]*"(up|ok)"' "$work/body"; then
  pass "the server of the application answers"
else
  fail "the server of the application answers" "$(answer)"
fi

fetch /auth/me 'application/json'
if [[ "$status" == 200 ]] &&
  grep -Eq '"signed_in"[[:space:]]*:[[:space:]]*false' "$work/body" &&
  grep -Eq "\"app\"[[:space:]]*:[[:space:]]*\"$app\"" "$work/body"; then
  pass "the gate answers and knows the application"
else
  fail "the gate answers and knows the application" "$(answer)"
fi

fetch / 'text/html'
if [[ "$status" =~ ^30[237]$ && "$location" == "$sign_in" ]]; then
  pass "a browser without a session is sent to sign in"
else
  fail "a browser without a session is sent to $sign_in" "$(answer)"
fi

fetch / 'application/json'
if [[ "$status" == 401 ]] && grep -q 'SIGN_IN_REQUIRED' "$work/body"; then
  pass "nothing of the application is served without a session"
else
  fail "nothing of the application is served without a session (status 401, SIGN_IN_REQUIRED)" \
    "$(answer)"
fi

if [[ "$failed" != 0 ]]; then
  echo "FAILED: $host"
  exit 1
fi
echo "All checks passed: $host"
