package io.github.totemofnull.construction;

import io.github.totemofnull.config.PluginSettings;
import io.github.totemofnull.core.Army;
import io.github.totemofnull.core.ArmyManager;
import io.github.totemofnull.core.Bot;
import io.github.totemofnull.core.BotState;
import io.github.totemofnull.core.MovementPolicy;
import io.github.totemofnull.core.UnitNavigator;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Runs NPC-operated construction. Each army has at most one session. Builders claim tasks from a shared queue,
 * walk to a standing site next to the target through the Citizens navigator (owner BUILD), face the block, and place
 * it. A task is completed only after the world check confirms the planned state. Combat pauses the session without
 * losing progress. Placement is rate-limited per builder and globally per tick.
 *
 * <p>Nothing in this class pastes a schematic. Every block is placed by a single {@link BlockPlacementController}
 * call that is driven by a builder's task.
 */
public final class BuildManager {

    /** Eye height of a standing player, used for reach and facing. */
    static final double EYE_HEIGHT = 1.62;
    /** Maximum distance from the eyes at a standing site to the block centre. Vanilla reach is 4.5. */
    static final double SITE_MAX_EYE_DISTANCE = 3.8;
    /**
     * Reach used for the actual placement, measured from the builder's real eye position. It is larger than the
     * site grid limit so that a builder that arrives a few tenths of a block off the chosen spot can still place.
     */
    static final double PLACE_REACH = 4.5;
    /** Feet distance at which a builder counts as arrived at its standing site. */
    static final double ARRIVAL = 0.9;
    /** Ring radius around the target in which standing sites are searched. */
    static final int SITE_SEARCH_RADIUS = 3;
    private static final int STUCK_TICKS_BEFORE_RECOVERY = 60;
    private static final int MAX_REPATHS = 3;
    /** Feet distance within which a builder that is already in placement reach may place without walking further. */
    static final double NEAR_ARRIVAL = 1.5;
    /** Builder checks (every 2 ticks) that may pass without a placement before the attempt is counted as failed. */
    /**
     * Checks a builder may hold one task without placing. It must cover the whole bounded recovery ladder: each of the
     * {@link #MAX_REPATHS} + 1 attempts needs {@link #STUCK_TICKS_BEFORE_RECOVERY} stuck checks. A shorter limit fired
     * before the ladder could finish, which was the stall in the live phase 11 runs.
     */
    private static final int BUILDER_IDLE_LIMIT = (MAX_REPATHS + 1) * (STUCK_TICKS_BEFORE_RECOVERY + 1) + 20;
    /** Ticks between construction passes (the build task interval). */
    private static final int BUILD_TICK_INTERVAL = 2;

    private final Plugin plugin;
    private final PluginSettings settings;
    private final ArmyManager armies;
    private final BlockPlacementController placement = new BlockPlacementController();
    private final Map<UUID, BuildSession> sessions = new LinkedHashMap<>();

    public BuildManager(Plugin plugin, PluginSettings settings, ArmyManager armies) {
        this.plugin = plugin;
        this.settings = settings;
        this.armies = armies;
    }

    public Optional<BuildSession> session(UUID armyId) {
        return Optional.ofNullable(sessions.get(armyId));
    }

    public Collection<BuildSession> sessions() {
        return List.copyOf(sessions.values());
    }

    /** Starts a new construction session for the army at the given origin. */
    public BuildSession start(Army army, String schematic, BuildPlan plan, Location origin) {
        return start(army, schematic, plan, origin, null);
    }

