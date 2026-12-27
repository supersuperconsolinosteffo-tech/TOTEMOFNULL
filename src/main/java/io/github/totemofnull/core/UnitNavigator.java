package io.github.totemofnull.core;

import io.github.totemofnull.core.MovementPolicy.Owner;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The only class that issues navigation commands to a Citizens NPC. Every command names its owner, and it is refused
 * when the unit's current activity belongs to another owner. A handover to a different owner cancels the previous
 * path first, so no NPC carries a stale destination into a new activity.
 *
 * <p>A stalled or ended path is retried a bounded number of times, then the unit holds until its goal moves by
 * {@link #REARM_DISTANCE}. Nothing in this class teleports a unit. Main thread only.
 */
public final class UnitNavigator {

    /** Result of one controller pass for a unit. */
    public enum Outcome { MOVING, ARRIVED, WAITING, FAILED, REFUSED }

    /** A goal moves this far before a unit with a failed path is given another attempt. */
    static final double REARM_DISTANCE = 3.0;
    /**
     * A unit whose path failed is also re-armed after this many ticks, even if its goal has not moved. Without this, a
     * unit stranded by a failed path toward a stationary leader (FOLLOW, GUARD anchor) never tries again.
     */
    static final int REARM_TICKS = 200;
    /** A destination moves this far before a new path is issued, which limits path recalculation. */
    static final double REPATH_DISTANCE = 2.0;

    private final Logger log;
    private final Map<UUID, Assignment> assignments = new HashMap<>();

    private static final class Assignment {
        final Owner owner;
        final PathProgress progress = new PathProgress();
        Location destination;
        UUID entity;
        Location lastLocation;
        boolean failed;
        Location failedAt;
        int failedTicks;

        Assignment(Owner owner) {
            this.owner = owner;
        }
    }

    public UnitNavigator(Logger log) {
        this.log = log;
    }

    /**
     * One pass of the navigation controller for a unit that moves toward a location.
     *
     * @param goalForAttempt goal for the current attempt; the argument is the number of failed attempts so far, so a
     *                       retry can use another slot around the same anchor
     * @param arrival        distance at which the unit counts as arrived
     * @param elapsedTicks   ticks since the previous pass
     */
    public Outcome drive(Bot bot, NPC npc, Owner who, IntFunction<Location> goalForAttempt, double arrival, int elapsedTicks) {
        if (!MovementPolicy.accepts(who, bot.state())) {
            return Outcome.REFUSED;
        }
        if (!isSpawned(npc)) {
            return Outcome.WAITING;
        }
        Assignment a = assignmentFor(bot, npc, who);
        Location goal = goalForAttempt.apply(a.progress.failures());
        if (goal == null || goal.getWorld() == null) {
            return Outcome.WAITING;
        }
        if (a.failed) {
            a.failedTicks += elapsedTicks;
            boolean goalMoved = a.failedAt.distance(goal) > REARM_DISTANCE;
            if (!goalMoved && a.failedTicks < REARM_TICKS) {
                return Outcome.FAILED;
            }
            a.failed = false;
            a.failedAt = null;
            a.failedTicks = 0;
            a.progress.reset();
            goal = goalForAttempt.apply(0);
        }
        Entity self = npc.getEntity();
        if (self.getWorld() != goal.getWorld()) {
            return Outcome.WAITING;
        }
        if (!isLoaded(goal)) {
            cancel(npc);
            a.destination = null;
            return Outcome.WAITING;
        }
        double distance = self.getLocation().distance(goal);
        boolean navigating = npc.getNavigator().isNavigating();
        PathProgress.Verdict verdict = a.progress.observe(distance, arrival, navigating, moved(a, self), elapsedTicks);
        return apply(bot, npc, a, goal, verdict, navigating);
    }

    /**
     * One pass of the navigation controller for a unit that chases a living entity. The unit is never told to
     * approach a stale position: Citizens follows the entity itself.
     */
    public Outcome driveEntity(Bot bot, NPC npc, Owner who, LivingEntity target, double reach, int elapsedTicks) {
        if (!MovementPolicy.accepts(who, bot.state())) {
            return Outcome.REFUSED;
        }
        if (!isSpawned(npc) || target == null || !target.isValid()) {
            return Outcome.WAITING;
        }
        Assignment a = assignmentFor(bot, npc, who);
        if (a.entity == null || !a.entity.equals(target.getUniqueId())) {
            cancel(npc);
            a.entity = target.getUniqueId();
            a.failed = false;
            a.failedAt = null;
            a.destination = null;
            a.progress.reset();
            a.progress.issued();
            npc.getNavigator().setTarget(target, false);
        }
        if (a.failed) {
            return Outcome.FAILED;
        }
        Entity self = npc.getEntity();
        if (self.getWorld() != target.getWorld()) {
            return Outcome.WAITING;
        }
        double distance = self.getLocation().distance(target.getLocation());
        boolean navigating = npc.getNavigator().isNavigating();
        PathProgress.Verdict verdict = a.progress.observe(distance, reach, navigating, moved(a, self), elapsedTicks);
        switch (verdict) {
            case ARRIVED -> {
                cancel(npc);
                return Outcome.ARRIVED;
            }
            case FAILED -> {
                cancel(npc);
                a.failed = true;
                a.failedTicks = 0;
                a.failedAt = target.getLocation();
                log.log(Level.FINE, "Unit {0} could not reach its target and disengages", bot.username());
                return Outcome.FAILED;
            }
            case RETRY -> {
                npc.getNavigator().setTarget(target, false);
                a.progress.issued();
                return Outcome.MOVING;
            }
            default -> {
                if (!navigating) {
                    npc.getNavigator().setTarget(target, false);
                }
                return Outcome.MOVING;
            }
        }
    }

    /** Cancels the unit's path and forgets its assignment, whatever the owner. Safe for a missing NPC. */
    public void release(UUID botId, NPC npc) {
        if (assignments.remove(botId) != null) {
            cancel(npc);
        }
    }

    /** Like {@link #release(UUID, NPC)}, but only when {@code owner} holds the unit's path. */
    public void releaseOwnedBy(UUID botId, NPC npc, Owner owner) {
        Assignment a = assignments.get(botId);
        if (a != null && a.owner == owner) {
            release(botId, npc);
        }
    }

    public boolean hasAssignment(UUID botId) {
        return assignments.containsKey(botId);
    }

    /** True when the unit's last path failed and its goal has not moved far enough to try again. */
    public boolean hasFailed(UUID botId) {
        Assignment a = assignments.get(botId);
        return a != null && a.failed;
    }

    private Outcome apply(Bot bot, NPC npc, Assignment a, Location goal, PathProgress.Verdict verdict,
                          boolean navigating) {
        switch (verdict) {
            case ARRIVED -> {
                cancel(npc);
                a.destination = null;
                return Outcome.ARRIVED;
            }
            case FAILED -> {
                cancel(npc);
                a.destination = null;
                a.failed = true;
                a.failedTicks = 0;
                a.failedAt = goal;
                log.log(Level.FINE, "Unit {0} has no path to its goal and holds position", bot.username());
                return Outcome.FAILED;
            }
            case RETRY -> {
                issue(npc, a, goal, true);
                return Outcome.MOVING;
            }
            default -> {
                if (a.destination == null || a.destination.distance(goal) > REPATH_DISTANCE) {
                    issue(npc, a, goal, false);
                } else if (!navigating) {
                    issue(npc, a, goal, false);
                }
                return Outcome.MOVING;
            }
        }
    }

    private void issue(NPC npc, Assignment a, Location goal, boolean fresh) {
        npc.getNavigator().setTarget(goal);
        a.destination = goal.clone();
        a.entity = null;
        if (fresh) {
            a.progress.issued();
        }
    }

    private Assignment assignmentFor(Bot bot, NPC npc, Owner who) {
        Assignment a = assignments.get(bot.id());
        if (a != null && a.owner == who) {
            return a;
        }
        if (a != null) {
            cancel(npc);
        }
        a = new Assignment(who);
        assignments.put(bot.id(), a);
        return a;
    }

    private static double moved(Assignment a, Entity self) {
        Location here = self.getLocation();
        double moved = 0.0;
        if (a.lastLocation != null && a.lastLocation.getWorld() == here.getWorld()) {
            moved = here.distance(a.lastLocation);
        }
        a.lastLocation = here.clone();
        return moved;
    }

    private static void cancel(NPC npc) {
        if (npc != null && npc.isSpawned()) {
            npc.getNavigator().cancelNavigation();
        }
    }

    private static boolean isSpawned(NPC npc) {
        return npc != null && npc.isSpawned() && npc.getEntity() != null;
    }

    private static boolean isLoaded(Location location) {
        World world = location.getWorld();
        return world != null && world.isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }
}
