# TotemOfNull: Implementation Report

## Status vocabulary

Every subsystem is labelled with exactly one of these:

- `IMPLEMENTED_AND_LIVE_VERIFIED`: the production code runs on a real Paper 1.21.11 server, driven by a real client or real Bukkit events, and the harness asserts observable server-side effects in CI.
- `IMPLEMENTED_AND_UNIT_TESTED`: the logic exists and has JUnit tests, but no live check covers the behaviour.
- `IMPLEMENTED_BUT_NOT_LIVE_VERIFIED`: the code exists and is reachable, but no live check covers the behaviour.
- `PARTIALLY_IMPLEMENTED`: some of the required behaviour exists; the rest is missing or unverified.
- `BLOCKED`: an external dependency prevents the work; the evidence is stated.
- `NOT_IMPLEMENTED`: no implementation exists.

A green CI run is not a substitute for these labels. Compilation is not implementation; a unit test is not a live test.

## Environment and pins

- Java 21. Paper 1.21.11-R0.1-SNAPSHOT build 133 (pinned, offline mode on the test server). Citizens 2.0.42 build 4200 (official dist). Sentinel 2.9.4 build 534 (installed on the test server; the plugin does not use it).
- Test client: Mineflayer 4.39.1 (exact pin, locked in `scripts/ci/test-player/package-lock.json`, installed with `npm ci`). Requires Node.js 22 (CI uses `actions/setup-node` with node 22). Mineflayer's own tested-version list includes Minecraft 1.21.11; this was not separately verified beyond the CI runs listed below.
- WorldEdit is not on the test server. `worldedit-core` 7.3.19 is a compile-time API only.
- The build sandbox cannot run Java, Maven, or Paper. All compilation and tests run in GitHub Actions.

## Evidence used in this report

- Latest CI run for the code described here: https://github.com/supersuperconsolinosteffo-tech/TOTEMOFNULL/actions/runs/52094862045 on commit `d6c2d44`. All jobs succeeded.
- Unit tests, same run: 83 total, 83 PASS, 0 FAIL, 0 SKIPPED (13 test classes).
- Functional harness, same run, read from the complete `Functional results` check text: total=143, PASS=139, FAIL=0, NOT_TESTED=4. Per phase (unique checks): phase 1 = 81, phase 2 = 27, phase 3 = 2, phase 4 = 8, phase 5 = 25 (all PASS). The check text repeats the NOT_TESTED lines at its end, which is why the raw line count is higher.
- Live server evidence per phase is printed in the `FT_SUITE_COMPLETE phase=n checks=N` lines; the script fails if a phase's reported count differs from the FT lines captured.
- Annotation feeds on check runs are capped and incomplete. The check-run text is the authoritative record.

## Real-player test infrastructure

- `scripts/ci/test-player/test-player.js` is a headless protocol client (Mineflayer). It joins the Paper server in offline mode as `FtLeader`, so the server creates a real `Player` with inventory, permissions, gamemode and attack handling.
- Control channel: the harness writes `bot-cmd.json` (one command at a time, atomic rename) and the client writes `bot-ack.json`. Actions: `status`, `chat` (real chat command packet), `attackNearest` (real attack packets), `quit`. The client's acknowledgement is only evidence that an action was sent; every gameplay assertion is made from server state (damage events, entity health, army and Citizens registries, resurrect events).
- Phase 5 runs on a fresh server directory (`server-live/`) so that state from phases 1–4 cannot leak into it. The script starts the client only after port 25565 opens, and always stops it.
- Cleanup: the phase removes the zombies it spawned, deletes its army, and checks that no Citizens NPC and no chunk ticket remains. Each CI run starts from a fresh server directory.
- Limitations: one client only; no survival-death test of the client beyond the totem path; the client is offline-mode, so no signed chat profile.

Status: `IMPLEMENTED_AND_LIVE_VERIFIED`. Location: `scripts/ci/test-player/`, `scripts/functional-test.sh` (phase 5), `functional-tests/.../FunctionalTestPlugin.java` (`phaseLive`, `liveSpawnByChat`, `liveLeaderAttack`, `liveDefense`, `liveTotem`, `liveQuit`).

## Area status

