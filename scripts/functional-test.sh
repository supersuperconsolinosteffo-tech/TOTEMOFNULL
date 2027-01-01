#!/usr/bin/env bash
# Runs the TotemOfNull functional harness on a real Paper server.
#   Phases 1-4 run on one data directory (server-functional/):
#     1. army A (3 units), army B (2 units), isolation checks with inter-army hostility ON, command checks,
#        a chunk-ticket movement check, then army B is deleted; stop;
#     2. restart, check restored units and army A, run the Void Link, stop;
#     3. restart, check that the Void Link persisted; stop;
#     4. config changed to inter-army-hostility: false; two fresh armies; isolation checks with hostility OFF; stop.
#   Phase 5 runs on a fresh directory (server-live/) with a real client (scripts/ci/test-player, Mineflayer over the
#     Minecraft protocol). The client joins as a real Player; the harness drives it and checks server-side effects.
#   Phase 6 runs on a fresh directory (server-behaviour/): FOLLOW, PASSIVE, REGROUP, combat interruption and GUARD with
#     real movement samples; it leaves the army in GUARD and stops the server.
#   Phase 7 restarts the same directory and checks that the army, its guard point and guard behaviour were restored.
#   Phase 11 runs on a fresh directory (server-construction/) with two real leaders, the .schem fixtures in
#     functional-tests/schematics/ copied into plugins/TotemOfNull/schematics, and physical NPC construction checked
#     block by block in the world.
# Requires: server-deps/ (paper.jar, Citizens.jar, Sentinel.jar), target/TotemOfNull.jar, Maven, and for phase 5
#   Node.js 22 with `npm ci` already run in scripts/ci/test-player.
# Exit code is non-zero on any FAIL, a missing phase completion, a check-count mismatch, or a server that does not stop.
# Outputs: functional-results.txt (all FT lines), functional-summary.txt (totals), ft-phase<n>.txt, ft-log-phase<n>.txt
# (full filtered server log), server-*/server-phase<n>.log (complete server log), server-live/bot.log (client log).
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 1
SERVER_MAIN="$ROOT/server-functional"
SERVER_LIVE="$ROOT/server-live"
SERVER_BEHAVIOUR="$ROOT/server-behaviour"
SERVER_MULTI="$ROOT/server-multi"
SERVER_TOTEM_DESTROYED="$ROOT/server-totem-destroyed"
SERVER_ADMIN_RECALL="$ROOT/server-admin-recall"
SERVER_CONSTRUCTION="$ROOT/server-construction"
SERVER_LIFECYCLE_COMBAT="$ROOT/server-lifecycle-combat"
SERVER_LIFECYCLE_REASSIGN="$ROOT/server-lifecycle-reassign"
SERVER_RESTART="$ROOT/server-restart"
SERVER_FORMATION="$ROOT/server-formation"
SERVER_PRECISION_020="$ROOT/server-precision-020"
SERVER_PRECISION_010="$ROOT/server-precision-010"
SERVER_PRECISION_005="$ROOT/server-precision-005"
SERVER_PRECISION_025="$ROOT/server-precision-025"
PHASE_TIMEOUT="${PHASE_TIMEOUT:-300}"
LIVE_TIMEOUT="${LIVE_TIMEOUT:-480}"
RESULTS="$ROOT/functional-results.txt"
SUMMARY="$ROOT/functional-summary.txt"
# Phase 17 is the formation acceptance run: five leader moves at the shipped defaults (stop-margin 0.10, final-speed 1.00),
# with the 2.45 minimum-spacing threshold. Phases 18-20 are the margin and speed sweep (experiments, off by default).
# Run them with PHASES="18 19 20" to repeat the sweep.
PHASES="${PHASES:-1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17}"
CONFIG_MAIN="$SERVER_MAIN/plugins/TotemOfNull/config.yml"
FAILED=0

fail() { echo "::error title=functional::$1"; FAILED=1; }

