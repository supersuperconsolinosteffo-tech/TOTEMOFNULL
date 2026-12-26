#!/usr/bin/env bash
# Starts a headless Paper server with Citizens, WorldEdit and TotemOfNull, waits for it to finish
# enabling, asks it to stop, then checks the log for plugin-loading failures.
# Usage: scripts/smoke-test.sh <server-dir>   (expects paper.jar and plugins/ inside it)
set -u
SERVER_DIR="${1:?server directory required}"
cd "$SERVER_DIR" || exit 1
echo "eula=true" > eula.txt
printf 'online-mode=false\nspawn-protection=0\nlevel-type=flat\ngenerate-structures=false\n' > server.properties
mkfifo stdin.fifo
java -Xms1G -Xmx2G -jar paper.jar --nogui < stdin.fifo > server.log 2>&1 &
SERVER_PID=$!
exec 3>stdin.fifo

for _ in $(seq 1 240); do
  if grep -qE 'Done \([0-9.]+s\)!' server.log; then break; fi
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then break; fi
  sleep 2
done

if grep -qE 'Done \([0-9.]+s\)!' server.log; then
  sleep 5
  echo "stop" >&3
else
  echo "Server did not finish starting in time." >&2
  kill "$SERVER_PID" 2>/dev/null
fi
exec 3>&-
wait "$SERVER_PID"
SERVER_EXIT=$?
echo "server exit code: ${SERVER_EXIT}"

echo "----- relevant server log lines -----"
grep -E 'TotemOfNull|Citizens|WorldEdit|FastAsyncWorldEdit|Restored|Done \(' server.log | head -80

FAILED=0
if ! grep -q 'TotemOfNull enabled' server.log; then
  echo "FAIL: TotemOfNull did not report 'enabled'." >&2; FAILED=1
fi
if grep -qE 'Error occurred while enabling TotemOfNull|Could not load .*TotemOfNull|Missing or disabled dependencies|Citizens is required' server.log; then
  echo "FAIL: TotemOfNull reported a loading or dependency error." >&2; FAILED=1
fi
if grep -qE 'NullPointerException|IllegalStateException.*TotemOfNull' server.log; then
  echo "FAIL: exception raised by TotemOfNull during startup." >&2; FAILED=1
fi
if grep -q 'TotemOfNull disabled' server.log; then
  echo "OK: TotemOfNull disabled cleanly on shutdown."
else
  echo "FAIL: TotemOfNull did not shut down cleanly." >&2; FAILED=1
fi
echo "::error title=server-exit::exit code ${SERVER_EXIT:-unknown} failed=${FAILED}"
if [ "$FAILED" -ne 0 ]; then
  # Publish the diagnostic lines as annotations so the failure is readable without the artifact.
  # Pack the tail into a few multi-line annotations (GitHub keeps only a limited number per step).
  python3 - <<'PY'
import re
noise = ('ResponseProcessCookies', 'Downloading https://', 'Loaded library', 'No key layers')
lines = [l[:300] for l in open('server.log', encoding='utf-8', errors='replace').read().splitlines()
         if not any(n in l for n in noise)][-90:]
text = '\n'.join(lines)
def esc(t):
    return t.replace('%', '%25').replace('\r', '%0D').replace('\n', '%0A')
size = 2800
for i in range(0, len(text), size):
    print('::error title=SRV-' + str(i // size) + '::' + esc(text[i:i + size]))
PY
fi
exit $FAILED
