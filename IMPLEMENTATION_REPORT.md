# TotemOfNull — Implementation Report

Status is split into four levels. Each claim below is tagged with the level it has reached.

- **Implemented**: source code exists and is wired into the plugin.
- **Compiled**: the code compiles in GitHub Actions (JDK 21, Maven) against the pinned dependencies.
- **Tested**: JUnit tests run and pass in GitHub Actions.
- **Unverified**: not exercised on a running server with the real dependencies.

Last verified CI run: Build workflow run `51993645814` on branch `arena/a2bb87de-totemofnull`, commit `6c8a53e`. Build job: success. Smoke job: failure, informational (see section 5).

## 1. Dependency pins and why

| Dependency | Pin | Reason |
|---|---|---|
| Paper API | `1.21.8-R0.1-SNAPSHOT` (provided) | Matches the Citizens pin below. |
| Citizens | `net.citizensnpcs:citizens-main:2.0.39-SNAPSHOT` (provided) | Targets craftbukkit 1.21.8 in its Citizens2 history, Java 8 bytecode. |
| WorldEdit | `com.sk89q.worldedit:worldedit-core:7.3.13` (provided) | Clipboard and format APIs. The Bukkit plugin jar is not bundled. |
| JUnit | 5.11.4 | Unit tests. |
| Java | release 21 | Plugin target. |

Pins were chosen from the Citizens2 git history (`main/pom.xml`, `craftbukkit.version` per commit). Versions tried and rejected, with evidence from CI logs:

- Citizens `2.0.38-SNAPSHOT` (targets 1.21.5): enable fails on Paper 1.21.4 with `IllegalStateException` in `SpigotUtil.getMinecraftPackage`.
- Citizens `2.0.37-SNAPSHOT` (targets 1.21.4): same exception on Paper 1.21.4.
- Citizens `2.0.45-SNAPSHOT` (targets Paper 26.x, Java 25 class files): Paper 1.21.4's bundled remapper cannot read version-69 classes and rejects the jar.
- Citizens `2.0.39-SNAPSHOT` on Paper 1.21.8: the same `getMinecraftPackage` exception.

## 2. Implemented

Source under `src/main/java/io/github/totemofnull/`:

- **Totem of Null** (`totem/`): PersistentDataContainer identity (namespaced keys, identity marker, version, army and owner UUIDs). Vanilla totems and tag-less copies are rejected. Void Link policies `ACTIVATION_ONLY`, `TOTEM_DESTROYED`, `ADMIN_RECALL`. Custom name/lore and Curse of Vanishing are applied in `NullTotemFactory`.
- **Army and NPC model** (`core/`, `npc/`): army registry (one army per leader, one bot per UUID, one bot per Citizens NPC id), state machine with rejected transitions out of `DEAD`, promotion that computes name and equipment before changing fields and rolls back on failure. Username generation for Soldier, General, Commander and APEX formats, with no obfuscation codes.
- **Equipment** (`npc/`): FLOW trim pattern, rank-specific armor trims (Soldier Netherite, General Redstone chestplate, Commander/APEX Quartz chestplate), enchantment policy, Thorns stripped and rejected.
- **Combat** (`combat/`, `listeners/`): automatic assist and defense, target validation, friendly-fire prevention (pure Java logic), projectile ownership tracking, disengage/regroup, construction pause on combat and resume when combat ends.
- **Construction** (`construction/`): schematic file resolution with size limit, WorldEdit clipboard parsing (no paste), deterministic `BuildPlan`, shared `BuildTaskQueue` with claims, progress snapshots and restore, recovery order (repath, tactical teleport when enabled, fail). Block placement is one block per cooldown by builder NPCs.
- **Commands** (`commands/`): `/null` with `spawn`, `follow`, `guard`, `passive`, `regroup`, `build <schematic>|resume|cancel|status`, `killall`, `promote`, `give`, `voidlink`, permission checks and tab completion. There is no `/null attack` command, as required.
- **Persistence** (`persistence/DataManager`): YAML with format version 1, armies and builds sections, atomic save via temp file and move. Live entities are never serialized. Transient bot states are saved as FOLLOW, GUARD or PASSIVE.
- **Bootstrap** (`TotemOfNullPlugin`): dependency check (Citizens required; WorldEdit/FAWE optional with a warning; Sentinel optional and reported as not installed), service wiring, listener and command registration, tick tasks, asynchronous file writes with main-thread snapshots, and restore of persisted state.
- **Configuration**: `src/main/resources/config.yml` (loaded by `config/PluginSettings`) and `src/main/resources/plugin.yml`.