| Area | Status | Implementation | Unit evidence | Live evidence (run 52094862045) | Known limitations |
|---|---|---|---|---|---|
| Real Player test infrastructure | IMPLEMENTED_AND_LIVE_VERIFIED | `scripts/ci/test-player/`, phase 5 | n/a | `live.bot.joined-as-real-player`, `live.bot.op-granted`, `live.bot.client-sees-inventory` | One client. Offline mode. |
| Leader attacks hostile → army assists | IMPLEMENTED_AND_LIVE_VERIFIED | `PlayerCombatListener`, `CombatManager.engage`, `CombatManager.attackRound` | `CombatRulesTest`, `ArmyIsolationTest` | `live.bot.client-attack-sent`, `live.combat.leader-melee-damages-hostile` (leaderHits=2), `live.combat.units-assist-leader` (unitHits=3) | Zombie is stationary (AI off) for determinism. |
| Units never damage their leader | IMPLEMENTED_AND_LIVE_VERIFIED | `FriendlyFireProtection`, `BotDamageListener` | `ArmyIsolationTest` | `live.combat.no-unit-damage-to-leader` (0 unit hits on leader) | Checked while the army was engaged with a hostile mob. |
| Hostile damages leader → army defends | IMPLEMENTED_AND_LIVE_VERIFIED | `PlayerCombatListener` ("leader was attacked") | `CombatRulesTest` | `live.defense.leader-damaged-by-hostile` (damage via `Player.damage(amount, source)`), `live.defense.units-defend-leader` (unit hit on attacker, attacker health 20→9.18) | Attacker is stationary; damage is applied through the Bukkit damage API, not a mob's own AI. |
| Target release when the target is removed | IMPLEMENTED_AND_LIVE_VERIFIED | `CombatManager.tick`, `release` | — | `live.combat.released-when-target-removed`, `live.combat.units-stop-pursuing` (no unit in COMBAT) | Only the removal case is live. Out-of-range and PASSIVE release are not. |
| Same-army friendly fire blocked | IMPLEMENTED_AND_LIVE_VERIFIED | `FriendlyFireProtection` | `ArmyIsolationTest` | `isolation.hostility-on.same-army-*.blocked`, phase 4 `isolation.hostility-off.same-army-*` | — |
| Foreign-army hostility ON / OFF | IMPLEMENTED_AND_LIVE_VERIFIED | `FriendlyFireProtection.Side`, config `combat.inter-army-hostility` | `ArmyIsolationTest` (5) | phase 1 `isolation.hostility-on.cross-army-*.damaged`, phase 4 `isolation.hostility-off.cross-army-*.blocked` | — |
| Ordinary hostile mob damages unit | IMPLEMENTED_AND_LIVE_VERIFIED | `BotDamageListener` | — | `isolation.hostility-on.hostile-zombie.damages-unit`, phase 4 counterpart | — |
| Leader protection by a foreign or same-army unit (directed attack) | IMPLEMENTED_AND_UNIT_TESTED | `ArmyIsolationTest` | 5 tests | Covered by `live.combat.no-unit-damage-to-leader` only in the sense that no unit hit the leader. | A directed attack on the leader was not scripted. |
| PASSIVE mode: no initiation, no assist | IMPLEMENTED_BUT_NOT_LIVE_VERIFIED | `CombatManager.engage` returns false for PASSIVE | `BotStateTest` (state rules only) | — | Not scripted in phase 5. |
| FOLLOW / GUARD / REGROUP movement | IMPLEMENTED_BUT_NOT_LIVE_VERIFIED | `ArmyManager.setMode`, `regroup`, `BotState` | `BotStateTest` | Mode command reachable through `/null` (permission checks live) | Not scripted: no check that NPCs move. |
| Commands: usage, requires-army, requires-player, permission denial | IMPLEMENTED_AND_LIVE_VERIFIED | `NullCommand` | — | phase 1 `cmd.*` (non-player senders via the registered PluginCommand); phase 5 `live.command.permission-denied-via-client` (real client, deopped), `live.command.invalid-count-via-client` | — |
| Commands: `/null spawn` from a real client | IMPLEMENTED_AND_LIVE_VERIFIED | `NullCommand.spawn` | — | `live.command.spawn-via-client-chat` (2 units, all spawned in Citizens) | — |
| `give` and the Totem duplicate guard | IMPLEMENTED_AND_LIVE_VERIFIED | `NullCommand.giveTotem`, `holdsNullTotem` | — | `cmd.give.service.first-grant`, `cmd.give.service.no-duplicate`, `live.totem.bound-totem-given` | — |
| Tab completion filtered by permission | IMPLEMENTED_AND_LIVE_VERIFIED | `NullCommandTabCompleter` | — | `tab.subcommands.*`, `tab.give.hidden-without-admin`, `tab.promote.no-army-names-for-console` | — |
| Totem identity (PDC, not name) | IMPLEMENTED_AND_LIVE_VERIFIED | `TotemIdentity` | `TotemIdentityTest` (5) | `totem.custom.*`, `totem.vanilla.rejected`, `totem.name-only-spoof.rejected` | — |
| Totem activation: real resurrection event (ACTIVATION_ONLY) | IMPLEMENTED_AND_LIVE_VERIFIED | `NullTotemListener.onResurrect`, `VoidLinkManager.trigger` | — | `live.totem.custom-resurrect-event-fired` (one OFF_HAND, not cancelled), `live.totem.custom-activation-voids-link`, `live.totem.activation-exactly-once`, `live.totem.player-survived` | Only ACTIVATION_ONLY is live. |
| Vanilla Totem of Undying does not void the link | IMPLEMENTED_AND_LIVE_VERIFIED | `NullTotemListener` (ignores unbound totems) | — | `live.totem.vanilla-popped-normally` (vanilla popped, player alive), `live.totem.vanilla-does-not-void-link` (units 2 → 2) | — |
| Slot movement never activates | IMPLEMENTED_AND_LIVE_VERIFIED | Listener only handles resurrect/death/item-damage | — | `live.totem.slot-movement-no-activation` (off-hand → slot 5 → original slot) | — |
| Void Link cleanup (NPCs, registry, tickets) | IMPLEMENTED_AND_LIVE_VERIFIED | `VoidLinkManager`, `ArmyManager.destroyArmy` | `ArmyRegistryTest` | `live.cleanup.army-and-npcs-removed`, `live.cleanup.chunk-tickets-released`; phase 2 `void-link.*` | Tasks and Sentinel state not checked (Sentinel not integrated). |
| TOTEM_DESTROYED and ADMIN_RECALL modes | IMPLEMENTED_BUT_NOT_LIVE_VERIFIED | `NullTotemListener.onDeath`, `onItemDamage`, `/null voidlink` | — | `cmd.voidlink.wrong-mode` only | Needs a phase with the mode changed in config. |
| Chunk ticket: movement and deletion | IMPLEMENTED_AND_LIVE_VERIFIED | `ChunkTicketManager`, `ChunkTicketLedger` | `ChunkTicketManagerTest` (10), `ChunkTicketLedgerTest` (7) | `chunk.ticket.*`, `chunk.old-chunk.ticket-removed`, `chunk.ticket.released-on-army-deletion` | Shutdown `releaseAll` not checked live. |
| Rank armour (Netherite, FLOW trims, no Thorns) | IMPLEMENTED_AND_LIVE_VERIFIED | `NullNPCFactory`, `NullEquipmentManager` | `ArmorAndEnchantmentTest` (7) | `equipment.chest-trim.*`, `equipment.no-thorns.*`, `restart.equipment.*` | — |
| Rank weapons and shields | IMPLEMENTED_AND_LIVE_VERIFIED | `WeaponPolicy`, `NullEquipmentManager` | `WeaponPolicyTest` (9) | `equipment.weapon.*`, `restart.equipment.*.weapon.*` | No crossbow: no ranged combat mode exists. |
| Usernames | IMPLEMENTED_AND_LIVE_VERIFIED | `NullNameGenerator` | `NullNameGeneratorTest` (8) | `username.valid.*` | — |
| Restart persistence of armies and units | IMPLEMENTED_AND_LIVE_VERIFIED | `DataManager`, `TotemOfNullPlugin.restoreState` | `DataManagerTest` (3) | phase 2 `restart.*` (spawned after restart, no duplicates) | Restart with a connected client is not tested. |
| Army isolation (phase-level) | IMPLEMENTED_AND_LIVE_VERIFIED | `FriendlyFireProtection`, `CombatManager.candidate` | `ArmyIsolationTest` (5) | see isolation rows above | — |
| Skin configuration and failure path | IMPLEMENTED_AND_LIVE_VERIFIED | `NullSkinManager` | — | `skin.failure.handled` | — |
| Skin applied and visible to a client | NOT_IMPLEMENTED (verification not possible yet) | `NullSkinManager` (no signed texture configured) | — | `skin.black.applied` NOT_TESTED | No signed texture in the repo or on the test server. Client-side appearance is not checked by the client (Mineflayer does not render). |
| Sentinel integration | NOT_IMPLEMENTED | Sentinel 2.9.4 is installed on the test server only | — | `sentinel.integration` NOT_TESTED | Not started in this phase. |
| Schematic parsing and physical construction | BLOCKED | `construction/*` (queue, safety logic) | `BuildTaskQueueTest` (6), `SchematicSafetyAndQueueTest` (6) | `construction.physical.placement` NOT_TESTED | No runnable Java 21 WorldEdit or FAWE build for Paper 1.21.11 found (see Blockers). Not re-investigated in this phase. |
| Combat state cleanup on NPC death or removal | IMPLEMENTED_BUT_NOT_LIVE_VERIFIED | `BotDeathListener`, `ArmyManager.removeDeadBot` | — | — | Not scripted. |
| Multi-army lifecycle stress | NOT_IMPLEMENTED | — | — | — | Not started in this phase. |
| Void Link isolation for a second leader | NOT_TESTED | `ArmyRegistryTest` only | 1 test | `void-link.other-leader-isolated` NOT_TESTED: the harness has one Void Link army in phase 2. | Needs a second army in phase 2. |
| CI pipeline and reporting | IMPLEMENTED_AND_LIVE_VERIFIED | `.github/workflows/build.yml`, `scripts/ci/publish_check.py` | — | Unit and functional check runs published with full text; functional totals checked against per-phase `checks=` counts. | Job logs and artifact blobs are not downloadable from the build sandbox; check runs are the reporting channel. |

