# TotemOfNull: Implementation Report

Status labels: `IMPLEMENTED AND VERIFIED` (live server evidence in CI), `IMPLEMENTED BUT NOT LIVE-VERIFIED` (code and unit tests only, or live test not yet run), `PARTIALLY IMPLEMENTED`, `BLOCKED` (with the reason), `NOT IMPLEMENTED`.

## Environment and pins

- Java 21; Paper 1.21.11-R0.1-SNAPSHOT build 133 (pinned); Citizens 2.0.42 build 4200 (official dist); Sentinel 2.9.4 build 534 (installed for the server, not integrated).
- WorldEdit is not on the test server. `worldedit-core` 7.3.19 is a compile-time API only. Runnable WorldEdit or FAWE builds for Paper 1.21.11 with Java 21 bytecode were not found on EngineHub or Modrinth (see Blockers).
- The build sandbox cannot reach Maven Central, PaperMC, Citizens, EngineHub or Modrinth hosts. All compilation and tests run in GitHub Actions.

## Evidence used in this report

- Unit tests: 74 of 74 PASS in the build job of run 52083322646 (check run "Unit tests", per-test list on the check).
- Functional harness: 80 checks, 71 PASS, 0 FAIL, 9 NOT_TESTED, in run 52083322646 (check run "Functional results", full text on the check). Phases 1 to 4.
- Smoke: Paper 1.21.11 starts, Citizens, Sentinel and TotemOfNull enable and disable, clean exit.

## Area status

