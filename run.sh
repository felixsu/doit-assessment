#!/usr/bin/env bash
# Starts the whole demo with one command: the PBC, Postgres and the fake Salesforce and HubSpot
# APIs, all in Docker. Then prints where to look and how to log in.
#
#   ./run.sh          build and start from a clean state
#   ./run.sh reset    put the running demo back to its seeded state (same as the Debugger's button)
#   ./run.sh stop     stop and remove everything
#   ./run.sh logs     follow the PBC's logs
#
# Needs only Docker with Compose v2. Busy host ports are skipped automatically; to pin one, set
# CIL_PORT, CIL_DB_PORT, CIL_SALESFORCE_PORT or CIL_HUBSPOT_PORT.
set -euo pipefail
cd "$(dirname "$0")"

GUEST_USER="${CIL_GUEST_USER:-guest}"
GUEST_PASSWORD="${CIL_GUEST_PASSWORD:-guest}"

die() { echo "Error: $*" >&2; exit 1; }

command -v docker >/dev/null 2>&1 || die "Docker is required: https://docs.docker.com/get-docker/"
docker info >/dev/null 2>&1 || die "Docker is installed but not running. Start Docker and try again."
docker compose version >/dev/null 2>&1 || die "Docker Compose v2 ('docker compose') is required."
command -v curl >/dev/null 2>&1 || die "curl is required."

case "${1:-up}" in
  up) ;;
  stop | down) docker compose down -v --remove-orphans; exit 0 ;;
  logs) docker compose logs -f app; exit 0 ;;
  reset)
    APP=$(docker compose port app 8080 2>/dev/null || true)
    [ -n "$APP" ] || die "the demo is not running. Start it with ./run.sh"
    RESULT=$(curl -s -X POST "http://localhost:${APP##*:}/internal/demo/reset" || true)
    case "$RESULT" in
      *'"ok":true'*) echo "Demo reset: PBC tables emptied, fake Salesforce and HubSpot back to their seed data." ;;
      *) die "reset did not complete: ${RESULT:-no answer from the PBC}" ;;
    esac
    exit 0 ;;
  *) echo "Usage: ./run.sh [up|reset|stop|logs]" >&2; exit 2 ;;
esac

# Start from a clean state, and free the ports a previous run may hold.
docker compose down -v --remove-orphans >/dev/null 2>&1 || true

TAKEN=" "
port_busy() {
  case "$TAKEN" in *" $1 "*) return 0 ;; esac
  (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null
}
# Uses the variable's value if set; otherwise the first free port from the default upward.
choose_port() {
  local name=$1 port=$2
  if [ -n "${!name:-}" ]; then
    port=${!name}
  else
    while port_busy "$port"; do port=$((port + 1)); done
  fi
  TAKEN="$TAKEN$port "
  export "$name=$port"
}
choose_port CIL_PORT 8080
choose_port CIL_DB_PORT 5432
choose_port CIL_SALESFORCE_PORT 3001
choose_port CIL_HUBSPOT_PORT 3002

echo "Building and starting (the first run downloads images and dependencies, a few minutes)..."
docker compose up -d --build

BASE="http://localhost:$CIL_PORT"
printf "Waiting for the PBC to start"
for _ in $(seq 1 90); do
  if [ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/login" || true)" = "200" ]; then
    READY=1
    break
  fi
  if ! docker compose ps --status running --services | grep -qx app; then
    echo
    docker compose logs --tail 40 app
    die "the PBC container stopped. Logs above."
  fi
  printf "."
  sleep 2
done
echo
[ "${READY:-0}" = "1" ] || { docker compose logs --tail 40 app; die "the PBC did not answer on $BASE within 3 minutes."; }

cat <<EOF

  Customer Identity & Lifecycle PBC is running.

  Operator dashboard   $BASE
  Login                $GUEST_USER / $GUEST_PASSWORD
  Debugger             $BASE/debug   (trigger Salesforce and HubSpot events, cause an outage, reset)

  Canonical API        $BASE/v1/organizations?domain=acme.com
  Fake Salesforce      http://localhost:$CIL_SALESFORCE_PORT
  Fake HubSpot         http://localhost:$CIL_HUBSPOT_PORT/crm/v3/objects/companies/1001

  Try it: in the Debugger, move Acme's opportunity to "Closed Won", then open its record history.
  The same triggers work from curl; scenarios are listed in README.md.

  Start over:       ./run.sh reset   (or "Reset everything" in the Debugger)
  Stop everything:  ./run.sh stop

EOF
