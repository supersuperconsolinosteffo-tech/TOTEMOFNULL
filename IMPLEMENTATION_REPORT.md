# TotemOfNull — Implementation Report

Status as of the commit that adds this line (see git log) (branch `arena/a2bb87de-totemofnull`).

## 1. Dependency pins

| Component | Pin | Reason |
|---|---|---|
| Java | 21 (release 21) | Required by the spec. Java 25 is not used: WorldEdit 7.4.x and Citizens 2.0.45 ship Java 25 bytecode. |
| Paper | 1.21.11-R0.1-SNAPSHOT (provided), server build 133 pinned in `scripts/fetch-deps.sh` | Fill v3 build 133. The unpinned "latest" build moved and broke Citizens/Sentinel enable, so the build is pinned. |
| Citizens | 2.0.42-SNAPSHOT, official dist build 4200 | Only the official Jenkins dist jar contains the NMS bridges (`v1_21_R7` for 1.21.11). Maven snapshot jars have no bridges and fail at runtime. |
| Sentinel | 2.9.4-SNAPSHOT, build 534 | Installed into the local Maven repo for compilation. |
| WorldEdit | `worldedit-core` 7.3.19 (provided, compile-time API only) | Bytecode is Java 21. 7.4.x is Java 25 and does not compile here. |

## 2. Implemented (source present)

- Totem of Null identity via PDC (`totem_identity`, `totem_version`, `army_uuid`, `owner_uuid`); vanilla and tag-less totems are rejected.
- Void Link modes: `ACTIVATION_ONLY`, `TOTEM_DESTROYED`, `ADMIN_RECALL`.
- NULL army model: one army per leader, one bot per UUID, one bot per Citizens NPC id; `ArmyRegistry`, `ArmyManager`.
- Rank names via `NullNameGenerator` (Soldier, General, Commander, APEX formats) and rank transitions via `NullPromotionManager`, rolled back on failure.
- Armor trim spec (`ArmorTrimSpec`, FLOW pattern) and enchantment policy (no Thorns, max enchant levels) in `NullEquipmentManager` and `EnchantmentPolicy`.
- Combat rules: `TargetValidator`, `FriendlyFireProtection`, `ProjectileTracker`, `CombatManager` (damage 11.0, reach 2.8, 20-tick cooldown).
- Construction: `SchematicLoader` / `SchematicParser` read a `.schem` through the WorldEdit clipboard API (no paste), `BuildPlan`, `BuildTaskQueue` with retries, `BuildSession` pause/resume (`COMBAT`, `MANUAL`), `BlockPlacementController`, `BuildManager`.
- `/null` command with tab completion (`spawn|follow|guard|passive|regroup|build|killall|promote|give`).
- Persistence in YAML (format version 1) with atomic temp-file-then-move writes; transient states saved as FOLLOW, GUARD or PASSIVE; live entities are never serialized.
- `config.yml`, `plugin.yml`.

## 3. Compiled

- `mvn -B clean verify` on JDK 21 succeeds in CI (runs 52021530380 and 52021142135), producing `target/TotemOfNull.jar`.

## 4. Tested

- 52 JUnit 5 tests, all passing in CI: `TotemIdentityTest`, `BotStateTest`, `ArmyRegistryTest`, `ArmorAndEnchantmentTest`, `NullNameGeneratorTest`, `BuildTaskQueueTest`, `CombatRulesTest`, `SchematicSafetyAndQueueTest`, `DataManagerTest`.
- Test coverage is unit-level and pure Java. It does not exercise Bukkit events, Citizens NPCs, or WorldEdit at runtime.

## 5. Live runtime (CI smoke test)

- Run 52021530380 (Paper build 133 pinned): headless Paper 1.21.11 started with Citizens 2.0.42, Sentinel 2.9.4 and TotemOfNull. Citizens, Sentinel and TotemOfNull each logged "Enabling", the server reached "Done", no enable or dependency errors appeared, and TotemOfNull shut down cleanly.
- The smoke test does not spawn NPCs, trigger Void Link, run combat, or build a schematic. Those paths are unverified in a live server.

## 6. Unverified

- WorldEdit runtime. No runnable WorldEdit build for Paper 1.21.11 with Java 21 bytecode was found on Modrinth, the EngineHub Maven repo, or the EngineHub CI. WorldEdit is a soft dependency and is not installed in the smoke server, so `SchematicLoader` clipboard reads are unverified at runtime.
- Citizens NPC spawning, skin application, equipment, and navigation.
- Sentinel-driven combat. Sentinel is installed as a dependency only; combat is implemented in TotemOfNull's own code.
- Void Link triggering on `EntityResurrectEvent` in a live world.
- Friendly-fire and projectile ownership in live combat.
- Construction through NPCs in a live world.
- Persistence round-trip on a real server restart.
- API calls not yet verified at runtime: `Particle.SQUID_INK`, `Bukkit.getTPS()`, and `item.getHealth()` on `org.bukkit.entity.Item` in `NullTotemListener.onItemDamage`.

## 7. Known limitations and next steps

- Live behaviour above needs an in-game test in a disposable world.
- Dead or unused code remains: `DataManager.armyIds` and `countByRank`, `CombatManager.isTarget`, `NullCommandTabCompleter.promotionTargets`, and restore helpers in `TotemOfNullPlugin`.
- `DataManager` maps non-GUARD/PASSIVE transient states to FOLLOW, so build progress resumes only through `BuildRecord`.
- Deprecation warnings at compile time: `BlockVector3.getX/Y/Z`, `TrimPattern.getKey`.
- GitHub Actions warnings: `actions/checkout@v4`, `setup-java`, and `upload-artifact@v4` use Node 20.
