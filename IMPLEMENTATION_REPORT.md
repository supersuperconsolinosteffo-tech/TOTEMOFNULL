# TotemOfNull — Implementation Report (Status: partial, unverified build)

This report separates what is written, what has been verified, and what is missing.
No test results are claimed beyond what is stated here.

## Environment limits encountered

The build sandbox could not be used to compile or run the project:

- No JDK compiler is available. The only Java runtime obtainable from PyPI (`jdk4py`, Java 25)
  lacks `jdk.compiler`, so `javac` and `mvn` could not be run.
- Maven Central, the PaperMC repository, the Citizens repository, and the Adoptium/GitHub
  release-asset hosts were unreachable (TLS/connection failures). Paper, Citizens, Sentinel and
  FastAsyncWorldEdit jars could therefore not be fetched.

As a result, **no code in this repository has been compiled or executed.**

## Status by area

| Area | Status |
|---|---|
| Maven descriptor (`pom.xml`) | Written. Paper API `1.21.4-R0.1-SNAPSHOT` (provided) and JUnit 5 declared. **Not built.** |
| `plugin.yml`, `config.yml` | Written from the specification. Config values are not yet loaded or validated in code. |
| `NullRank` | Written. Compiles by inspection only. |
| `NullNameGenerator` (+ validation) | Written with rule-enforcing validation and bounded regeneration. Unit tests written, **not run**. |
| `ArmorTrimSpec` (per-rank trim table, Emerald leader profile) | Written as pure data. Bukkit trim application (`NullArmorTrimManager`) **not implemented**. |
| `EnchantmentPolicy` (max levels, Thorns stripping/validation) | Written as pure data. Applying enchantments to real items **not implemented**. |
| `BotState` (state set and transition rules) | Written. Bot controller and Citizens integration **not implemented**. |
| `BuildTaskQueue` (atomic claims, retries, release on death/combat) | Written, thread-safe. Schematic parsing and NPC construction **not implemented**. |
| `TotemOfNullPlugin` | Dependency detection and warning only. |
| Totem item / PDC identity / Void Link (`EntityResurrectEvent`) | **Not implemented.** |
| Citizens NPC creation, skins, equipment, navigation | **Not implemented.** |
| Sentinel combat integration, friendly fire, projectile tracking | **Not implemented.** |
| Schematic loading via FAWE/WorldEdit clipboard | **Not implemented.** |
| Commands (`/null ...`) and permissions | Declared in `plugin.yml` only; no executor. |
| Persistence (YAML / DataManager) | **Not implemented.** |

## Compatibility matrix

None verified. Target intent: Paper 1.21.x on Java 21. Citizens, Sentinel and FAWE/WorldEdit
versions have **not** been selected or tested. Do not rely on any compatibility claim.

## Test results

- Unit tests written: `NullNameGeneratorTest`, `ArmorAndEnchantmentTest`, `BotStateTest`,
  `BuildTaskQueueTest`.
- **Executed: none.** These tests have not been compiled or run.

## Lore and design notes

- Trim pattern FLOW, Netherite material, Redstone (General) and Quartz (Commander/APEX)
  chestplate trims follow the specification. The specification's references were not
  re-verified in this session.
- APEX is a plugin-specific rank, not a confirmed canonical lore rank.
- The Emerald leader profile is optional and disabled by default.

## Known limitations and open items

1. Build and test with a JDK 21 and network access to Maven Central and the Paper, Citizens
   and FAWE repositories.
2. Verify exact Citizens, Sentinel and FAWE/WorldEdit coordinates and versions before adding
   them to `pom.xml` (they are intentionally absent for now).
3. Implement the Totem, NPC, combat, construction and persistence layers listed above.
4. Verify the Minecraft armor trim and enchantment key names against the selected Paper version
   before relying on them in Bukkit code (the pure-data layer uses lowercase snake_case keys).
