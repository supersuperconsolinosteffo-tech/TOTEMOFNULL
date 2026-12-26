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

# Paper 1.21.11, pinned to build 133 (verified with Citizens 4200 and Sentinel 534). Pinning avoids drift:
# "latest" moved to a build the pinned Citizens/Sentinel jars were not verified against.
PAPER_BUILD=133
PAPER_URL=$(curl -sSfL https://fill.papermc.io/v3/projects/paper/versions/1.21.11/builds/$PAPER_BUILD \
  | python3 -c "import sys,json; print(json.load(sys.stdin)['downloads']['server:default']['url'])")
fetch "$PAPER_URL" "$DEPS_DIR/paper.jar"

# Citizens 2.0.42 official distribution (Jenkins build 4200). The dist jar contains the v1_21_R7 NMS bridge.
fetch "https://ci.citizensnpcs.co/job/Citizens2/4200/artifact/dist/target/Citizens-2.0.42-b4200.jar" "$DEPS_DIR/Citizens.jar"

# Sentinel 2.9.4 developmental build 534 (Jenkins).
fetch "https://ci.citizensnpcs.co/job/Sentinel/534/artifact/target/Sentinel-2.9.4-SNAPSHOT-b534.jar" "$DEPS_DIR/Sentinel.jar"

# WorldEdit is a soft dependency. No runnable WorldEdit build for Paper 1.21.11 with Java 21 bytecode was found,
# so the live smoke test does not install it. WorldEdit runtime behaviour is unverified.

# Compile-time only: Sentinel API jar into the local Maven repository.
if command -v mvn >/dev/null 2>&1; then
  mvn -B install:install-file -Dfile="$DEPS_DIR/Sentinel.jar" -DgroupId=org.mcmonkeyprojects \
    -DartifactId=sentinel -Dversion=2.9.4-SNAPSHOT -Dpackaging=jar -DgeneratePom=true \
    || { echo "::error title=fetch-deps::Sentinel install-file failed"; exit 1; }
fi

ls -la "$DEPS_DIR"
sha256sum "$DEPS_DIR"/*.jar
