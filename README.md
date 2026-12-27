# TotemOfNull

A Paper plugin for Minecraft 1.21.11 that adds a Totem of Null, a Void Link mechanic, and a NULL NPC army built on Citizens.

**Read [IMPLEMENTATION_REPORT.md](IMPLEMENTATION_REPORT.md) for the exact verification status.** In short: the plugin enables on the pinned server, Citizens NPCs, equipment, friendly-fire blocking, totem identity, Void Link removal and restart persistence are verified by a live functional harness. Commands, combat, promotion, skins, construction and Sentinel integration are not verified live, and Sentinel integration and rank-specific weapons are not implemented.

## Requirements

- Java 21 and Maven
- Paper 1.21.11, build 133
- Citizens 2.0.42 (official dist, build 4200)
- Sentinel 2.9.4 (build 534), installed but not yet integrated
- WorldEdit: not installed. No runnable Java 21 build for Paper 1.21.11 was found (see the report).

## Build

```bash
scripts/fetch-deps.sh server-deps   # downloads the pinned Paper, Citizens and Sentinel jars; installs the Sentinel API into ~/.m2
mvn -B clean verify                 # builds target/TotemOfNull.jar and runs the 52 unit tests
```

## Functional test (live server)

```bash
mvn -B -q package -DskipTests       # or use the jar from the build job
scripts/functional-test.sh          # three server phases on a fresh server-functional/ directory
```

Results are written to `functional-results.txt`. Exit code is non-zero on any FAIL or on a missing phase completion.

Manual verification (not automated; requires a player client on a disposable world):

1. **Commands**: join as a player and run `/null spawn 2 soldier`, `/null follow`, `/null guard`, `/null passive`, `/null regroup`, `/null promote`, `/null killall`, `/null give`. Expect each to report success only when the state actually changed.
2. **Combat**: attack a hostile mob with the leader; the units should assist and disengage afterwards. Have a hostile mob attack the leader; the units should respond.
3. **Totem**: give yourself the custom totem with `/null give`; lethal damage should activate it according to `voidLinkMode`. Vanilla totems must not activate it. Moving it between slots must not activate it.
4. **Skins**: set `skins.texture` and `skins.signature` in `config.yml` and check that new units wear the black skin. This is not verified.

## CI

`.github/workflows/build.yml`:

1. **build**: fetches pinned dependencies, runs `mvn -B clean verify`, publishes Maven errors as annotations, uploads `TotemOfNull.jar`.
2. **smoke**: starts a headless Paper 1.21.11 server with Citizens, Sentinel and TotemOfNull; fails unless each enables and the server shuts down cleanly.
3. **functional**: runs `scripts/functional-test.sh` (three server phases) and fails on any FAIL. Uploads server logs and results.

## Commands

`/null` with subcommands `spawn`, `follow`, `guard`, `passive`, `regroup`, `build`, `killall`, `promote`, `give`. Permissions are under `totemofnull.*` (see `plugin.yml`).

## Configuration

See `src/main/resources/config.yml`. Friendly fire is always disabled and Thorns is always prohibited; the plugin reports any override as a validation error.

## Layout

```
src/main/java/io/github/totemofnull/   plugin code (commands, combat, config, construction, core, listeners, npc, persistence, totem, util)
src/test/java/                         52 JUnit 5 unit tests
functional-tests/                      test-only harness plugin (never shipped in TotemOfNull.jar)
scripts/                               dependency fetch, smoke test, functional test, CI annotation helper
```
