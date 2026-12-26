# TotemOfNull

A Paper plugin for Minecraft 1.21.11 that adds a Totem of Null, a Void Link revival mechanic, and a NULL NPC army built on Citizens.

**Status:** the plugin builds and loads on a live Paper 1.21.11 server in CI. The in-world NPC, combat, construction and persistence features are implemented in source but have not been verified in a live world. See [IMPLEMENTATION_REPORT.md](IMPLEMENTATION_REPORT.md) for the exact state.

## Requirements

- Java 21
- Paper 1.21.11
- Citizens 2.0.42 (official dist build with NMS bridges)
- Sentinel 2.9.4
- WorldEdit or FastAsyncWorldEdit (soft dependency; runtime unverified)

## Build

```bash
scripts/fetch-deps.sh   # downloads the pinned Paper, Citizens and Sentinel jars into server-deps/
mvn -B clean verify     # produces target/TotemOfNull.jar
```

`fetch-deps.sh` downloads Paper from Fill v3, Citizens from the official Jenkins dist, and Sentinel from Jenkins, then installs the Sentinel API into the local Maven repository.

## Continuous integration

`.github/workflows/build.yml` runs two jobs:

1. **Build and unit tests (JDK 21)**: fetches dependencies, runs `mvn -B clean verify`, publishes Maven errors as annotations, and uploads `TotemOfNull.jar`.
2. **Live server test (Paper 1.21.11)**: runs only after the build succeeds. It starts a headless Paper server, checks that Citizens, Sentinel and TotemOfNull enable without errors, and checks a clean shutdown.

## Commands

`/null` with subcommands `spawn`, `follow`, `guard`, `passive`, `regroup`, `build`, `killall`, `promote`, `give`. Permissions are under `totemofnull.*` (see `plugin.yml`).

## Configuration

See `src/main/resources/config.yml`. Friendly fire is always disabled and Thorns is always prohibited; the plugin reports any override as a validation error.

## Project layout

```
src/main/java/io/github/totemofnull/
  commands/       /null command and tab completion
  combat/         target validation, friendly-fire protection, projectile tracking
  config/         plugin settings
  construction/   schematic loading, build plan, build queue, NPC placement
  core/           armies, bots, registry, state
  listeners/      Bukkit event listeners
  npc/            NPC creation, equipment, skins, promotion, names
  persistence/    YAML data manager
  totem/          Totem of Null identity, factory, Void Link
  util/           helpers
```

## Tests

52 JUnit 5 unit tests cover name rules, rank and state transitions, trim selection, enchantments and Thorns, totem identification, the army registry, combat rules, friendly-fire, the build queue, and persistence. They do not exercise live Bukkit, Citizens, or WorldEdit behaviour.