## NOT_TESTED checks in the latest run

- `construction.physical.placement`: needs a runnable WorldEdit or FAWE for Paper 1.21.11 on Java 21. Not installed.
- `sentinel.integration`: the plugin does not call Sentinel yet.
- `skin.black.applied`: needs `skins.texture` and `skins.signature` set to a valid signed texture. None is configured or available offline.
- `void-link.other-leader-isolated`: needs a second army in phase 2.

## Blockers

1. **WorldEdit / FAWE runtime.** No runnable Java 21 build for Paper 1.21.11 was found on EngineHub or Modrinth (WorldEdit 7.4.x is class version 69; `-dist` jars are not published for 7.3.19 or 7.4.6). Construction stays `BLOCKED`. This was not re-investigated in the latest phase.
2. **Signed skin texture.** No signed texture is configured. Applying a skin and checking client-side appearance is not possible without one.

## Army behaviour architecture (Priority 1)

Status: `IMPLEMENTED_AND_UNIT_TESTED` for the state model. Not live verified yet.

- Classes: `core/Bot` (mode, activity, combat target held separately), `core/BotState` (transition table), `core/ArmyManager` (`setMode`, `regroup`, `tickMovement`, `moveBot`), `combat/CombatManager` (`engage`, `release`), `persistence/DataManager` (persists the configured mode only).
- Configured mode (FOLLOW, GUARD, PASSIVE) is stored in `Bot.mode` and changed only through `Bot.setMode`. Combat, building and regrouping never overwrite it.
- Mode change during combat takes effect when combat ends. A regroup that arrives during combat resumes after combat. A regroup ends in the unit's configured mode, not always FOLLOW.
- Navigation ownership is by activity: `ArmyManager.tickMovement` owns FOLLOW, GUARD and REGROUP; `CombatManager` owns COMBAT (its old navigation is cancelled on entry); `BuildManager` owns BUILD. PASSIVE holds position and cancels navigation on switch. This is an explicit owner per activity, not yet a separate per-unit controller object.
- Unit tests: `core/BotModelTest` (12 tests) and the updated `ArmyRegistryTest`. CI run 52096737669 on `b4803c0`: unit tests total=96 PASS=96 FAIL=0.
- Not done in this step: a per-unit controller class, failed-navigation recovery, configurable spacing, guard radius enforcement, PASSIVE direct-attack defense policy in `CombatManager`, and live tests for FOLLOW, GUARD, PASSIVE and REGROUP.
- Limitation: the teleport in `moveBot` (distance above 40 blocks) is still a recovery path and not yet removed.