Behaviour notes:

- Friendly-fire is forced off, and Thorns prohibition and the FLOW trim pattern are fixed. Attempts to override these are reported as configuration errors.
- Sentinel is not integrated. TotemOfNull uses its own built-in combat logic.

## 3. Compiled

- `mvn -B clean verify` succeeds in GitHub Actions on JDK 21 (temurin) with the pins above.
- `target/TotemOfNull.jar` is produced and uploaded as the `TotemOfNull` artifact (126,115 bytes in the latest run).
- Compiler lint is on (`-Xlint:all`). Warnings are not errors. `-Werror` was removed because it would turn deprecation warnings (for example `BlockVector3.getX()` and `TrimPattern.getKey()` in WorldEdit and Paper) into build failures.

## 4. Tested

- Maven surefire in CI: **52 tests, 0 failures, 0 errors, 0 skipped**.
  - `TotemIdentityTest` (5), `BotStateTest` (5), `ArmyRegistryTest` (6), plus the other classes restored from the repository history and the new `CombatRulesTest`, `SchematicSafetyAndQueueTest`, `DataManagerTest`, and `ArmorAndEnchantmentTest` and `NullNameGeneratorTest` from the earlier commit.
- Coverage areas: username rules, rank transitions, trim selection, enchantments and Thorns, totem identification and activation, ownership, combat targeting, friendly-fire, build queue concurrency, interruption and recovery, persistence round-trip.

These tests use pure Java types and do not load a server. They do not prove in-game behaviour.

## 5. Unverified

- **Runtime on a server.** The CI smoke job (`Runtime smoke test`) boots Paper 1.21.8, copies Citizens and the built plugin, and checks enable and disable. It **fails** at Citizens startup. Citizens throws `IllegalStateException` in `SpigotUtil.getMinecraftPackage` on every pinned snapshot tried, so TotemOfNull correctly logs "Citizens is required" and disables itself. The smoke job is `continue-on-error: true` so the failure stays visible without masking the build result. Because Citizens never enables, no NPC, combat, totem, or build behavior has run on a server.
- **WorldEdit and FAWE.** WorldEdit is not installed in the smoke server. Clipboard reading has compiled, but it has not been run against a real `.schem` file.
- **Construction.** Block placement by NPCs, pause and resume, and recovery have only been tested as queue logic, not as physical builds in a world.
- **Sentinel integration.** Not implemented. Built-in combat is used.
- **Skins.** The black skin and NPC skin persistence have not been checked in a running server.
- **Compatibility beyond the pinned versions.** Not tested on any other Paper, Citizens, or WorldEdit version.
- **Research sources listed in the spec** (community wiki, forum threads, videos) have not been reviewed. The sandbox could not reach them.

## 6. Known limitations and next steps

1. Find a Citizens build that enables on an unversioned Paper 1.21.x server (or a Paper build the chosen Citizens snapshot supports), then make the smoke job blocking.
2. Run the plugin in a disposable world with Citizens and WorldEdit to test NPC spawning, combat, totem activation, and construction.
3. Decide whether to integrate Sentinel or keep the built-in combat as the only mode.
4. Review the autosave and restore paths against a live server.
