# TotemOfNull

A Paper plugin for Minecraft 1.21.11 that adds a Totem of Null, a Void Link mechanic, and a NULL NPC army built on Citizens.

**Status: partially implemented.** Live-verified in CI: real-client play, leader melee assist and defense, army isolation, chunk tickets, rank equipment, commands and permissions, the real Totem resurrection path, and Void Link cleanup. Physical schematic construction is live-verified in CI for two fixtures (phases 11–15): NPCs place every block of `ft-wall` and `ft-stair` and the world matches the plan, including combat pause and resume, reassignment after a builder is removed, and restart restore with re-checking of the saved progress. NULL visual identity and formations (phase 16, CI `53012415749`): per-rank armour and trims, FOLLOW rows, GUARD grid, combat interrupt and resume, and REGROUP rebuild are live-verified. Skins are implemented and configurable, but no signed texture is available offline, so a visible skin is **not** verified (`skin.black.applied` is NOT_TESTED). Not yet done: visible skins, multi-army stress tests, armies larger than 9 units in live formation runs, and construction of general schematics beyond these fixtures. The authoritative per-area status, with the evidence for each claim, is in [IMPLEMENTATION_REPORT.md](IMPLEMENTATION_REPORT.md). Status labels used everywhere: `IMPLEMENTED AND VERIFIED`, `IMPLEMENTED BUT NOT LIVE-VERIFIED`, `PARTIALLY IMPLEMENTED`, `BLOCKED`, `NOT IMPLEMENTED`.

## Requirements

- Java 21 and Maven
- Node.js 22 and npm (only for the functional test client in `scripts/ci/test-player`)
- Paper 1.21.11, build 133
- Citizens 2.0.42 (official dist, build 4200)
- Sentinel 2.9.4 (build 534): detected and version-gated at enable. Autonomous Sentinel targeting is disabled for NULL units (the `SentinelTrait` is never left on a NULL NPC) because Sentinel's damage handling altered combat in live testing. Live verified by a real zombie hit: no Sentinel decision, damage applied (see IMPLEMENTATION_REPORT.md).
- WorldEdit / FastAsyncWorldEdit: not used, not installed on the test server, and not required. Construction reads Sponge `.schem` files with its own reader and places blocks only through NPC tasks. The former WorldEdit-based check was removed and replaced by `construction.physical.npc-placement` (phase 11).

## Build

```bash
scripts/fetch-deps.sh server-deps   # pinned Paper, Citizens, Sentinel jars; installs the Sentinel API into ~/.m2
mvn -B clean verify                 # builds target/TotemOfNull.jar and runs the unit tests
```

## Functional tests (live server)

```bash
mvn -B -q package -DskipTests
scripts/functional-test.sh          # phases 1-4 on server-functional/, phase 5 live client (server-live/), phases 6-7 behaviour (server-behaviour/)
                                       # phase 8 three armies (server-multi/), phase 9 TOTEM_DESTROYED (server-totem-destroyed/), phase 10 ADMIN_RECALL (server-admin-recall/)
                                       # phase 11 physical schematic construction (server-construction/)
                                       # phases 12-15 construction lifecycle; phase 16 visual identity and formations (server-formation/)
```

Outputs:

- `functional-results.txt`: every check as `FT|phase|id|PASS|FAIL|NOT_TESTED|detail`
- `functional-summary.txt`: exact totals, the failed checks, and the NOT_TESTED list
- `ft-log-phase<n>.txt` and `server-functional/server-phase<n>.log`: filtered and complete server logs
- The `Functional results` check run on the commit carries the full results text, so it can be read through the Checks API.

The script fails on any FAIL, a missing phase completion, or a mismatch between the checks the harness reports and the lines captured.

Phases:

1. Army A (3 units) and army B (2 units) with inter-army hostility on; isolation checks; a chunk-ticket movement check; army B deleted; `/null` command checks (permissions, usage, requires-army, requires-player, `give` duplicate guard, tab completion) run through the registered PluginCommand.
5. A real client (Mineflayer, `scripts/ci/test-player`) joins as `FtLeader` in a fresh server. It runs `/null spawn` as a chat command, attacks a zombie with real attack packets, and the army assists. A hostile mob damages the leader through the damage API and the army defends. A deopped client is denied spawning. A vanilla Totem pops without activating Void Link. Moving the bound Totem between slots does not activate it. A lethal hit with the bound Totem in the off-hand fires one real resurrection event and voids the army once. The client then quits, and cleanup is checked on the server.
2. Restart; restored units checked; Void Link of army A.
3. Restart; the Void Link is persisted.
4. `combat.inter-army-hostility` set to `false` in the server config; two fresh armies; isolation checks with hostility off.
6. A real client on a fresh server (`server-behaviour/`, `spawn-monsters=false`). Four units. FOLLOW with real movement samples (walks east across the chunk boundary at x=96, then north and south), PASSIVE hold and self-defense, REGROUP travel, combat interrupting FOLLOW and resuming it, GUARD radius, defense inside the area, no pursuit outside, and FOLLOW cancelling GUARD. Ends in GUARD and stops the server.
7. The same data directory on a restarted server. Army, mode, guard point and guard behaviour are restored once; then the army is removed and cleanup is checked.

