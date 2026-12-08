#!/usr/bin/env bash
# Unprivileged acceptance runner for a freshly built JAR; throws away fixture data.
set -euo pipefail
umask 077
repo="$(cd -- "$(dirname -- "$0")/../.." && pwd)"
temp="$(mktemp -d ${TMPDIR:-/tmp}/aibot-unified-qa.XXXXXX)"
port="${AIBOT_QA_PORT:-18080}"
office_python="${AIBOT_QA_OFFICE_PYTHON:-python3}"
java_bin="${JAVA_HOME:+$JAVA_HOME/bin/}java"
jar="${AIBOT_QA_JAR:-$repo/aibot-agent-server/target/aibot-agent-server-0.2.0.jar}"
test -s "$jar" || { echo "Build the Agent Web frontend and JAR first"; exit 1; }
pids=()
cleanup(){ (("${#pids[@]}" == 0)) || kill "${pids[@]}" 2>/dev/null || true; wait 2>/dev/null || true; rm -rf -- "$temp"; }
trap cleanup EXIT
token="$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')"
export AIBOT_WORKSTATION_TEST_EVIDENCE=1
(cd "$repo/office-workstation"; AIBOT_WS_DESKTOP=0 AIBOT_WS_DATA="$temp/office-data" AIBOT_WS_TOKEN="$token" exec "$office_python" -m app.launch) >"$temp/office.log" 2>&1 &
pids+=($!)
for i in {1..120}; do
  office_port="$(awk -F= '/^WORKSTATION_PORT=[0-9]+$/{print $2}' "$temp/office.log")"
  if [[ "${office_port:-}" =~ ^[0-9]+$ ]] && curl -fsS --noproxy '*' "http://127.0.0.1:$office_port/_alive" >/dev/null 2>&1; then break; fi
  if ! kill -0 "${pids[0]}" 2>/dev/null; then cat "$temp/office.log"; exit 1; fi
  sleep .25
done
curl -fsS --noproxy '*' "http://127.0.0.1:${office_port:?Office worker unavailable}/_alive" >/dev/null
AIBOT_OFFICE_ORIGIN="http://127.0.0.1:$office_port" AIBOT_OFFICE_TOKEN="$token" AIBOT_DATA_DIR="$temp/agent-data" SERVER_PORT="$port"   "$java_bin" -Djava.awt.headless=true -jar "$jar" >"$temp/agent.log" 2>&1 &
pids+=($!)
for i in {1..120}; do
  if curl -fsS --noproxy '*' "http://127.0.0.1:$port/api/office/status" >/dev/null 2>&1; then break; fi
  if ! kill -0 "${pids[1]}" 2>/dev/null; then cat "$temp/agent.log"; exit 1; fi
  sleep .25
done
curl -fsS --noproxy '*' "http://127.0.0.1:$port/api/office/status"
echo
AIBOT_UI_URL="http://127.0.0.1:$port" node "$repo/tests/unified/browser-acceptance.cjs"
