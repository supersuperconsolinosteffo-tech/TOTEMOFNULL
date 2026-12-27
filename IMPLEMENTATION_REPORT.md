# TotemOfNull — Implementation Report

Branch `arena/a2bb87de-totemofnull`. Starting commit `0df8121`. This report describes the state of the code at the commit that adds it. The CI run that verifies that commit is listed in section 5.

Status labels: **VERIFIED** (executed on the pinned live server in CI, with assertions on world or registry state), **IMPLEMENTED, NOT LIVE-TESTED** (code exists, and unit tests or code review cover it, but no live run), **PARTIAL**, **NOT IMPLEMENTED**, **BLOCKED** (external limitation, evidence given).

## 1. Pinned runtime

| Component | Pin | Evidence |
|---|---|---|
| Java | 21 (`--release 21`) | Build and harness compile on JDK 21 in CI. |
| Paper | 1.21.11, build 133 (Fill v3, pinned in `scripts/fetch-deps.sh`) | Server starts in CI. |
| Citizens | 2.0.42-b4200, official Jenkins dist | Contains `v1_21_R7`. Maven snapshot jars have no NMS bridges and fail at runtime. |
| Sentinel | 2.9.4, build 534 (Jenkins) | Loads and enables in CI. Compile-time API only (see section 4). |
| WorldEdit | `worldedit-core` 7.3.19 (compile-time API only) | **BLOCKED** at runtime, see section 4. |
| JUnit | 5.11.4 | |

## 2. Functional validation (live server)

The harness is a separate test-only plugin (`functional-tests/`, `TotemOfNullFunctionalTest`). It runs on the pinned server and drives TotemOfNull's real services. It has no player client. It runs in three server phases with the same data directory:

1. **Create**: builds an army (SOLDIER, GENERAL, COMMANDER) through the real NPC factory and registry, then checks Citizens, ownership, names, equipment and friendly fire. It stops the server, which triggers the plugin's shutdown save.
2. **Restart and Void Link**: checks that the army, units, NPC ids, ranks, names and chest trims are restored with no duplicates, and that the units are spawned. It then triggers the Void Link and checks removal.
3. **Second restart**: checks that the Void Link result persisted and that no orphaned NPCs remain.

Each check logs `FT|phase|name|PASS|FAIL|NOT_TESTED|detail`. `scripts/functional-test.sh` exits non-zero on any FAIL or on a missing phase completion.

Verified result on the final code commit `c54dc58` (CI run 52079430343, all three jobs green):

**PASS = 46, FAIL = 0, NOT_TESTED = 7**

| Area | Result | Checks |
|---|---|---|
| Citizens NPC creation | VERIFIED | Units exist in the Citizens registry and spawn in the world. |
| Ownership | VERIFIED | Units are registered to the owning army. |
| Usernames | VERIFIED | SOLDIER, GENERAL and COMMANDER names match their rules. |
| Equipment | VERIFIED | Real Citizens equipment: netherite armor; chest trims netherite (Soldier), redstone (General), quartz (Commander); trim pattern FLOW; no Thorns on any piece. |
| Friendly fire | VERIFIED | Melee from a unit, and a projectile shot by a unit, deal no damage to another unit. A hostile zombie does damage, which proves the test is not vacuous. |
| Totem identity | VERIFIED | The custom totem is identified by PDC. A vanilla Totem of Undying is rejected. A vanilla item with the matching display name but no PDC is rejected. |
| Restart persistence | VERIFIED | After a real server stop and start: army restored, 3 units restored, same NPC ids, no duplicates, units spawned, trims intact. |
| Void Link | VERIFIED | All units of the army are destroyed in Citizens and removed from the registry. A repeat activation removes nothing. The removal persists across another restart, with no orphaned NPCs. |

NOT_TESTED (exact reasons, all in the harness output):

- `skin.black.applied`: needs a valid signed texture in config. None is available offline. The failure path (no skin configured) is verified; the NPC still spawns.
- `combat.leader.attacked.assist`, `command.null.*`, and `totem.vanilla-activation.and-slot-movement`: need a connected Player (leader, sender, or real `EntityResurrectEvent`). No player client is available in CI.
- `construction.physical.placement`: needs a WorldEdit runtime (BLOCKED, see section 4).
- `sentinel.integration`: Sentinel is not integrated (see section 4).
- `void-link.other-leader-isolated`: covered only by `ArmyRegistryTest`.

Manual verification steps for the NOT_TESTED items are in README.md ("Manual verification").

## 3. Feature status

