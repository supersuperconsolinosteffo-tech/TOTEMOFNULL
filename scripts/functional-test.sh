#!/usr/bin/env bash
# Runs the TotemOfNull functional harness on a real Paper server in three phases:
#   1. create an army and NPCs, check Citizens/equipment/friendly fire/totem identity, stop;
#   2. restart, check restored NPCs and army, run the Void Link, stop;
#   3. restart, check that the Void Link persisted.
# Requires: server-deps/ (paper.jar, Citizens.jar, Sentinel.jar), target/TotemOfNull.jar, Maven.
# Exit code is non-zero on any FAIL, a missing phase completion, or a server that does not stop.
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 1
SERVER="$ROOT/server-functional"
PHASE_TIMEOUT="${PHASE_TIMEOUT:-300}"
RESULTS="$ROOT/functional-results.txt"
PLUGIN_DIR="$SERVER/plugins/TotemOfNullFunctionalTest"
FAILED=0

fail() { echo "::error title=functional::$1"; FAILED=1; }

[ -f server-deps/paper.jar ] || { fail "server-deps/paper.jar missing"; exit 1; }
[ -f target/TotemOfNull.jar ] || { fail "target/TotemOfNull.jar missing; run mvn package first"; exit 1; }

# Build the harness against the same classpath as the plugin.
mvn -B -q dependency:build-classpath -Dmdep.outputFile="$ROOT/target/ft-classpath.txt" -Dmdep.includeScope=provided \
  || { fail "could not resolve the Maven classpath"; exit 1; }
rm -rf target/ft-classes && mkdir -p target/ft-classes
javac -encoding UTF-8 --release 21 -d target/ft-classes -cp "$(cat target/ft-classpath.txt):target/TotemOfNull.jar" \
  $(find functional-tests/src -name '*.java') > target/ft-javac.log 2>&1 \
  || { python3 scripts/ci/annotate-log.py target/ft-javac.log ft-javac 200; fail "harness compilation failed"; exit 1; }
cp functional-tests/plugin.yml target/ft-classes/
HARNESS_JAR="$ROOT/target/TotemOfNullFunctionalTest.jar"
(cd target/ft-classes && jar cf "$HARNESS_JAR" .) || { fail "harness jar failed"; exit 1; }

# Fresh server directory with the pinned runtime.
rm -rf "$SERVER" && mkdir -p "$SERVER/plugins" "$PLUGIN_DIR"
cp server-deps/paper.jar "$SERVER/paper.jar"
cp server-deps/Citizens.jar "$SERVER/plugins/Citizens.jar"
cp server-deps/Sentinel.jar "$SERVER/plugins/Sentinel.jar"
cp target/TotemOfNull.jar "$SERVER/plugins/TotemOfNull.jar"
cp "$HARNESS_JAR" "$SERVER/plugins/TotemOfNullFunctionalTest.jar"
echo "eula=true" > "$SERVER/eula.txt"
printf 'online-mode=false\nspawn-protection=0\nlevel-type=flat\ngenerate-structures=false\nview-distance=4\n' > "$SERVER/server.properties"

run_phase() {
  local n="$1"
  echo "$n" > "$PLUGIN_DIR/phase"
  (
    cd "$SERVER" || exit 1
    # Keeps stdin open; the harness shuts the server down itself when the phase finishes.
    tail -f /dev/null | java -Xms1G -Xmx2G -jar paper.jar --nogui > "server-phase$n.log" 2>&1
  ) &
  local pid=$!
  local waited=0
  while [ "$waited" -lt "$PHASE_TIMEOUT" ]; do
    if grep -q "FT_SUITE_COMPLETE phase=$n " "$SERVER/server-phase$n.log" 2>/dev/null; then break; fi
    if ! kill -0 "$pid" 2>/dev/null; then break; fi
    sleep 2
    waited=$((waited + 2))
  done
  local stopped=0
  for _ in $(seq 1 60); do
    if ! kill -0 "$pid" 2>/dev/null; then stopped=1; break; fi
    sleep 1
  done
  if [ "$stopped" = 0 ]; then
    fail "phase $n: server did not stop after the harness finished; killing it"
    pkill -f "paper.jar --nogui" 2>/dev/null
  fi
  wait "$pid" 2>/dev/null
  if ! grep -q "FT_SUITE_COMPLETE phase=$n " "$SERVER/server-phase$n.log"; then
    fail "phase $n: harness did not report completion"
  fi
  grep -o 'FT|.*' "$SERVER/server-phase$n.log" > "$ROOT/ft-phase$n.txt" || true
  # Surface the Citizens and TotemOfNull lifecycle lines (restore, stale records, errors) for diagnosis.
  grep -E '\[(TotemOfNull|TotemOfNullFunctionalTest)\]|\[Citizens\]|ERROR|WARN\]: .*(Stale|Citizens|Restored|restore)|Exception|Caused by' \
    "$SERVER/server-phase$n.log" | grep -v 'No key layers' | head -80 > "$ROOT/ft-log-phase$n.txt" || true
  python3 scripts/ci/annotate-log.py "$ROOT/ft-log-phase$n.txt" "server-phase$n" 80 || true
}

: > "$RESULTS"
for n in 1 2 3; do
  run_phase "$n"
  cat "$ROOT/ft-phase$n.txt" >> "$RESULTS"
done

PASS=$(grep -c '|PASS|' "$RESULTS")
FAIL=$(grep -c '|FAIL|' "$RESULTS")
NOT=$(grep -c '|NOT_TESTED|' "$RESULTS")
echo "Functional checks: PASS=$PASS FAIL=$FAIL NOT_TESTED=$NOT"
echo "::notice title=functional::PASS=$PASS FAIL=$FAIL NOT_TESTED=$NOT"
grep '|FAIL|' "$RESULTS" | sed 's/%/%25/g' | while IFS= read -r line; do echo "::error title=ft-fail::${line:0:300}"; done
if [ "$FAIL" -gt 0 ]; then fail "$FAIL functional check(s) failed"; fi
[ "$PASS" -gt 0 ] || fail "no functional checks passed; harness produced no results"
exit $FAILED
