#!/usr/bin/env bash
# Runs MomentumDesk in the foreground with the JVM (test) build of the backend: the jar on a GraalVM JDK. Builds much
# faster than the native release image. Logs of all services stream to the terminal; Ctrl+C stops everything
# (including the users' IBKR gateway containers). Does not change .env; `docker compose up -d` runs native again.
#
#   ./run-jvm.sh            build (if changed) and run
#   ./run-jvm.sh --no-build run without rebuilding
set -euo pipefail
cd "$(dirname "$0")"

red=$'\e[31m'; green=$'\e[32m'; bold=$'\e[1m'; off=$'\e[0m'
[ -t 1 ] || { red=; green=; bold=; off=; }
fail() { printf '%sError:%s %s\n' "$red" "$off" "$*" >&2; exit 1; }

docker info >/dev/null 2>&1 || fail "Docker is not running."
[ -f .env ] || fail "not set up yet: run ./setup.sh first"
[ -s secrets/credentials_key ] && [ -s secrets/gateway_manager_token ] \
  || fail "secrets/ is missing or incomplete: run ./setup.sh once (it creates the files and moves the key out of .env)"

build=(--build)
case "${1:-}" in
  --no-build) build=() ;;
  "") ;;
  *) fail "unknown option '$1' (use --no-build)" ;;
esac

# IBKR gateways are started by the gateway manager, not by compose: remove them too when we stop
stop_gateways() {
  local ids
  ids=$(docker ps -aq --filter label=momentumdesk.gateway 2>/dev/null || true)
  [ -n "$ids" ] && docker rm -f $ids >/dev/null 2>&1 && printf 'Stopped the IBKR gateway containers.\n'
  return 0
}
trap stop_gateways EXIT

export BACKEND_BUILD=jvm
port=$(grep -E '^HTTP_PORT=' .env | cut -d= -f2 || true)
printf '%sRunning with the JVM backend%s (momentumdesk-backend:jvm) on %shttp://localhost:%s%s · Ctrl+C stops\n\n' \
  "$bold" "$off" "$green" "${port:-4217}" "$off"
# foreground, not detached: logs stream here; Ctrl+C makes compose stop all containers
# (${build[@]+…}: an empty array would abort under `set -u` in macOS' bash 3.2)
docker compose up ${build[@]+"${build[@]}"}