| Feature | Status | Notes |
|---|---|---|
| Plugin enable and clean shutdown | VERIFIED | Smoke job (`scripts/smoke-test.sh`) and harness. |
| Citizens NPC creation and removal | VERIFIED | Creation, equipment and Void Link removal are tested. Death removal: IMPLEMENTED, NOT LIVE-TESTED. |
| Restart recovery of armies and units | VERIFIED | Covered by the 3-phase harness. Restore waits (bounded, 40 × 10 ticks) until Citizens has loaded the persisted NPCs. Autosave is blocked until restore completes. |
| Unit chunk loading after restart | VERIFIED | Units' chunks are force-loaded with a plugin ticket, because without a nearby player Paper leaves them unloaded and Citizens cannot spawn the unit. The ticket is held until the next restart (no release on army removal; known limitation). |
| Void Link (`ADMIN_RECALL` ignores activation, `TOTEM_DESTROYED` on death, `ACTIVATION_ONLY` on `EntityResurrectEvent`) | Void Link removal VERIFIED; activation paths IMPLEMENTED, NOT LIVE-TESTED | The removal is called directly by the harness. The activation paths need a real player. |
| Friendly fire (melee, projectile, explosion) | Melee and projectile VERIFIED; explosion IMPLEMENTED, NOT LIVE-TESTED | Projectiles are resolved to their shooter. Blocking applies to any NULL-side source against a NULL-side victim, including units of different armies. |
| Combat assist and defense | IMPLEMENTED, NOT LIVE-TESTED | Needs a connected leader. |
| Follow / guard / passive / regroup | IMPLEMENTED, NOT LIVE-TESTED | Movement uses Citizens navigation with teleport fallback beyond 40 blocks. |
| `/null` commands and tab completion | IMPLEMENTED, NOT LIVE-TESTED | Commands need a Player sender. |
| Promotion | IMPLEMENTED, NOT LIVE-TESTED | Name and equipment are computed before any state change, with rollback. |
| Rank-specific weapons, shields, crossbows | NOT IMPLEMENTED | Every rank currently gets a Netherite sword and a shield. |
| Skins | BLOCKED | No texture and signature configured. Without them no skin is applied and the NPC still spawns. |
| Sentinel integration | NOT IMPLEMENTED | Sentinel loads beside the plugin, but the plugin does not call its API. Combat is entirely in TotemOfNull's `CombatManager`. The earlier claim of an integration was wrong. |
| Schematic loading, physical construction, recovery | BLOCKED (runtime); code IMPLEMENTED, NOT LIVE-TESTED | See section 4. |
| Persistence of construction progress | IMPLEMENTED, NOT LIVE-TESTED | `BuildRecord` is saved; restore is not exercised live. |

## 4. External limits

**WorldEdit runtime: BLOCKED.** The `worldedit-core` 7.3.19 compile-time API is used by `SchematicParser`. No installable WorldEdit build was found for Paper 1.21.11 that runs on Java 21:

- EngineHub Maven publishes `worldedit-bukkit-7.3.19.jar` (a library, which fails with `NoClassDefFoundError: com/sk89q/worldedit/extension/platform/Platform` when loaded as a plugin) and no `-dist` jar.
- Modrinth's WorldEdit 7.4.x builds target Paper 26.x, and their bytecode is Java 25 (class-file version 69). The Java 21 toolchain rejects them.
- No 1.21.11 build with Java 21 bytecode was found.

WorldEdit is therefore a soft dependency and is not installed in the test servers. Construction code is NOT live-tested. The construction path (`BuildManager`, `BuildTaskQueue`, `BlockPlacementController`) places blocks on the main thread with bounded work, but has not been run in a world.

**Sentinel: NOT IMPLEMENTED.** The plugin does not use Sentinel's API. Implementing it means studying Sentinel's API from the pinned 2.9.4 jar and writing a real integration with tests; that work is not done.

## 5. Automated results and CI

- Unit tests: 52 JUnit 5 tests, all passing (`mvn -B clean verify`).
- Smoke test: Paper 1.21.11 starts with Citizens, Sentinel and TotemOfNull; each enables; clean shutdown.
- Functional harness: PASS=46 FAIL=0 NOT_TESTED=7 (run 52079430343).

CI jobs (`.github/workflows/build.yml`): `build`, `smoke` and `functional` (needs `build`). Each uploads its logs and results as artifacts.

Verified commit: `c54dc58` (code). CI run: https://github.com/supersuperconsolinosteffo-tech/TOTEMOFNULL/actions/runs/52079430343 (build success, smoke success, functional success: PASS=46 FAIL=0 NOT_TESTED=7). The commit after it changes only this report file.

## 6. Bugs found and fixed in this phase

- Restore lost all units when Citizens had not yet loaded the NPCs. The next save then wrote an empty army. Restore now waits for the NPCs (bounded retries), and autosave is blocked until restore completes.
- Restored units were not spawned. Citizens reported `isSpawned()` true for an NPC whose entity was stale in an unloaded chunk. Spawning is now decided by entity validity, after loading and holding the chunk.
- `ArmyManager.spawn` left orphaned NPCs when a later unit failed. It now rolls back.
- Citizens NPCs were damage-protected, so combat could not affect units. `NullNPCFactory` now disables NPC protection.
- A restore failure for one unit aborted the rest of the army. Each unit is now isolated.
- Dead code removed: `CombatManager.isTarget`, `NullCommandTabCompleter.promotionTargets`.
- Harness bugs found by review and fixed: a Void Link check that compared the army with itself (vacuous pass); a control check that reused a victim with invulnerability frames; a projectile test that bypassed the damage path it was meant to test.

## 7. Remaining work (priority order)

1. Sentinel integration with tests (section 3).
2. A player-driven test path (for example a protocol client) for commands, combat assist, leader-attacked defense, follow/guard/passive, regroup, promotion via command, and the totem activation event.
3. WorldEdit runtime, or a verified Java 21 build, to enable live construction tests.
4. Rank-specific weapons (crossbow, shield policy) as specified.
5. Release of plugin chunk tickets when an army is removed.
6. Citizens NPC death removal and `/null killall` verified live.
