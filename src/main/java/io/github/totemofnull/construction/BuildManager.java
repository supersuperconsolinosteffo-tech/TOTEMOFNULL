package io.github.totemofnull.construction;

import io.github.totemofnull.config.PluginSettings;
import io.github.totemofnull.core.Army;
import io.github.totemofnull.core.ArmyManager;
import io.github.totemofnull.core.Bot;
import io.github.totemofnull.core.BotState;
import io.github.totemofnull.core.MovementPolicy;
import io.github.totemofnull.npc.NullEquipmentManager;
import io.github.totemofnull.util.LocationUtils;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Runs NPC-operated construction. Each army has at most one session. Builders claim
 * tasks from a shared queue, physically walk to a placement position through the
 * Citizens navigator, and place blocks one at a time. Placement is rate-limited per
 * builder and globally per tick. Combat pauses the session without losing progress.
 */
public final class BuildManager {

    private static final double REACH = 4.5;
    private static final int STUCK_TICKS_BEFORE_RECOVERY = 60;
    private static final int MAX_REPATHS = 3;
    /** Ticks between construction passes (the build task interval). */
    private static final int BUILD_TICK_INTERVAL = 2;
    private static final double TELEPORT_FAR_DISTANCE = 30.0;

    private final Plugin plugin;
    private final PluginSettings settings;
    private final ArmyManager armies;
    private final NullEquipmentManager equipment;
    private final BlockPlacementController placement = new BlockPlacementController();
    private final Map<UUID, BuildSession> sessions = new LinkedHashMap<>();

    public BuildManager(Plugin plugin, PluginSettings settings, ArmyManager armies, NullEquipmentManager equipment) {
        this.plugin = plugin;
        this.settings = settings;
        this.armies = armies;
        this.equipment = equipment;
    }

    public Optional<BuildSession> session(UUID armyId) {
        return Optional.ofNullable(sessions.get(armyId));
    }

    public Collection<BuildSession> sessions() {
        return List.copyOf(sessions.values());
    }

    /**
     * Starts a construction session for the army at the given origin.
     *
     * @throws IllegalStateException    when a session is already active or no units are available
     * @throws IllegalArgumentException when the schematic contains an unsupported block state
     */
    public BuildSession start(Army army, String schematic, BuildPlan plan, Location origin) {
        return start(army, schematic, plan, origin, null);
    }

    /** Starts a session, optionally restoring previously completed progress. */
    public BuildSession start(Army army, String schematic, BuildPlan plan, Location origin,
                              Map<Integer, BuildTaskQueue.Status> progress) {
        if (sessions.containsKey(army.id())) {
            throw new IllegalStateException("This army already has an active build. Use '/null build cancel' first.");
        }
        Set<String> unique = plan.entries().stream().map(BuildPlan.BuildEntry::blockData).collect(Collectors.toSet());
        Optional<String> invalid = placement.firstInvalid(unique);
        if (invalid.isPresent()) {
            throw new IllegalArgumentException("Schematic contains an unsupported block state: " + invalid.get());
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
        BuildTaskQueue queue = new BuildTaskQueue(settings.retryLimit);
        for (BuildPlan.BuildEntry e : plan.entries()) {
            queue.add(origin.getBlockX() + e.dx(), origin.getBlockY() + e.dy(), origin.getBlockZ() + e.dz(), e.blockData());
        }
        queue.sortDeterministically();
        if (progress != null) {
            queue.restoreProgress(progress);
        }
        BuildSession session = new BuildSession(army.id(), schematic, origin.clone(), queue,
                plan.entries().size(), plan.skippedAir(), System.currentTimeMillis());
        sessions.put(army.id(), session);
        for (Bot bot : builders) {
            bot.transitionTo(BotState.BUILD);
        }
        return session;
    }

    /** Builders resume their own configured mode (FOLLOW, GUARD or PASSIVE) when construction ends. */
    private void returnToArmyMode(Army army) {
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.BUILD || bot.state() == BotState.BUILD_PAUSED) {
                bot.transitionTo(bot.mode());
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

    /** Manual pause, for example after a regroup or when the leader leaves. */
    public boolean pause(Army army) {
        BuildSession session = sessions.get(army.id());
        if (session == null) {
            return false;
        }
        session.pause(BuildSession.PauseReason.MANUAL);
        session.releaseAll();
        return true;
    }

    /** Manual resume after a pause. Builders return to BUILD. */
    public boolean resume(Army army) {
        BuildSession session = sessions.get(army.id());
        if (session == null) {
            return false;
        }
        session.resume();
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.FOLLOW || bot.state() == BotState.GUARD || bot.state() == BotState.PASSIVE) {
                bot.transitionTo(BotState.BUILD);
            }
        }
        return true;
    }

