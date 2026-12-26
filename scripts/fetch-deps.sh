#!/usr/bin/env bash
# Downloads the exact runtime and compile-time artifacts used by CI and by the live-server test.
# Every artifact is fetched from its project's official distribution host. SHA-256 sums are printed for provenance.
set -euo pipefail
TRACE="${TMPDIR:-/tmp}/fetch-deps.trace"
exec 3>"$TRACE"
BASH_XTRACEFD=3
set -x
trap 'rc=$?; set +x; echo "::error title=fetch-deps-trace::exit=$rc :: $(tail -c 1500 "$TRACE" | tr "\n" " " | tr -d "\r")"' EXIT
DEPS_DIR="${1:-server-deps}"
mkdir -p "$DEPS_DIR"
UA='Mozilla/5.0 (X11; Linux x86_64) Chrome/120.0'
fetch() { # url dest
  echo "fetch $1 -> $2"
  if ! curl -g -sSfL -A "$UA" --retry 3 -o "$2" "$1"; then
    echo "::error title=fetch-deps::download failed: $1"
    local parent="${1%/*}/"
    echo "::error title=fetch-deps-listing::$(curl -g -sSL -A "$UA" "$parent" 2>/dev/null | grep -o 'href="[^"]*"' | tr '\n' ' ' | head -c 1500)"
    return 1
  fi
}

# Paper 1.21.11 server (latest STABLE build from the Fill v3 API; the legacy v2 API is sunset).
PAPER_URL=$(curl -sSfL https://fill.papermc.io/v3/projects/paper/versions/1.21.11/builds/latest \
  | python3 -c "import sys,json; print(json.load(sys.stdin)['downloads']['server:default']['url'])")
fetch "$PAPER_URL" "$DEPS_DIR/paper.jar"

# Citizens 2.0.42 official distribution (Jenkins build 4200). The dist jar contains the v1_21_R7 NMS bridge.
fetch "https://ci.citizensnpcs.co/job/Citizens2/4200/artifact/dist/target/Citizens-2.0.42-b4200.jar" "$DEPS_DIR/Citizens.jar"

# Sentinel 2.9.4 developmental build 534 (Jenkins).
fetch "https://ci.citizensnpcs.co/job/Sentinel/534/artifact/target/Sentinel-2.9.4-SNAPSHOT-b534.jar" "$DEPS_DIR/Sentinel.jar"

# WorldEdit 7.3.19 Bukkit plugin (EngineHub Maven repository). 7.4.x is Java 25 bytecode and is not used.
WE_BASE="https://maven.enginehub.org/repo/com/sk89q/worldedit/worldedit-bukkit/7.3.19"
# The -dist jar bundles WorldEdit core; the plain artifact is a library and does not run as a plugin on its own.
fetch "$WE_BASE/worldedit-bukkit-7.3.19-dist.jar" "$DEPS_DIR/WorldEdit.jar" \
  || fetch "$WE_BASE/worldedit-bukkit-7.3.19.jar" "$DEPS_DIR/WorldEdit.jar"

# Compile-time only: Sentinel API jar into the local Maven repository.
if command -v mvn >/dev/null 2>&1; then
  mvn -B install:install-file -Dfile="$DEPS_DIR/Sentinel.jar" -DgroupId=org.mcmonkeyprojects \
    -DartifactId=sentinel -Dversion=2.9.4-SNAPSHOT -Dpackaging=jar -DgeneratePom=true \
    || { echo "::error title=fetch-deps::Sentinel install-file failed"; exit 1; }
fi

ls -la "$DEPS_DIR"
sha256sum "$DEPS_DIR"/*.jar