## CI

`.github/workflows/build.yml`:

1. **build**: pinned dependencies, `mvn -B clean verify`, a `Unit tests` check run with each test's outcome, uploads the jar and reports.
2. **smoke**: headless Paper 1.21.11 with Citizens, Sentinel and TotemOfNull; each must enable and the server must shut down cleanly.
3. **functional**: `scripts/functional-test.sh`, a `Functional results` check run with the full text, uploads diagnostics.

Every job has an explicit timeout. No mandatory step uses `continue-on-error`.

## Manual verification (not automated)

These need a player client on a disposable world and are not verified by the harness:

- Commands not yet automated: `follow`, `guard`, `passive`, `regroup`, `promote`, `killall`, `build` as a connected player.
- Combat against other armies with a connected leader, and PASSIVE behaviour.
- Totem activation modes TOTEM_DESTROYED and ADMIN_RECALL: live-verified in phases 9 and 10. Still NOT_TESTED: pickup transfer of a dropped Totem by a second player, and tab completion for `voidlink` (see `IMPLEMENTATION_REPORT.md`).
- Skins: set `skins.texture` and `skins.signature` to a valid signed texture, then check the NPCs visually.

## Physical schematic construction

An authorized leader runs `/null build <schematic>`. The plugin reads the file, builds a plan, and assigns idle NULL soldiers of that army as builders. Each builder claims one block, walks to a standing spot next to it, faces it, swings its arm, and the block is placed. A task is complete only after the world shows the exact planned block state. Failed attempts return to the queue and are retried. Blocks are never placed by bulk world edits and no NPC is teleported to build.

**Schematic format.** Only Sponge `.schem` version 2 and version 3 are read. Anything else is rejected with a named reason, for example `Unsupported Sponge schematic version 1: supported versions are 2 and 3.`, or `Not a Sponge schematic: no Version tag (legacy .schematic files are not supported).`. Block entities are rejected. Unknown block states are rejected before any task is created, with the exact state named. Rotation is 0, 90, 180 or 270 degrees. The stored offset is recorded, but the leader chooses the origin. Air is skipped by default and never replaces an existing block.

**Commands.** `/null build <schematic>`, `/null build cancel`, `/null build pause`, `/null build resume`, `/null build status`. A second build for an army is refused while one is active. Schematic names may contain only letters, digits, `_` and `-`.

**Limits (`building.*` in `config.yml`).** `max-schematic-bytes` (16 MB), `max-schematic-dimension` (64, 1–256), `max-schematic-blocks` (4096, 1–100000), `max-concurrent-builders` (4, 1–16), `max-navigation-requests-per-tick` (4, 1–64). Placement reach is 4.5 blocks from the NPC's real eye position. The material is virtual: NPCs do not consume inventory.

**Evidence and limits.** Live evidence: phase 11 (fixtures and rejections), and phases 12–15 (lifecycle: combat pause and resume, reassignment after a removed builder, restart save and restore). See `IMPLEMENTATION_REPORT.md`, sections "Physical schematic construction" and "Construction lifecycle completion". Not live-verified: a solid wrong block (it is blocked by design, never destroyed), an unloaded-chunk restore, and general schematics beyond `ft-wall` and `ft-stair`.

## Commands and permissions

`/null` with subcommands `spawn`, `follow`, `guard`, `passive`, `regroup`, `build`, `killall`, `promote`, `give`, `voidlink`. Permission nodes are under `totemofnull.*` in `plugin.yml`. Tab completion only offers subcommands the sender may use.

Status: permission denial, usage, requires-army and requires-player errors, the `give` duplicate guard and permission-filtered tab completion are `IMPLEMENTED AND VERIFIED` (live harness, non-player senders). Successful commands from a connected Player, and the FOLLOW/GUARD/PASSIVE/REGROUP behaviour itself, are `NOT_TESTED` live. See the report.

## Visual identity and formations

Each rank has its own armour trims (netherite armour in every rank; the trim accent differs):

| Rank | Armour trims | Main hand (with shield) |
|---|---|---|
| Soldier | netherite on all pieces | sword |
| General | netherite; redstone accent on the chestplate | sword |
| Commander | netherite; amethyst accent on helmet and chestplate | axe |
| Apex | netherite; quartz accent on all four pieces | sword |

