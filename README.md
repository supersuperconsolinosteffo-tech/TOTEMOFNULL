# TotemOfNull

A Paper plugin that recreates the NULL army and the Totem of Null from Unstable SMP: Citizens NPC soldiers with ranks, a custom totem that controls the army, automatic combat, and schematic construction through NPC builders.

**Status:** the plugin builds and its unit tests pass in CI. It has not yet been run on a live server with its dependencies, so in-game behaviour is unverified. See [IMPLEMENTATION_REPORT.md](IMPLEMENTATION_REPORT.md) for the detailed state.

## Requirements

- Java 21 (the plugin targets release 21)
- Paper 1.21.8 (the API pin used for compilation)
- Citizens `citizens-main` 2.0.39-SNAPSHOT (required)
- WorldEdit or FastAsyncWorldEdit (optional; needed only for `/null build`)
- Sentinel (optional; not integrated, built-in combat is used)

Citizens is a hard requirement. Without it, the plugin logs an error and disables itself. WorldEdit and FAWE are soft dependencies. Without them, the plugin still loads and `/null build` reports that construction is unavailable.

## Building

```
mvn -B clean verify
```

The output is `target/TotemOfNull.jar`. The build runs the unit tests.

Continuous integration (`.github/workflows/build.yml`) runs the same command on JDK 21. It uploads the jar as the `TotemOfNull` artifact.

## Installing

1. Put `TotemOfNull.jar` in the server's `plugins/` directory, along with Citizens.
2. Start the server once to generate `plugins/TotemOfNull/config.yml`.
3. Optional: place `.schem` files in `plugins/TotemOfNull/schematics/` for `/null build`.

## Commands

All commands use `/null`. Tab completion is available.

| Command | Purpose |
|---|---|
| `/null spawn` | Spawn the army around you. |
| `/null follow` / `guard` / `passive` | Set the army's behaviour. |
| `/null regroup` | Gather the army at your position. |
| `/null build <schematic>` | Load a schematic and have the army build it with NPC builders. |
| `/null build resume` / `cancel` / `status` | Control the active build. |
| `/null killall` | Remove all army NPCs. |
| `/null promote` | Promote a soldier to the next rank. |
| `/null give` | Give a Totem of Null. |
| `/null voidlink` | Void Link controls. |

There is no attack command. Combat is automatic.

Permissions are defined in `plugin.yml`. `/null give` and `/null voidlink` require `totemofnull.admin`, which also grants the other subcommand permissions.

## Configuration

`config.yml` covers combat ranges and cooldowns, army size, skin and naming options, armor and enchantment policy, building settings, the Totem of Null and Void Link mode, and persistence. Fixed rules are enforced regardless of config:

- Friendly fire is off.
- Thorns is never allowed on armor.
- The armor trim pattern is FLOW.

Attempts to override these are reported as configuration errors at startup.

## Design notes

- The Totem of Null is identified by its PersistentDataContainer tags. Vanilla totems and copies without the tags are rejected.
- Void Link modes: `ACTIVATION_ONLY`, `TOTEM_DESTROYED`, `ADMIN_RECALL`.
- Construction does not paste schematics. NPC builders walk to each block and place it through a shared task queue. Combat pauses construction. Construction resumes after combat.
- Persistence stores armies, NPC metadata, ownership, ranks, settings, and build progress in YAML. Live entities are never serialized.

## Development

- Source: `src/main/java/io/github/totemofnull/`
- Tests: `src/test/java/io/github/totemofnull/`
- `scripts/smoke-test.sh` starts a headless Paper server with the built plugin. It is used by the informational smoke job in CI.