| Area | Status | Evidence / reason |
|---|---|---|
| CI pipeline and reporting | IMPLEMENTED AND VERIFIED | Run 52083322646 green: build, unit check run, smoke, functional, functional check run. Full functional text and unit per-test list are readable through the Checks API. Job logs and artifact blobs are not downloadable from the build sandbox, so the check runs are the reporting channel. |
| Army isolation: same-army melee and projectile | IMPLEMENTED AND VERIFIED | Live, phase 1 and 4: `isolation.*.same-army-melee.blocked`, `same-army-projectile.blocked` (delta 0.0). Earlier `friendly-fire.*` checks also pass. |
| Army isolation: cross-army, hostility on | IMPLEMENTED AND VERIFIED | Live, phase 1: cross-army melee, projectile and explosion deal damage (deltas 1.44, 1.44, 3.06). |
| Army isolation: cross-army, hostility off | IMPLEMENTED AND VERIFIED | Live, phase 4 with `combat.inter-army-hostility: false`: cross-army melee, projectile and explosion are blocked (delta 0.0). Config value confirmed by `isolation.hostility-off.setting`. |
| Hostile zombie damage to units | IMPLEMENTED AND VERIFIED | Live, phases 1 and 4 (`hostile-zombie.damages-unit`). |
| Explosions | IMPLEMENTED AND VERIFIED | Live world explosions with NPC sources, both modes. |
| Projectile shooter resolution | IMPLEMENTED AND VERIFIED | Live: arrow with a NULL shooter resolves to its bot; cross-army and same-army cases above. |
| Leader protection | NOT_TESTED live | Needs a connected Player leader. Unit tests cover the rule (`ArmyIsolationTest`). |
| Combat target selection (live) | NOT_TESTED live | `CombatManager.engage` needs `Bukkit.getPlayer(leader)`. No player client in the harness. Target validation is unit tested (`CombatRulesTest`). |
| Chunk ticket: movement | IMPLEMENTED AND VERIFIED | Live, phase 1: a unit teleported from chunk (18,0) to (20,0) ends with the ticket on the new chunk only. Old chunk unticketed and not force-loaded; intermediate chunk never ticketed. |
| Chunk ticket: army deletion | IMPLEMENTED AND VERIFIED | Live, phase 1: ticket released, chunk not force-loaded, NPC removed. |
| Chunk ticket: ledger rules | IMPLEMENTED AND VERIFIED (unit) | `ChunkTicketManagerTest` (10) and `ChunkTicketLedgerTest` (7): add-before-remove ordering, no duplicates, failed add keeps old ticket, world change, idempotent release, no stale tickets after repeated movement, releaseAll. |
| Chunk ticket: death, Void Link, shutdown, restart | IMPLEMENTED BUT NOT LIVE-VERIFIED | Death and Void Link both go through the removal hooks (`removeDeadBot`, `destroyArmy`); deletion is verified live. Shutdown `releaseAll` and ticket re-acquisition after restart are not checked live. |
| Chunk ticket: refresh cost | IMPLEMENTED BUT NOT LIVE-VERIFIED | Refresh runs every 5 ticks; the ledger makes unchanged positions free. Not measured. |
| Ownership and army registry | IMPLEMENTED AND VERIFIED | Live `ownership.registered.*`, `army.ids.consistent`, `isolation.army-b.separate-army`. |
| Rank armor (Netherite, trims, no Thorns) | IMPLEMENTED AND VERIFIED | Live `equipment.chest-trim.*` and `equipment.no-thorns.*` for SOLDIER, GENERAL, COMMANDER (phase 1 and 2). |
| Rank weapons, shields, off-hand progression | NOT IMPLEMENTED | Not started in this milestone. |
| Usernames | IMPLEMENTED AND VERIFIED | Live `username.valid.*` for each rank. |
| Restart persistence of armies and units | IMPLEMENTED AND VERIFIED | Live phase 2: restored army and 3 units, no duplicate NPCs, spawned after restart. |
| Void Link (own army) | IMPLEMENTED AND VERIFIED | Live phase 2 and 3: all units removed, repeat is a no-op, no orphan NPCs after restart. |
| Void Link (other leader isolated) | NOT_TESTED | The harness has one Void Link army in phase 2; isolation is covered by `ArmyRegistryTest` only. |
| Totem identity (PDC) | IMPLEMENTED AND VERIFIED | Live `totem.custom.*`, `totem.vanilla.rejected`, `totem.name-only-spoof.rejected`. |
| Totem activation event path (ACTIVATION_ONLY, TOTEM_DESTROYED, ADMIN_RECALL) | NOT_TESTED | Needs `EntityResurrectEvent` from a real player. |
| Commands (`/null` subcommands, permissions, tab completion) | IMPLEMENTED BUT NOT LIVE-VERIFIED | Code exists. Commands need a Player sender; the harness has none. |
| FOLLOW, GUARD, PASSIVE, REGROUP | IMPLEMENTED BUT NOT LIVE-VERIFIED | Mode and regroup code exists; not exercised live. |
| Combat assist and defense | IMPLEMENTED BUT NOT LIVE-VERIFIED | Code exists; live path needs a connected leader (NOT_TESTED). |
| Build (construction) | BLOCKED | WorldEdit/FAWE runtime is not available for Paper 1.21.11 with Java 21 bytecode. Physical placement is NOT_TESTED. |
| Schematic parsing (`.schem`) | NOT IMPLEMENTED | No verified parser on a real `.schem` file. |
| Sentinel integration | NOT IMPLEMENTED | Sentinel is installed on the test server only. The plugin does not call Sentinel. |
| Skins | PARTIALLY IMPLEMENTED | Unconfigured skin is reported and the NPC is kept (`skin.failure.handled`). Applying a valid signed skin is NOT_TESTED (no signed texture available offline). |
| Multi-army and lifecycle stress | NOT IMPLEMENTED | Not started. |

## Blockers

1. **WorldEdit / FAWE runtime.** No runnable Java 21 build for Paper 1.21.11 found on EngineHub or Modrinth (WorldEdit 7.4.x is class version 69, and `-dist` jars are not published for 7.3.19 or 7.4.6). Construction stays behind the `BLOCKED` label until a runnable build is pinned and tested.
2. **Player client.** The harness has no connected player. Commands, leader protection, live combat target selection and the totem activation event path need one.

## Remaining work

Not done in this milestone: rank weapons and off-hand progression, live command and permission tests, combat assist and defense live tests, FOLLOW/GUARD/PASSIVE/REGROUP live tests, Sentinel integration, schematic parsing and physical construction, the totem activation event path, skin application and visibility, and the multi-army stress scenario.

## Diagnostics

- The friendly-fire projectile check records the last damage event (damager, cause, cancelled, victim) in its detail, so a failure is diagnosable from `functional-results.txt`.
- The restore path logs each restored unit (NPC id, entity state, location). These lines are kept because restore failures are otherwise hard to see.
- The `FT-DIAG` timeline logging was removed earlier in this milestone's history; it is not present in the current harness.