# Directory that holds a phase's server, log and plugin data.
phase_dir() {
  case "$1" in
    5) echo "$SERVER_LIVE" ;;
    6|7) echo "$SERVER_BEHAVIOUR" ;;
    8) echo "$SERVER_MULTI" ;;
    9) echo "$SERVER_TOTEM_DESTROYED" ;;
    10) echo "$SERVER_ADMIN_RECALL" ;;
    11) echo "$SERVER_CONSTRUCTION" ;;
    12) echo "$SERVER_LIFECYCLE_COMBAT" ;;
    13) echo "$SERVER_LIFECYCLE_REASSIGN" ;;
    14|15) echo "$SERVER_RESTART" ;;
    16) echo "$SERVER_FORMATION" ;;
    17) echo "$SERVER_PRECISION_020" ;;
    18) echo "$SERVER_PRECISION_010" ;;
    19) echo "$SERVER_PRECISION_005" ;;
    20) echo "$SERVER_PRECISION_025" ;;
    *) echo "$SERVER_MAIN" ;;
  esac
}

# Phases that run a real client.
needs_client() { case "$1" in 5|6|7|8|9|10|11|12|13|14|15|16|17|18|19|20) return 0 ;; *) return 1 ;; esac; }

# Phase 8 leaders: one real client process per leader, each with its own control directory.
MULTI_LEADERS="FtLeaderA FtLeaderB FtLeaderC"
# Phase 10 adds an administrator (granted totemofnull.admin through Bukkit) and a plain player (no grant).
ADMIN_CLIENTS="FtAdmin FtPlain"

[ -f server-deps/paper.jar ] || { fail "server-deps/paper.jar missing"; exit 1; }
[ -f target/TotemOfNull.jar ] || { fail "target/TotemOfNull.jar missing; run mvn package first"; exit 1; }
command -v node >/dev/null 2>&1 || { fail "node is required for the phase 5 test client"; exit 1; }
[ -d scripts/ci/test-player/node_modules/mineflayer ] || { fail "scripts/ci/test-player: run npm ci first"; exit 1; }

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
prepare_server() {
  local dir="$1"
  rm -rf "$dir" && mkdir -p "$dir/plugins/TotemOfNullFunctionalTest"
  cp server-deps/paper.jar "$dir/paper.jar"
  cp server-deps/Citizens.jar "$dir/plugins/Citizens.jar"
  cp server-deps/Sentinel.jar "$dir/plugins/Sentinel.jar"
  cp target/TotemOfNull.jar "$dir/plugins/TotemOfNull.jar"
  cp "$HARNESS_JAR" "$dir/plugins/TotemOfNullFunctionalTest.jar"
  echo "eula=true" > "$dir/eula.txt"
  # enforce-secure-profile=false: the offline-mode test client has no signed profile, so chat commands must not be refused.
  printf 'online-mode=false\nenforce-secure-profile=false\nspawn-protection=0\nlevel-type=flat\ngenerate-structures=false\nview-distance=4\n' > "$dir/server.properties"
}
prepare_server "$SERVER_MAIN"

# Writes a fresh plugin config with totem.void-link-mode set to the given mode. The default config is taken from the
# built jar, so only that one value differs from the shipped defaults. Fails if the key is not found exactly once.
set_void_link_mode() {
  local cfg="$1/plugins/TotemOfNull/config.yml"
  mkdir -p "$(dirname "$cfg")"
  python3 - "$cfg" "$2" <<'PY' || return 1
import re, sys, zipfile
cfg, mode = sys.argv[1], sys.argv[2]
text = zipfile.ZipFile('target/TotemOfNull.jar').read('config.yml').decode('utf-8')
new, count = re.subn(r'(?m)^(\s*void-link-mode:)\s*\S+', r'\g<1> ' + mode, text)
if count != 1:
    sys.exit(1)
open(cfg, 'w', encoding='utf-8').write(new)
PY
}

# Writes a fresh plugin config with one formation key (stop-margin or final-speed) set to the given value. The default
# config is taken from the built jar, so only that one value differs from the shipped defaults.
set_formation_value() {
  local cfg="$1/plugins/TotemOfNull/config.yml"
  mkdir -p "$(dirname "$cfg")"
  python3 - "$cfg" "$2" "$3" <<'PY' || return 1
import re, sys, zipfile
cfg, key, value = sys.argv[1], sys.argv[2], sys.argv[3]
text = zipfile.ZipFile('target/TotemOfNull.jar').read('config.yml').decode('utf-8')
new, count = re.subn(r'(?m)^(\s*' + re.escape(key) + r':)\s*\S+', r'\g<1> ' + value, text)
if count != 1:
    sys.exit(1)
open(cfg, 'w', encoding='utf-8').write(new)
PY
}