    /**
     * Starts a session. When {@code progress} is given (a restore), every COMPLETED task is checked against the world
     * first. A task whose block is missing or different is requeued, so nothing is trusted without checking.
     *
     * @throws IllegalStateException    when the army already has a session or no units can build
     * @throws IllegalArgumentException when the server cannot parse a block state in the plan
     */
    public BuildSession start(Army army, String schematic, BuildPlan plan, Location origin,
                              Map<Integer, BuildTaskQueue.Status> progress) {
        if (sessions.containsKey(army.id())) {
            throw new IllegalStateException("This army already has an active build. Use '/null build cancel' first.");
        }
        if (origin.getWorld() == null) {
            throw new IllegalStateException("The origin world is not loaded.");
        }
        List<String> invalid = placement.invalidStates(plan.entries().stream()
                .map(BuildPlan.BuildEntry::blockData).distinct().toList());
        if (!invalid.isEmpty()) {
            throw new IllegalArgumentException("The server cannot place these block states: " + String.join(", ", invalid)
                    + ". Remove them from the schematic.");
        }
        List<Bot> builders = new ArrayList<>();
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.FOLLOW || bot.state() == BotState.GUARD || bot.state() == BotState.PASSIVE) {
                builders.add(bot);
            }
        }
        if (builders.isEmpty()) {
            throw new IllegalStateException("No NULL units are available to build.");
        }
        if (builders.size() > settings.maxConcurrentBuilders) {
            builders = builders.subList(0, settings.maxConcurrentBuilders);
        }
        BuildTaskQueue queue = new BuildTaskQueue(settings.retryLimit);
        for (BuildPlan.BuildEntry e : plan.entries()) {
            queue.add(origin.getBlockX() + e.dx(), origin.getBlockY() + e.dy(), origin.getBlockZ() + e.dz(), e.blockData());
        }
        queue.sortDeterministically();
        if (progress != null) {
            queue.restoreProgress(progress);
            verifyCompleted(queue, origin.getWorld());
        }
        BuildSession session = new BuildSession(army.id(), schematic, plan.rotationDegrees(), origin.clone(), queue,
                plan.entries().size(), plan.skippedAir(), System.currentTimeMillis());
        session.setFingerprint(plan.fingerprint());
        sessions.put(army.id(), session);
        for (Bot bot : builders) {
            bot.transitionTo(BotState.BUILD);
        }
        return session;
    }

    /** Requeues every COMPLETED task whose block in the world does not match the planned state. Main thread only. */
    private void verifyCompleted(BuildTaskQueue queue, World world) {
        int requeued = 0;
        for (BuildTaskQueue.Task task : queue.tasks()) {
            if (task.status() != BuildTaskQueue.Status.COMPLETED) {
                continue;
            }
            // Load the chunk first: an unloaded chunk would otherwise read as a mismatch and requeue finished work.
            world.getChunkAt(task.x() >> 4, task.z() >> 4);
            Location at = new Location(world, task.x(), task.y(), task.z());
            if (!placement.matches(at, task.blockData()) && queue.requeue(task)) {
                requeued++;
            }
        }
        if (requeued > 0) {
            plugin.getLogger().info("Construction restore: " + requeued + " recorded block(s) did not match the world and were requeued.");
        }
    }

    /** Builders resume their own configured mode (FOLLOW, GUARD or PASSIVE) when construction ends. */
    private void returnToArmyMode(Army army) {
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.BUILD || bot.state() == BotState.BUILD_PAUSED) {
                bot.transitionTo(bot.mode());
            }
        }
    }

    /** Releases BUILD-owned navigation of every builder. COMBAT and other owners are not touched. */
    private void releaseBuilders(Army army) {
        for (Bot bot : army.bots()) {
            NPC npc = armies.npc(bot);
            if (npc != null) {
                armies.navigator().releaseOwnedBy(bot.id(), npc, MovementPolicy.Owner.BUILD);
            }
        }
    }

    /** Called when combat begins. Stops new placements and releases in-flight claims. */
    public void pauseForCombat(Army army) {
        BuildSession session = sessions.get(army.id());
        if (session == null) {
            return;
        }
        if (session.pauseReason() != BuildSession.PauseReason.MANUAL) {
            session.pause(BuildSession.PauseReason.COMBAT);
        }
        session.releaseAll();
        releaseBuilders(army);
    }

    /** Called when combat ends or regroup finishes. Resumes exactly the remaining work. */
    public void resumeAfterCombat(Army army) {
        BuildSession session = sessions.get(army.id());
        if (session == null) {
            return;
        }
        if (session.pauseReason() == BuildSession.PauseReason.COMBAT) {
            session.resume();
        }
    }

    /** Manual pause. Builders keep their claims released and show BUILD_PAUSED until resumed. */
    public boolean pause(Army army) {
        BuildSession session = sessions.get(army.id());
        if (session == null || session.paused()) {
            return false;
        }
        session.pause(BuildSession.PauseReason.MANUAL);
        session.releaseAll();
        releaseBuilders(army);
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.BUILD) {
                bot.transitionTo(BotState.BUILD_PAUSED);
            }
        }
        return true;
    }

    /** Manual resume after a pause. Builders return to BUILD. */
    public boolean resume(Army army) {
        BuildSession session = sessions.get(army.id());
        if (session == null || !session.paused()) {
            return false;
        }
        session.resume();
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.BUILD_PAUSED || bot.state() == BotState.FOLLOW
                    || bot.state() == BotState.GUARD || bot.state() == BotState.PASSIVE) {
                bot.transitionTo(BotState.BUILD);
            }
        }
        return true;
    }

    /** Cancels the session. Placed blocks stay; unfinished work is discarded and every claim is released. */
    public boolean cancel(Army army) {
        BuildSession session = sessions.remove(army.id());
        if (session == null) {
            return false;
        }
        session.releaseAll();
        releaseBuilders(army);
        returnToArmyMode(army);
        return true;
    }

    /** Removes the session of a destroyed army without touching NPCs. */
    public void onArmyRemoved(Army army) {
        sessions.remove(army.id());
    }

    /** Releases a removed bot's claim so its work returns to the queue. */
    public void onBotRemoved(Bot bot) {
        BuildSession session = sessions.get(bot.armyId());
        if (session != null) {
            session.releaseBot(bot.id());
        }
    }

    /** Stops every session on plugin shutdown. Placed blocks stay; the restore path reads the saved progress. */
    public void shutdown() {
        for (BuildSession session : List.copyOf(sessions.values())) {
            session.releaseAll();
        }
    }

    /** Called on a short fixed interval (every 2 ticks). Work per tick is bounded by the configured budgets. */
    public void tick() {
        if (sessions.isEmpty()) {
            return;
        }
        int[] budget = {settings.maxGlobalPlacementsPerTick, settings.maxNavigationRequestsPerTick};
        long now = Bukkit.getCurrentTick();
        for (BuildSession session : List.copyOf(sessions.values())) {
            Optional<Army> army = armies.army(session.armyId());
            if (army.isEmpty()) {
                sessions.remove(session.armyId());
                continue;
            }
            releaseUnavailableBuilders(army.get(), session);
            if (session.paused()) {
                continue;
            }
            if (session.queue().isFinished()) {
                finish(army.get(), session);
                continue;
            }
            if (session.queue().isStalled()) {
                stop(army.get(), session, "stopped: " + session.queue().blockedCount()
                        + " block(s) cannot be placed because their support failed");
                continue;
            }
            double rate = Bukkit.getTPS()[0] >= 18.0 ? settings.maxBlocksPerSecondPerBot : settings.minBlocksPerSecondPerBot;
            long cooldown = Math.max(1L, Math.round(20.0 / rate));
            int slot = 0;
            for (Bot bot : army.get().bots()) {
                if (bot.state() != BotState.BUILD) {
                    continue;
                }
                if (budget[0] <= 0) {
                    break;
                }
                try {
                    builderStep(session, bot, slot++, now, cooldown, budget);
                } catch (RuntimeException ex) {
                    // One builder's failure must not stop the other builders or sessions. The attempt is counted as
                    // failed, so the task is retried and eventually reported, never silently held.
                    builderFault(session, bot, ex);
                }
            }
        }
    }

    /** Records an unexpected error from one builder step, logs it, and counts the attempt as failed. */
    private void builderFault(BuildSession session, Bot bot, RuntimeException ex) {
        session.recordFault(bot.username() + ": " + ex);
        plugin.getLogger().log(java.util.logging.Level.WARNING,
                "Construction: builder step failed for " + bot.username() + "; the attempt is counted as failed.", ex);
        BuildTaskQueue.Task task = session.currentTask(bot.id());
        if (task != null) {
            failTask(session, bot, task, "builder fault");
        }
    }

    /** A builder that died, was removed, or left BUILD (for example to COMBAT) gives its claim back. */
    private void releaseUnavailableBuilders(Army army, BuildSession session) {
        for (Bot bot : army.bots()) {
            if (session.currentTask(bot.id()) != null && bot.state() != BotState.BUILD) {
                session.releaseBot(bot.id());
                NPC npc = armies.npc(bot);
                if (npc != null) {
                    armies.navigator().releaseOwnedBy(bot.id(), npc, MovementPolicy.Owner.BUILD);
                }
            }
        }
    }

    /** One builder's action for this tick. Budgets are decremented in place. */
    private void builderStep(BuildSession session, Bot bot, int slot, long now, long cooldown, int[] budget) {
        NPC npc = armies.npc(bot);
        if (npc == null || !npc.isSpawned() || npc.getEntity() == null) {
            return;
        }
        Entity self = npc.getEntity();
        BuildTaskQueue.Task task = session.currentTask(bot.id());
        if (task == null) {
            task = session.queue().claimNext(bot.id()).orElse(null);
            if (task == null) {
                return;
            }
            session.queue().markInProgress(task, bot.id());
            session.setCurrentTask(bot.id(), task);
            session.clearIdle(bot.id());
        }
        // Watchdog: every path below either acts or counts, and a builder that holds a task for too many checks
        // without placing is recovered. No claim can stay with a builder forever.
        if (session.touchIdle(bot.id()) > BUILDER_IDLE_LIMIT) {
            session.clearIdle(bot.id());
            plugin.getLogger().warning("Construction: " + bot.username() + " made no progress on block "
                    + task.x() + "," + task.y() + "," + task.z() + " for " + BUILDER_IDLE_LIMIT + " checks; counted as a failed attempt.");
            session.setSite(bot.id(), null);
            session.resetProgress(bot.id());
            armies.navigator().releaseOwnedBy(bot.id(), npc, MovementPolicy.Owner.BUILD);
            if (session.incrementRepaths(bot.id()) > MAX_REPATHS) {
                failTask(session, bot, task, "watchdog after " + BUILDER_IDLE_LIMIT + " checks, last step "
                        + session.lastStep(bot.id()));
            }
            return;
        }
        World world = session.origin().getWorld();
        if (self.getWorld() != world) {
            failTask(session, bot, task, "builder in another world");
            return;
        }
        int[] site = session.site(bot.id());
        if (site == null || !siteUsable(session, bot, self, task, site)) {
            site = findSite(session, bot, self, task);
            if (site == null) {
                // No usable standing spot right now: count it like a failed approach so the task cannot stall forever.
                if (session.incrementRepaths(bot.id()) > MAX_REPATHS) {
                    failTask(session, bot, task, "no standing site");
                }
                return;
            }
            session.setSite(bot.id(), site);
            session.resetProgress(bot.id());
        }
        Location stand = new Location(world, site[0] + 0.5, site[1], site[2] + 0.5);
        double feet = self.getLocation().distance(stand);
        Location target = new Location(world, task.x() + 0.5, task.y() + 0.5, task.z() + 0.5);
        // A builder that already has the block in placement reach stops walking. Without this, a builder one block
        // short of its site kept navigating and never placed, which is the stall seen in the live phase 11 runs.
        boolean inReach = eyes(self).distance(target) <= PLACE_REACH;
        if (feet > ARRIVAL && !(feet <= NEAR_ARRIVAL && inReach)) {
            if (budget[1] <= 0) {
                session.noteStep(bot.id(), "navigation-budget");
                return;
            }
            budget[1]--;
            UnitNavigator.Outcome outcome = navigate(session, bot, npc, task, stand, feet);
            switch (outcome) {
                case ARRIVED -> {
                    // The navigator reports arrival. The reach check below decides whether the block is placeable.
                }
                case MOVING -> {
                    session.noteStep(bot.id(), "moving");
                    return;
                }
                case WAITING -> {
                    // The goal or the path is not usable right now: count it as a failed approach, so it cannot wait forever.
                    armies.navigator().releaseOwnedBy(bot.id(), npc, MovementPolicy.Owner.BUILD);
                    session.setSite(bot.id(), null);
                    if (session.incrementRepaths(bot.id()) > MAX_REPATHS) {
                        failTask(session, bot, task, "navigation kept waiting for a usable goal");
                    }
                    return;
                }
                case REFUSED -> {
                    // The navigation owner rejected BUILD for this bot state. The task is released, not retried forever.
                    armies.navigator().releaseOwnedBy(bot.id(), npc, MovementPolicy.Owner.BUILD);
                    failTask(session, bot, task, "navigation refused for state " + bot.state());
                    return;
                }
                default -> {
                    return;
                }
            }
        }
        // At the standing site: the planned block must be placed from here, after the navigation has ended.
        session.resetProgress(bot.id());
        armies.navigator().releaseOwnedBy(bot.id(), npc, MovementPolicy.Owner.BUILD);
        Location center = target;
        faceTowards(self, center);
        if (eyes(self).distance(center) > PLACE_REACH) {
            // Out of reach from the real position: choose another spot. Counted, so this cannot repeat forever.
            session.rejectSite(bot.id(), session.site(bot.id()));
            session.setSite(bot.id(), null);
            if (session.incrementRepaths(bot.id()) > MAX_REPATHS) {
                failTask(session, bot, task, "out of reach " + String.format(java.util.Locale.ROOT, "%.2f", eyes(self).distance(center)) + " from eyes");
            }
            return;
        }
        if (now - bot.lastPlaceTick() < cooldown || budget[0] <= 0) {
            session.noteStep(bot.id(), now - bot.lastPlaceTick() < cooldown ? "cooldown" : "placement-budget");
            return;
        }
        session.noteStep(bot.id(), "placing");
        BlockPlacementController.Outcome outcome = placement.place(center, task.blockData(), settings.buildingParticles);
        budget[0]--;
        bot.setLastPlaceTick(now);
        if (self instanceof LivingEntity living) {
            living.swingMainHand();
        }
        switch (outcome) {
            case PLACED -> {
                // The placement is only recorded once the world shows the planned state.
                if (placement.matches(center, task.blockData())) {
                    double distance = eyes(self).distance(center);
                    session.queue().complete(task, bot.id());
                    session.recordPlacement(task, bot.id(), now, distance);
                    session.setCurrentTask(bot.id(), null);
                } else {
                    failTask(session, bot, task, "placed but world shows " + worldState(world, center));
                }
            }
            case ALREADY_PRESENT -> {
                if (placement.matches(center, task.blockData())) {
                    session.queue().complete(task, bot.id());
                    session.recordVerifiedExisting();
                    session.setCurrentTask(bot.id(), null);
                } else {
                    failTask(session, bot, task, "already present but world shows " + worldState(world, center));
                }
            }
            case SKIPPED_AIR -> {
                session.queue().complete(task, bot.id());
                session.recordSkipped();
                session.setCurrentTask(bot.id(), null);
            }
            default -> failTask(session, bot, task, "placement outcome " + outcome + " at " + worldState(world, center));
        }
    }

    /** Drives the builder toward its standing spot. Returns the navigator outcome; a recovery step reports MOVING. */
    private UnitNavigator.Outcome navigate(BuildSession session, Bot bot, NPC npc, BuildTaskQueue.Task task,
                                           Location stand, double distance) {
        int stuck = session.updateProgress(bot.id(), distance);
        if (stuck > STUCK_TICKS_BEFORE_RECOVERY) {
            recover(session, bot, npc, task, stand);
            return UnitNavigator.Outcome.MOVING;
        }
        UnitNavigator.Outcome outcome = armies.navigator().drive(bot, npc, MovementPolicy.Owner.BUILD,
                attempt -> stand, ARRIVAL, BUILD_TICK_INTERVAL);
        if (outcome == UnitNavigator.Outcome.FAILED) {
            recover(session, bot, npc, task, stand);
            return UnitNavigator.Outcome.MOVING;
        }
        return outcome;
    }

    /**
     * Bounded recovery ladder for a stuck builder: repath, then a short tactical step when enabled, then give up
     * on the task after {@link #MAX_REPATHS} attempts. A tactical step is at most the configured range and is never
     * used for ordinary movement.
     */
    private void recover(BuildSession session, Bot bot, NPC npc, BuildTaskQueue.Task task, Location stand) {
        session.resetProgress(bot.id());
        Entity self = npc.getEntity();
        double horizontal = Math.hypot(self.getLocation().getX() - stand.getX(), self.getLocation().getZ() - stand.getZ());
        if (settings.tacticalTeleportEnabled && horizontal <= settings.tacticalTeleportRange
                && task.y() > self.getLocation().getY() + 1.5) {
            // The site has a verified floor and headroom, so a short step onto it is safe.
            playTeleportEffects(self.getLocation());
            self.teleport(stand);
            playTeleportEffects(stand);
            armies.navigator().releaseOwnedBy(bot.id(), npc, MovementPolicy.Owner.BUILD);
            return;
        }
        // A stuck approach abandons this standing site, so the next attempt chooses a different one.
        session.rejectSite(bot.id(), session.site(bot.id()));
        session.setSite(bot.id(), null);
        int attempts = session.incrementRepaths(bot.id());
        armies.navigator().releaseOwnedBy(bot.id(), npc, MovementPolicy.Owner.BUILD);
        if (attempts > MAX_REPATHS) {
            session.setSite(bot.id(), null);
            failTask(session, bot, task, "repath limit reached");
        }
    }

    /** The block state at a location, for failure diagnostics. */
    private static String worldState(World world, Location at) {
        return world == null ? "no-world" : world.getBlockAt(at).getBlockData().getAsString();
    }

    /** Records a failed attempt with its reason: the task returns to PENDING while retries remain, otherwise FAILED. */
    private void failTask(BuildSession session, Bot bot, BuildTaskQueue.Task task, String reason) {
        session.recordFailure(bot.username() + " at " + task.x() + "," + task.y() + "," + task.z() + ": " + reason);
        plugin.getLogger().warning("Construction: attempt at " + task.x() + "," + task.y() + "," + task.z() + " by "
                + bot.username() + " failed (" + reason + "); retries so far " + task.retries());
        session.queue().fail(task, bot.id());
        if (task.status() == BuildTaskQueue.Status.FAILED) {
            session.recordFailed();
        }
        session.setCurrentTask(bot.id(), null);
    }

    /** Whether a standing site is still valid for this task: solid floor, two clear cells, in reach, not taken. */
    private boolean siteUsable(BuildSession session, Bot bot, Entity self, BuildTaskQueue.Task task, int[] site) {
        World world = session.origin().getWorld();
        if (session.siteTakenByOther(site[0], site[1], site[2], bot.id())) {
            return false;
        }
        Location eyes = new Location(world, site[0] + 0.5, site[1] + EYE_HEIGHT, site[2] + 0.5);
        Location center = new Location(world, task.x() + 0.5, task.y() + 0.5, task.z() + 0.5);
        if (eyes.distance(center) > SITE_MAX_EYE_DISTANCE) {
            return false;
        }
        return standable(session, world, site[0], site[1], site[2], bot.id());
    }

    /**
     * Searches a ring of standing sites around the target. A site is standable when the cell below is solid, the feet
     * and head cells are clear, no unfinished planned block is in those cells, the chunk is loaded, and the eyes are in
     * reach. The nearest standable site to the builder wins.
     */
    private int[] findSite(BuildSession session, Bot bot, Entity self, BuildTaskQueue.Task task) {
        World world = session.origin().getWorld();
        int bx = task.x();
        int by = task.y();
        int bz = task.z();
        int[] best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -SITE_SEARCH_RADIUS; dx <= SITE_SEARCH_RADIUS; dx++) {
            for (int dz = -SITE_SEARCH_RADIUS; dz <= SITE_SEARCH_RADIUS; dz++) {
                for (int fy = by + 1; fy >= by - 2; fy--) {
                    int x = bx + dx;
                    int z = bz + dz;
                    if (session.siteRejected(bot.id(), x, fy, z) || !standable(session, world, x, fy, z, bot.id())) {
                        continue;
                    }
                    Location eyes = new Location(world, x + 0.5, fy + EYE_HEIGHT, z + 0.5);
                    Location center = new Location(world, bx + 0.5, by + 0.5, bz + 0.5);
                    if (eyes.distance(center) > SITE_MAX_EYE_DISTANCE) {
                        continue;
                    }
                    double score = self.getLocation().distanceSquared(new Location(world, x + 0.5, fy, z + 0.5));
                    if (score < bestScore) {
                        bestScore = score;
                        best = new int[]{x, fy, z};
                    }
                }
            }
        }
        return best;
    }

    private boolean standable(BuildSession session, World world, int x, int feetY, int z, UUID bot) {
        if (!world.isChunkLoaded(x >> 4, z >> 4) || session.siteTakenByOther(x, feetY, z, bot)) {
            return false;
        }
        Block floor = world.getBlockAt(x, feetY - 1, z);
        Block feet = world.getBlockAt(x, feetY, z);
        Block head = world.getBlockAt(x, feetY + 1, z);
        if (!floor.getType().isSolid() || feet.getType().isSolid() || head.getType().isSolid()) {
            return false;
        }
        if (feet.isLiquid() || floor.isLiquid()) {
            return false;
        }
        // Never stand on a cell that still belongs to unfinished construction.
        for (int y = feetY; y <= feetY + 1; y++) {
            Optional<BuildTaskQueue.Task> planned = session.queue().taskAt(x, y, z);
            if (planned.isPresent() && planned.get().status() != BuildTaskQueue.Status.COMPLETED) {
                return false;
            }
        }
        return true;
    }

    private static Location eyes(Entity self) {
        Location at = self.getLocation();
        return at.clone().add(0, EYE_HEIGHT, 0);
    }

    /** Turns the NPC's head and body toward the block. */
    private static void faceTowards(Entity self, Location target) {
        Location eyes = eyes(self);
        double dx = target.getX() - eyes.getX();
        double dy = target.getY() - eyes.getY();
        double dz = target.getZ() - eyes.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        self.setRotation(yaw, pitch);
    }

    private void playTeleportEffects(Location loc) {
        World world = loc.getWorld();
        if (world != null && settings.tacticalTeleportParticles) {
            world.spawnParticle(Particle.SQUID_INK, loc.clone().add(0, 1, 0), 25, 0.3, 0.6, 0.3, 0.02);
        }
    }

    /** A short human-readable status line for a session. */
    public String describe(BuildSession session) {
        BuildTaskQueue q = session.queue();
        String state = !session.paused() ? "running"
                : session.pauseReason() == BuildSession.PauseReason.COMBAT ? "paused (combat)" : "paused (manual)";
        return String.format("Build '%s' (rotation %d): %d/%d placed, %d pending (%d blocked), %d failed, %d active builder(s), %s.",
                session.schematic(), session.rotationDegrees(), q.count(BuildTaskQueue.Status.COMPLETED), session.totalPlanned(),
                q.count(BuildTaskQueue.Status.PENDING) + q.count(BuildTaskQueue.Status.CLAIMED)
                        + q.count(BuildTaskQueue.Status.IN_PROGRESS), q.blockedCount(), q.count(BuildTaskQueue.Status.FAILED),
                session.activeBuilders(), state);
    }

    /** Ends a session whose work is complete. */
    private void finish(Army army, BuildSession session) {
        sessions.remove(session.armyId());
        releaseBuilders(army);
        returnToArmyMode(army);
        double seconds = Math.max(0.001, (System.currentTimeMillis() - session.startedMillis()) / 1000.0);
        int completed = session.queue().count(BuildTaskQueue.Status.COMPLETED);
        String report = String.format(
                "Build '%s' finished: total %d, completed %d (placed %d, already in place %d), failed %d, skipped air %d, builders %d, elapsed %.1fs.",
                session.schematic(), session.totalPlanned(), completed, session.placed(), session.verifiedExisting(),
                session.queue().count(BuildTaskQueue.Status.FAILED), session.skippedAir(), session.builtBy().size(), seconds);
        plugin.getLogger().info(report);
        notifyLeader(army, "§8[NULL] §f" + report);
    }

    /** Ends a session that cannot finish. Placed blocks stay; the army returns to its own mode. */
    private void stop(Army army, BuildSession session, String reason) {
        sessions.remove(session.armyId());
        session.releaseAll();
        releaseBuilders(army);
        returnToArmyMode(army);
        String report = "Build '" + session.schematic() + "' " + reason + ". Placed blocks were kept.";
        plugin.getLogger().warning(report);
        notifyLeader(army, "§8[NULL] §e" + report);
    }

    private void notifyLeader(Army army, String text) {
        org.bukkit.entity.Player leader = Bukkit.getPlayer(army.leader());
        if (leader != null) {
            leader.sendMessage(text);
        }
    }
}
