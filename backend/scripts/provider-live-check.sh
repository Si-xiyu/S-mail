#!/usr/bin/env bash
# A01 live provider smoke helper. Secrets are read from the environment and
# never echoed by this script. See docs/design/a01-provider-verification.md.
set -euo pipefail

BASE_URL="${BASE_URL:-http://127.0.0.1:8080}"
TOKEN="${TOKEN:-}"
ACTION="${1:-help}"

need() {
  if [ -z "${!1:-}" ]; then
    echo "missing environment variable: $1" >&2
    exit 2
  fi
}

AUTH_CONFIG=""
cleanup() {
  [ -n "$AUTH_CONFIG" ] && rm -f "$AUTH_CONFIG"
}
trap cleanup EXIT

auth_config() {
  need TOKEN
  if [ -z "$AUTH_CONFIG" ]; then
    AUTH_CONFIG="$(mktemp)"
    chmod 600 "$AUTH_CONFIG"
    printf 'header = "Authorization: Bearer %s"\n' "$TOKEN" > "$AUTH_CONFIG"
  fi
  printf '%s' "$AUTH_CONFIG"
}

call() {
  local method="$1" path="$2" body="${3:-}"
  local config
  config="$(auth_config)"
  if [ -n "$body" ]; then
    printf '%s' "$body" | curl -sS -X "$method" "$BASE_URL$path" --config "$config" \
      -H 'Content-Type: application/json' --data-binary @-
  else
    curl -sS -X "$method" "$BASE_URL$path" --config "$config"
  fi
  printf '\n'
}

credentials_json() {
  need EMAIL
  need SECRET
  python3 - <<'PY'
import json, os
fields = {
    "provider": os.environ.get("PROVIDER", "CUSTOM"),
    "email": os.environ["EMAIL"],
    "secret": os.environ["SECRET"],
}
for key, env in [
    ("preset", "PRESET"),
    ("imapHost", "IMAP_HOST"),
    ("imapSecurity", "IMAP_SECURITY"),
    ("smtpHost", "SMTP_HOST"),
    ("smtpSecurity", "SMTP_SECURITY"),
]:
    if os.environ.get(env):
        fields[key] = os.environ[env]
for key, env in [("imapPort", "IMAP_PORT"), ("smtpPort", "SMTP_PORT")]:
    if os.environ.get(env):
        fields[key] = int(os.environ[env])
print(json.dumps(fields))
PY
}

case "$ACTION" in
  test)
    call POST /api/v1/mail-accounts/test "$(credentials_json)"
    ;;
  bind)
    response="$(call POST /api/v1/mail-accounts "$(credentials_json)")"
    printf '%s' "$response"
    id="$(printf '%s' "$response" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("data",{}).get("id",""))' 2>/dev/null || true)"
    [ -n "$id" ] && printf 'ACCOUNT_ID=%s\n' "$id"
    ;;
  list)
    call GET /api/v1/mail-accounts
    ;;
  sync)
    need ACCOUNT_ID
    call POST "/api/v1/mail-accounts/$ACCOUNT_ID/sync"
    ;;
  send)
    need ACCOUNT_ID
    need SEND_TO
    body="$(python3 - <<'PY'
import json, os
print(json.dumps({
    "accountId": int(os.environ["ACCOUNT_ID"]),
    "to": [os.environ["SEND_TO"]],
    "subject": os.environ.get("SUBJECT", "SMail A01 live check"),
    "contentText": os.environ.get("BODY", "SMail A01 live check"),
}))
PY
)"
    call POST /api/v1/mails "$body"
    ;;
  disconnect)
    need ACCOUNT_ID
    call DELETE "/api/v1/mail-accounts/$ACCOUNT_ID"
    ;;
  *)
    cat <<'EOF'
Usage: provider-live-check.sh <test|bind|list|sync|send|disconnect>

Required: TOKEN, EMAIL, SECRET for test/bind; ACCOUNT_ID for sync/send/disconnect;
          SEND_TO for send.
Optional: BASE_URL, PROVIDER (default CUSTOM), PRESET, IMAP_HOST, IMAP_PORT,
          IMAP_SECURITY, SMTP_HOST, SMTP_PORT, SMTP_SECURITY, SUBJECT, BODY.

Examples:
  TOKEN=... EMAIL=me@example.net SECRET=... PROVIDER=CUSTOM \
    IMAP_HOST=imap.example.net SMTP_HOST=smtp.example.net \
    ./provider-live-check.sh test
  TOKEN=... ACCOUNT_ID=42 ./provider-live-check.sh sync
EOF
    ;;
esac