wait_for_port() {
  local waited=0
  while [ "$waited" -lt 120 ]; do
    if (exec 3<>/dev/tcp/127.0.0.1/25565) 2>/dev/null; then return 0; fi
    sleep 1
    waited=$((waited + 1))
  done
  return 1
}

BOT_PID=""
stop_bot() {
  for pid in $BOT_PID; do
    if kill -0 "$pid" 2>/dev/null; then
      kill "$pid" 2>/dev/null
      sleep 1
      kill -9 "$pid" 2>/dev/null
    fi
  done
  BOT_PID=""
}

run_phase() {
  local n="$1"
  local dir
  dir="$(phase_dir "$n")"
  local plugin_dir="$dir/plugins/TotemOfNullFunctionalTest"
  local log="$dir/server-phase$n.log"
  local timeout="$PHASE_TIMEOUT"
  if [ "$n" = "5" ]; then
    prepare_server "$SERVER_LIVE"
    timeout="$LIVE_TIMEOUT"
  fi
  if [ "$n" = "6" ]; then
    # Fresh directory for the behaviour run; phase 7 reuses it so the restart restores what phase 6 saved.
    prepare_server "$SERVER_BEHAVIOUR"
    # Natural hostile spawns would attack the unarmoured leader during the long run and kill him (the client then
    # respawns at world spawn). Zombies created by the harness are not affected by this setting.
    printf 'spawn-monsters=false\n' >> "$SERVER_BEHAVIOUR/server.properties"
    timeout="$LIVE_TIMEOUT"
  fi
  if [ "$n" = "8" ]; then
    # Fresh directory: three armies are created here and the phase ends with army C removed.
    prepare_server "$SERVER_MULTI"
    timeout="$LIVE_TIMEOUT"
  fi
  if [ "$n" = "9" ]; then
    # Fresh directory configured for TOTEM_DESTROYED; the mode is fixed before the server reads its config.
    prepare_server "$SERVER_TOTEM_DESTROYED"
    set_void_link_mode "$SERVER_TOTEM_DESTROYED" TOTEM_DESTROYED || { fail "phase 9: could not set void-link-mode"; return; }
    timeout="$LIVE_TIMEOUT"
  fi
  if [ "$n" -ge 17 ] && [ "$n" -le 20 ]; then
    # Formation precision: a fresh directory per formation.stop-margin. Everything else is identical.
    local margin speed
    case "$n" in
      17) margin=0.10; speed=1.00 ;;
      18) margin=0.05; speed=0.30 ;;
      19) margin=0.10; speed=0.15 ;;
      20) margin=0.05; speed=0.15 ;;
    esac
    prepare_server "$dir"
    set_formation_value "$dir" stop-margin "$margin" || { fail "phase $n: could not set formation.stop-margin"; return; }
    set_formation_value "$dir" final-speed "$speed" || { fail "phase $n: could not set formation.final-speed"; return; }
    timeout="$LIVE_TIMEOUT"
  fi
  if [ "$n" = "10" ]; then
    # Fresh directory configured for ADMIN_RECALL.
    prepare_server "$SERVER_ADMIN_RECALL"
    set_void_link_mode "$SERVER_ADMIN_RECALL" ADMIN_RECALL || { fail "phase 10: could not set void-link-mode"; return; }
    timeout="$LIVE_TIMEOUT"
  fi
  if [ "$n" = "11" ]; then
    # Fresh directory with the construction schematics. The default configuration is used (ACTIVATION_ONLY).
    prepare_server "$SERVER_CONSTRUCTION"
    mkdir -p "$SERVER_CONSTRUCTION/plugins/TotemOfNull/schematics"
    cp functional-tests/schematics/*.schem "$SERVER_CONSTRUCTION/plugins/TotemOfNull/schematics/" || { fail "phase 11: could not copy schematics"; return; }
    timeout="$LIVE_TIMEOUT"
  fi
  if [ "$n" = "12" ] || [ "$n" = "13" ] || [ "$n" = "14" ]; then
    # Fresh directories with the construction schematics. Phase 14 saves a partial build; phase 15 reuses its directory.
    prepare_server "$dir"
    mkdir -p "$dir/plugins/TotemOfNull/schematics"
    cp functional-tests/schematics/*.schem "$dir/plugins/TotemOfNull/schematics/" || { fail "phase $n: could not copy schematics"; return; }
    timeout="$LIVE_TIMEOUT"
  fi
  if [ "$n" = "15" ]; then
    # Restart of phase 14's directory: the saved army, session and progress must be restored from disk.
    timeout="$LIVE_TIMEOUT"
    [ -f "$dir/plugins/TotemOfNullFunctionalTest/restart-state.txt" ] || fail "phase 15: no restart state written by phase 14 in $dir"
  fi
  if [ "$n" = "16" ]; then
    # Fresh directory for the visual identity and formation run. Natural hostile spawns are disabled as in phase 6;
    # the harness creates its own zombies. The default configuration is used (ACTIVATION_ONLY, no skin).
    prepare_server "$SERVER_FORMATION"
    printf 'spawn-monsters=false\n' >> "$SERVER_FORMATION/server.properties"
    timeout="$LIVE_TIMEOUT"
  fi
  if [ "$n" = "7" ]; then
    timeout="$LIVE_TIMEOUT"
    [ -d "$SERVER_BEHAVIOUR/plugins/TotemOfNull/data" ] || fail "phase 7: no saved data from phase 6 in $SERVER_BEHAVIOUR"
  fi
  echo "$n" > "$plugin_dir/phase"
  if [ "$n" -ge 8 ]; then
    # Each phase starts its clients from an empty control directory (stale command state from a previous run is removed).
    rm -rf "$plugin_dir/clients"
  fi
  if needs_client "$n"; then
    # A client that starts before the harness resets its files would read the previous phase's command file and
    # advance its command counter past this phase's ids. Remove them before the server and client start.
    rm -f "$plugin_dir/bot-cmd.json" "$plugin_dir/bot-cmd.json.tmp" "$plugin_dir/bot-ack.json"
  fi
  if [ "$n" = "4" ]; then
    # Phase 4 runs with inter-army hostility disabled. The config is written by the plugin on phase 1 start.
    if [ -f "$CONFIG_MAIN" ] && [ "$(grep -c '^  inter-army-hostility: true' "$CONFIG_MAIN")" = "1" ]; then
      sed -i 's/^  inter-army-hostility: true/  inter-army-hostility: false/' "$CONFIG_MAIN"
      echo "config: inter-army-hostility set to false for phase 4"
    else
      fail "phase 4: could not set combat.inter-army-hostility to false in $CONFIG_MAIN"
      return
    fi
  fi
  (
    cd "$dir" || exit 1
    # Keeps stdin open; the harness shuts the server down itself when the phase finishes.
    tail -f /dev/null | java -Xms1G -Xmx2G -jar paper.jar --nogui > "server-phase$n.log" 2>&1
  ) &
  local pid=$!
  if needs_client "$n"; then
    if wait_for_port; then
      if [ "$n" = "8" ] || [ "$n" = "9" ] || [ "$n" = "10" ] || [ "$n" = "11" ] || [ "$n" = "12" ] || [ "$n" = "13" ] || [ "$n" = "14" ] || [ "$n" = "15" ]; then
        clients="$MULTI_LEADERS"
        if [ "$n" = "10" ]; then clients="$MULTI_LEADERS $ADMIN_CLIENTS"; fi
        if [ "$n" = "11" ]; then clients="FtLeaderA FtLeaderB"; fi
        if [ "$n" -ge 12 ]; then clients="FtLeaderA"; fi
        for name in $clients; do
          mkdir -p "$plugin_dir/clients/$name"
          (
            cd "$ROOT" || exit 1
            node scripts/ci/test-player/test-player.js --host 127.0.0.1 --port 25565 --username "$name" \
              --dir "$plugin_dir/clients/$name" > "$dir/bot-$name.log" 2>&1
          ) &
          BOT_PID="$BOT_PID $!"
        done
      else
        (
          cd "$ROOT" || exit 1
          node scripts/ci/test-player/test-player.js --host 127.0.0.1 --port 25565 --username FtLeader \
            --dir "$plugin_dir" > "$dir/bot.log" 2>&1
        ) &
        BOT_PID=$!
      fi
    else
      fail "phase $n: server port 25565 never opened"
    fi
  fi
  local waited=0
  while [ "$waited" -lt "$timeout" ]; do
    if grep -q "FT_SUITE_COMPLETE phase=$n " "$log" 2>/dev/null; then break; fi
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
  stop_bot
  local completion
  completion=$(grep -o "FT_SUITE_COMPLETE phase=$n .*" "$log" | tail -1)
  if [ -z "$completion" ]; then
    fail "phase $n: harness did not report completion"
  fi
  grep -o 'FT|.*' "$log" > "$ROOT/ft-phase$n.txt" || true
  # Full filtered server log: Citizens, TotemOfNull, harness, errors and warnings. No line limit.
  grep -E '\[(TotemOfNull|TotemOfNullFunctionalTest)\]|\[Citizens\]|ERROR|WARN|Exception|Caused by|FT_SUITE' \
    "$log" | grep -v 'No key layers' > "$ROOT/ft-log-phase$n.txt" || true
  # Every check the harness ran must be in the results, so a check cannot disappear silently.
  local reported ft_lines
  reported=$(echo "$completion" | grep -o 'checks=[0-9]*' | cut -d= -f2)
  ft_lines=$(grep -c '^FT|' "$ROOT/ft-phase$n.txt" || true)
  if [ -n "$reported" ] && [ "$reported" != "$ft_lines" ]; then
    fail "phase $n: suite reported $reported checks but $ft_lines FT lines were captured"
  fi
  echo "phase $n: $completion; FT lines captured: $ft_lines"
  python3 scripts/ci/annotate-log.py "$ROOT/ft-log-phase$n.txt" "server-phase$n" 60 || true
}

: > "$RESULTS"
for n in $PHASES; do
  run_phase "$n"
  cat "$ROOT/ft-phase$n.txt" >> "$RESULTS" 2>/dev/null || true
done
stop_bot

PASS=$(grep -c '|PASS|' "$RESULTS" || true)
FAIL=$(grep -c '|FAIL|' "$RESULTS" || true)
NOT=$(grep -c '|NOT_TESTED|' "$RESULTS" || true)
TOTAL=$(grep -c '^FT|' "$RESULTS" || true)
{
  echo "Functional checks: total=$TOTAL PASS=$PASS FAIL=$FAIL NOT_TESTED=$NOT"
  echo "Phases: $PHASES (phase 4 runs with combat.inter-army-hostility=false; phase 5 runs with a real client; phase 9 runs with void-link-mode=TOTEM_DESTROYED; phase 10 with ADMIN_RECALL; phase 11 is the physical construction run; phases 12-15 are the construction lifecycle: combat, unavailable builder, restart save, restart restore)"
  echo "Failed checks:"
  grep '|FAIL|' "$RESULTS" || echo "  none"
  echo "NOT_TESTED checks:"
  grep '|NOT_TESTED|' "$RESULTS" || echo "  none"
} > "$SUMMARY"
cat "$SUMMARY"
echo "::notice title=functional::total=$TOTAL PASS=$PASS FAIL=$FAIL NOT_TESTED=$NOT"
grep '|FAIL|' "$RESULTS" | sed 's/%/%25/g' | while IFS= read -r line; do echo "::error title=ft-fail::${line:0:300}"; done
if [ "$FAIL" -gt 0 ]; then fail "$FAIL functional check(s) failed"; fi
[ "$PASS" -gt 0 ] || fail "no functional checks passed; harness produced no results"
for n in $PHASES; do
  grep -q "FT_SUITE_COMPLETE phase=$n " "$(phase_dir "$n")/server-phase$n.log" || fail "phase $n: missing completion line"
done
exit $FAILED