    /** Cancels the session. Placed blocks stay; unfinished work is discarded. */
    public boolean cancel(Army army) {
        BuildSession session = sessions.remove(army.id());
        if (session == null) {
            return false;
        }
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

    /** Called on a short fixed interval (every 2 ticks). */
    public void tick() {
        if (sessions.isEmpty()) {
            return;
        }
        int budget = settings.maxGlobalPlacementsPerTick;
        long now = Bukkit.getCurrentTick();
        for (BuildSession session : List.copyOf(sessions.values())) {
            Optional<Army> army = armies.army(session.armyId());
            if (army.isEmpty()) {
                sessions.remove(session.armyId());
                continue;
            }
            if (session.paused()) {
                continue;
            }
            if (session.queue().isFinished()) {
                finish(army.get(), session);
                continue;
            }
            double rate = Bukkit.getTPS()[0] >= 18.0 ? settings.maxBlocksPerSecondPerBot : settings.minBlocksPerSecondPerBot;
            long cooldown = Math.max(1L, Math.round(20.0 / rate));
            int index = 0;
            for (Bot bot : army.get().bots()) {
                if (bot.state() != BotState.BUILD) {
                    continue;
                }
                int slot = index++;
                if (budget <= 0) {
                    break;
                }
                budget = builderStep(session, bot, slot, now, cooldown, budget);
            }
        }
    }

    /** One builder's action for this tick. Returns the remaining global placement budget. */
    private int builderStep(BuildSession session, Bot bot, int slot, long now, long cooldown, int budget) {
        NPC npc = armies.npc(bot);
        if (npc == null || !npc.isSpawned() || npc.getEntity() == null) {
            return budget;
        }
        Entity self = npc.getEntity();
        BuildTaskQueue.Task task = session.currentTask(bot.id());
        if (task == null) {
            task = session.queue().claimNext(bot.id()).orElse(null);
            if (task == null) {
                return budget;
            }
            session.queue().markInProgress(task, bot.id());
            session.setCurrentTask(bot.id(), task);
        }
        Location center = new Location(session.origin().getWorld(), task.x() + 0.5, task.y(), task.z() + 0.5);
        if (self.getWorld() != center.getWorld()) {
            failTask(session, bot, task);
            return budget;
        }
        double distance = self.getLocation().distance(center);
        if (distance > REACH) {
            navigate(session, bot, npc, task, slot, distance);
            return budget;
        }
        session.resetProgress(bot.id());
        armies.navigator().release(bot.id(), npc);
        if (now - bot.lastPlaceTick() < cooldown) {
            return budget;
        }
        BlockPlacementController.Outcome outcome = placement.place(center, task.blockData(), settings.buildingParticles);
        bot.setLastPlaceTick(now);
        if (self instanceof org.bukkit.entity.LivingEntity living) {
            living.swingMainHand();
        }
        switch (outcome) {
            case PLACED -> {
                session.queue().complete(task, bot.id());
                session.recordPlaced(bot.id());
                session.setCurrentTask(bot.id(), null);
            }
            case SKIPPED_AIR -> {
                session.queue().complete(task, bot.id());
                session.recordSkipped();
                session.setCurrentTask(bot.id(), null);
            }
            default -> failTask(session, bot, task);
        }
        return budget - 1;
    }

    private void navigate(BuildSession session, Bot bot, NPC npc, BuildTaskQueue.Task task, int slot, double distance) {
        Location approach = approachFor(session, task, slot);
        int stuck = session.updateProgress(bot.id(), distance);
        if (stuck > STUCK_TICKS_BEFORE_RECOVERY) {
            recover(session, bot, npc, task, approach);
            return;
        }
        // The builder approaches through the navigation owner; BUILD is the owner of this path.
        armies.navigator().drive(bot, npc, MovementPolicy.Owner.BUILD, attempt -> approach, REACH - 0.5,
                BUILD_TICK_INTERVAL);
    }

    /** Recovery ladder: repath, then a short collision-safe tactical teleport, then give up on the task. */
    private void recover(BuildSession session, Bot bot, NPC npc, BuildTaskQueue.Task task, Location approach) {
        session.resetProgress(bot.id());
        Entity self = npc.getEntity();
        double horizontal = Math.hypot(self.getLocation().getX() - approach.getX(), self.getLocation().getZ() - approach.getZ());
        if (settings.tacticalTeleportEnabled && horizontal <= settings.tacticalTeleportRange
                && task.y() > self.getLocation().getY() + 1.5) {
            Location spot = LocationUtils.findStandingSpot(approach, 2);
            if (spot != null) {
                playTeleportEffects(self.getLocation());
                self.teleport(spot);
                playTeleportEffects(spot);
                armies.navigator().release(bot.id(), npc);
                return;
            }
        }
        int attempts = session.incrementRepaths(bot.id());
        armies.navigator().release(bot.id(), npc);
        if (attempts > MAX_REPATHS) {
            failTask(session, bot, task);
            return;
        }
    }

    private void failTask(BuildSession session, Bot bot, BuildTaskQueue.Task task) {
        session.queue().fail(task, bot.id());
        if (task.status() == BuildTaskQueue.Status.FAILED) {
            session.recordFailed();
        }
        session.setCurrentTask(bot.id(), null);
    }

    private Location approachFor(BuildSession session, BuildTaskQueue.Task task, int slot) {
        double spread = ((slot % 5) - 2) * 0.9;
        return new Location(session.origin().getWorld(), task.x() + 0.5 + spread, task.y(), task.z() - 2.5);
    }

    private void playTeleportEffects(Location loc) {
        World world = loc.getWorld();
        if (world != null && settings.tacticalTeleportParticles) {
            world.spawnParticle(Particle.SQUID_INK, loc.clone().add(0, 1, 0), 25, 0.3, 0.6, 0.3, 0.02);
        }
    }

    private void finish(Army army, BuildSession session) {
        sessions.remove(session.armyId());
        returnToArmyMode(army);
        double seconds = Math.max(0.001, (System.currentTimeMillis() - session.startedMillis()) / 1000.0);
        int completed = session.queue().count(BuildTaskQueue.Status.COMPLETED);
        String report = String.format(
                "Build '%s' finished: total %d, completed %d, failed %d, skipped %d, builders %d, elapsed %.1fs, average %.2f blocks/s.",
                session.schematic(), session.totalPlanned(), completed, session.queue().count(BuildTaskQueue.Status.FAILED),
                session.skippedAir(), session.builtBy().size(), seconds, session.placed() / seconds);
        plugin.getLogger().info(report);
        Player leader = Bukkit.getPlayer(army.leader());
        if (leader != null) {
            leader.sendMessage("§8[NULL] §f" + report);
        }
    }
}