Formations (`formation.*` and `army.follow-distance`): `ROWS` (default) places units in rows behind the leader that face the leader's direction; `RING` is the previous layout, kept as an option. GUARD arranges units in a centred grid around the guard point. Positions are targets for `UnitNavigator`; units are not teleported to them. Combat takes priority: a unit in combat is navigated by combat, and returns to its formation slot afterwards. Each formation slot is recalculated every `formation.update-interval-ticks`.

Skins: see the Configuration section below. Without a valid signed skin, every rank keeps the armour-only look described above.

## Configuration

See `src/main/resources/config.yml`.

**Formation precision:** a ROWS formation slot uses an arrival radius of `(formation.spacing - 0.6) / 2`, clamped to [0.5, 2.0] (0.95 at the default spacing of 2.5). This keeps neighbouring units at least one body width (0.6 blocks) apart. Other owners (BUILD, PASSIVE, REGROUP, COMBAT) keep their own navigation tolerances.

**Formation status:** ROWS FOLLOW and GUARD slots are navigated by Citizens' A* pathfinder with an explicit final approach, a configurable completion margin (`formation.stop-margin`, default 0.10), and a bounded closed-loop correction that aims one margin beyond the slot. After a leader turn, all nine FOLLOW units converge to their rotated slots (max slot error 0.08 in the final CI run `53204554338`, commit `13f4376`). Three independent trials at the default margin measured minimum spacing 2.45, 2.40, and 2.43 against the 2.45 requirement, so the formation acceptance is **not met**. The CI run on the final commit `a748052` (`53206309633`) failed on the same check at 2.41. The v0.1.0-alpha.1 release is not published. See `IMPLEMENTATION_REPORT.md`, section "Precision experiments and closed-loop final approach".

**Skins:** a unit without a valid signed profile gets Citizens' default skin fetch and update turned off, so no request is made for it. A visible black skin requires a valid signed `skins.texture` and `skins.signature`. None is included in the repository, so none is verified (see IMPLEMENTATION_REPORT.md).

**Formation keys:** `formation.type` (`ROWS` or `RING`), `formation.spacing` (1.0–4.0 blocks, default 2.5), `formation.row-width` (1–10 units per row, default 5), `formation.update-interval-ticks` (5–40 ticks, default 10), `army.follow-distance` (default 3.0).

**Skin keys:** `skins.texture` and `skins.signature` are the default skin; `skins.ranks.<RANK>.texture` and `.signature` override it for one rank. Both values must come from a signed profile response: the `value` and `signature` of its `textures` property. The plugin checks only the format (base64, a SKIN entry with a URL, and a present signature). It does not verify the signature and never creates or repairs values. An empty or invalid value leaves the rank on the armour-only look, and the startup log reports each rank's status. No skin is configured in the default configuration, so the default server runs with the armour-only look. Global friendly fire is always disabled and Thorns is always prohibited; the plugin reports any override as a validation error. `combat.inter-army-hostility` (default `true`) controls whether different NULL armies damage each other. Members of the same army never damage each other.

## Layout

```
src/main/java/io/github/totemofnull/   plugin code (commands, combat, config, construction, core, listeners, npc, persistence, totem, util)
src/test/java/                         JUnit 5 unit tests
functional-tests/                      test-only harness plugin (never shipped in TotemOfNull.jar)
scripts/                               dependency fetch, smoke test, functional test, CI helpers
```

## Live regression investigation (behaviour recovery)

The four regressions reported on `6b8bc01` pass on `b6944ea` (CI `52349726737`: functional 222 PASS, 0 FAIL, 3 NOT_TESTED; unit 124/124). The cause of the main failures was not the army code. The functional world spawned natural slimes that killed the scenario leader, so the army lost its leader position. The harness now cancels natural hostile spawns on the functional server. Details, evidence and open items are in `IMPLEMENTATION_REPORT.md` under "Architectural regression investigation".

Harness logs now record leader damage, teleports, respawns and hostile spawns, with ticks and causes. A timed-out wait is a recorded FAIL.

## Navigation audit (current status)

Status: the navigation retry audit is done and one defect is fixed (a unit already at a failed path's goal now recovers at once, and an unloadable goal no longer uses up retry time). The unit suite passes 137 of 137 (CI `52949004647`). Several live retry scenarios are **not** tested yet: a failed attempt by an army unit through `UnitNavigator`, a moving destination under the retry rule, NPC removal with retry state pending, chunk unload during a retry, and cycle-by-cycle measurements. The three-army restart (`void-link.restart-with-three-armies`) is NOT_TESTED: it needs the Phase 8 runner split into save and restore phases. Details, root causes and the measured evidence are in `IMPLEMENTATION_REPORT.md`, section "Navigation audit and regression closure".

The PASSIVE walking-window hold bound (0.75 blocks) now excludes only intervals in which the leader is within 1.0 block of a unit. Every other movement is measured. The 0.75 bound and the stationary-leader check are unchanged.