## Remaining work

Not done in this phase, in order of priority:

1. PASSIVE, FOLLOW, GUARD, and REGROUP behaviour checks with real movement, combat interruption and restoration, and restart persistence of mode and guard location.
2. Sentinel integration: configure NULL NPCs, route target selection through `TargetValidator`, and verify attack, leader protection, same-army protection, foreign-army policy, PASSIVE, removal, and restart.
3. Physical construction: re-test the WorldEdit/FAWE runtime with current releases; if it loads, implement schematic loading and NPC placement.
4. Ranged equipment: the crossbow decision is unresolved. No ranged combat mode exists.
5. Skins: configure a valid signed texture fixture, check application and restart, and report visibility as not checked unless a client renders it.
6. Multi-army stress and lifecycle testing (multiple leaders, repeated spawn/restore, leader disconnect, Void Link of one army among several, no leaked tasks or tickets).
7. Void Link in TOTEM_DESTROYED and ADMIN_RECALL modes (needs a phase with the mode changed in config).

## Diagnostics

- The functional check text includes the full detail for every check, so failures are diagnosable from the check run.
- Phase logs: `ft-log-phase<n>.txt` and `server-*/server-phase<n>.log`. Client log: `server-live/bot.log`.
- The `FT-DIAG` timeline logging was removed in an earlier phase; restore failure details are logged per unit and are kept.
