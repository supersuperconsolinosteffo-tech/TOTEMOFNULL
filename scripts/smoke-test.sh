#!/usr/bin/env bash
# Starts a headless Paper server with Citizens, Sentinel and TotemOfNull (WorldEdit is a soft dependency and not installed) and verifies from the log that
# every plugin enabled, that nothing disabled TotemOfNull, and that the server shut down cleanly.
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

for _ in $(seq 1 300); do
  if grep -qE 'Done \([0-9.]+s\)!' server.log; then break; fi
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then break; fi
  sleep 2
done

STARTED=0
if grep -qE 'Done \([0-9.]+s\)!' server.log; then
  STARTED=1
  sleep 5
  echo "stop" >&3
else
  echo "Server did not finish starting." >&2
  kill "$SERVER_PID" 2>/dev/null
fi
exec 3>&-
wait "$SERVER_PID"
SERVER_EXIT=$?

FAILED=0
fail() { echo "::error title=smoke::$1"; FAILED=1; }
ok()   { echo "::notice title=smoke::$1"; }

[ "$STARTED" = 1 ] && ok "Server finished startup" || fail "Server did not finish startup"
for p in Citizens Sentinel TotemOfNull; do
  if grep -qE "\[$p\] Enabling $p|Enabling $p v" server.log; then ok "$p enabling"; else fail "$p was not enabled"; fi
done
grep -q 'TotemOfNull enabled' server.log && ok "TotemOfNull reported enabled" || fail "TotemOfNull did not report enabled"
ERR_PATTERN='Error occurred while enabling|Could not load .*(TotemOfNull|Citizens|Sentinel)|Unknown/missing dependency|Failed to load plugin|Exception in thread "main"'
if grep -E "$ERR_PATTERN" server.log > errors.txt; then
  fail "enable or dependency error present in server log"
  head -5 errors.txt | sed 's/%/%25/g; s/\r/%0D/g' | while IFS= read -r line; do echo "::notice title=error-line::${line:0:300}"; done
fi
grep -q 'TotemOfNull disabled' server.log && ok "TotemOfNull shut down cleanly" || fail "TotemOfNull did not shut down cleanly"
ok "server exit code: ${SERVER_EXIT}"

# Publish the key lines so the outcome is readable from the check-run API.
grep -E 'Enabling|Enabled|enabled|disabled|Error occurred|Exception' server.log | grep -v 'No key layers' | tail -40 \
  | sed 's/%/%25/g; s/\r/%0D/g' | while IFS= read -r line; do echo "::notice title=server-key-lines::${line:0:300}"; done | head -10
python3 "$OLDPWD/scripts/ci/annotate-log.py" server.log server-log 120 2>/dev/null || true
exit $FAILED
