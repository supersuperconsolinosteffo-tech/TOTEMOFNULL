package io.github.totemofnull.core;

import io.github.totemofnull.core.MovementPolicy.Owner;
import net.citizensnpcs.api.ai.PathfinderType;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;

import java.util.HashMap;
import java.util.List;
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
 * <p>Teleporting is disabled for every NPC this class drives. Citizens' stuck action can teleport an NPC onto its
 * target when a navigation is cancelled as STUCK (the master-branch default is TeleportStuckAction). On the pinned
 * build (2.0.42-b4200) a fresh NPC reads its default stuck action as null, and no teleport was observed in the live
 * navigation probes, so this setting is a defence in depth rather than a fix for an observed teleport. It is applied
 * before every command this class issues, and the functional harness checks that it survives re-targeting. Long walks
 * are also split into waypoints (see {@link PathSegments}), which keeps each segment within the pathfinding range.
 *
 * <p>A stalled or ended path is retried a bounded number of times, then the unit holds until its goal moves by
 * {@link #REARM_DISTANCE}, or until {@link #REARM_TICKS} have passed. Main thread only.
 */
public final class UnitNavigator {

    /** Result of one controller pass for a unit. */
    public enum Outcome { MOVING, ARRIVED, WAITING, FAILED, REFUSED }

    /** A goal moves this far before a unit with a failed path is given another attempt. See {@link FailedPathState}. */
    static final double REARM_DISTANCE = FailedPathState.REARM_DISTANCE;
    /**
     * A unit whose path failed is also re-armed after this many ticks, even if its goal has not moved. See
     * {@link FailedPathState} for the full retry policy.
     */
    static final int REARM_TICKS = FailedPathState.REARM_TICKS;
    /** A destination moves this far before a new path is issued, which limits path recalculation. */
    static final double REPATH_DISTANCE = 2.0;

    /** Repath distance for formation slots: a slot that moved this far is re-targeted, at most once per update. */
    static final double FORMATION_REPATH = 1.0;
    /**
     * Citizens' A* margins for formation slots. A formation unit uses Citizens' own pathfinder (PathfinderType.CITIZENS),
     * not the Minecraft pathfinder that NPCs use by default. Live evidence (CI 53169923242) showed two causes, both
     * measured on the NPC's own path:
     * <ul>
     * <li>The Minecraft pathfinder ends a path at a node within one block of the destination block (vanilla
     * {@code moveTo} uses a reach of 1). Units stopped one block short and reported COMPLETE.</li>
     * <li>Citizens' A* goal is the block corner the target floors to (VectorGoal), so a path to a slot completes within
     * the stop margin of that corner, up to about 1.2 blocks from the slot (CI 53173162827).</li>
     * </ul>
     * Far from a slot the A* pathfinder is used. Within {@link #FINAL_APPROACH} the unit is sent on an explicit path
     * whose only node is the slot. Completion is within the stop margin of that node, and a corrected aim (see
     * {@link #settleAim}) places the completion point on the slot itself.
     *
     * <p>{@link #FORMATION_PATH_MARGIN} is the distance at which the A* search accepts a node as the goal. The nearest
     * block centre to a block corner is 0.71 away, so 0.75 always reaches a node next to the goal corner.
     */
    static final double FORMATION_PATH_MARGIN = 0.75;
    static final double FORMATION_STOP_MARGIN = 0.10;
    /** Within this distance of its slot a formation unit takes an explicit path to the slot (see above). */
    static final double FINAL_APPROACH = 3.0;
    /**
     * Corrected final-approach paths per slot goal before the unit is accepted at the completion margin. Measured in
     * CI run 53212892859 (commit b63bcf8): units that settled without a correction ended within 0.03 of their slot
     * (mean 0.02), and units that used all 4 corrections ended 0.04-0.10 away (mean 0.075). A unit that curves off
     * the correction line only ends near its slot if it is re-aimed while it is still close, so the budget covers the
     * close-range re-aims (see {@link #REAIM_RADIUS}).
     */
    static final int MAX_CORRECTIONS = 12;
    /**
     * Within this distance of its slot a formation unit that has not settled is re-aimed on every pass, even while
     * Citizens is still walking its previous single-node path. Each re-aim puts the node one margin beyond the slot on
     * the line from the unit's current position, so the unit closes in on the slot instead of completing off to one
     * side of it. This is a closed loop on the slot, driven only by the path; the unit is never moved directly.
     */
    static final double REAIM_RADIUS = 0.5;

    /**
     * The aim for a corrected final approach: the slot moved one margin further along the line from the unit through
     * the slot. Citizens completes a single-node path when the unit is within the margin of that node, so the first
     * point of completion on the straight line from the unit is the slot itself. Returns {x, z}.
     */
    static double[] settleAim(double hereX, double hereZ, double goalX, double goalZ, double margin) {
        double dx = goalX - hereX;
        double dz = goalZ - hereZ;
        double length = Math.hypot(dx, dz);
        if (length < 1e-9) {
            return new double[]{goalX, goalZ};
        }
        return new double[]{goalX + margin * dx / length, goalZ + margin * dz / length};
    }

    /**
     * The completion margin of a formation unit, as configured by {@code formation.stop-margin} (default 0.10, the best
     * value measured in CI run 53201466515; 0.05 did not converge in any trial).
     * Inside the arrival radius but outside this one, the unit keeps walking in (bounded by the usual resume and retry rules), so neighbours do not stop with
     * errors that shrink the physical spacing. If those rules run out, the unit is accepted at the arrival radius.
     */
    static final double FORMATION_SETTLE = 0.03;

    /**
     * Arrival, repath and Citizens margins for one owner's navigation. The values belong to the owner that issues the
     * command: every issued path sets its own margins, so one owner's values never leak into another owner's paths.
     *
     * @param arrival        distance at which the unit counts as arrived
     * @param repath         a goal or destination that moved this far gets a new path
     * @param pathMargin     Citizens pathfinder target distance, or NaN to keep the NPC's own value
     * @param distanceMargin Citizens distance at which the navigator stops moving toward the target, or NaN to keep
     *                       the NPC's own value
     * @param slotArrival    true when the goal is a formation slot: arrival is measured to the real slot, and the aim
     *                       follows the slot on every pass
     * @param citizensPathfinder true when the path uses Citizens' A* pathfinder (formation slots only). Other owners
     *                       keep the NPC's own pathfinder.
     */
    public record Precision(double arrival, double repath, double pathMargin, double distanceMargin,
                            boolean slotArrival, boolean citizensPathfinder, double finalSpeed) {

        /**
         * The tolerances every owner used before formation precision. The Citizens margins of the NPC are left as they
         * are (NaN), so these paths behave as they did before this class set any margins.
         */
        public static Precision standard(double arrival) {
            return new Precision(arrival, REPATH_DISTANCE, Double.NaN, Double.NaN, false, false, 1.0);
        }

        /**
         * Tolerances for a formation slot. The arrival radius must be at most the value given by
         * {@code FormationLayout.arrivalFor}. The Citizens margins are kept inside it (see
         * {@link #FORMATION_PATH_MARGIN} and {@link #FORMATION_STOP_MARGIN}).
         */
        public static Precision formation(double arrival) {
            return formation(arrival, FORMATION_STOP_MARGIN);
        }

        /**
         * Formation tolerances with an explicit stop margin, from the {@code formation.stop-margin} setting. The stop
         * margin is the completion radius of a corrected final approach. A formation unit is settled only within
         * {@link #FORMATION_SETTLE}, which is tighter (see {@link #settleAim}).
         */
        public static Precision formation(double arrival, double stopMargin) {
            return formation(arrival, stopMargin, 1.0);
        }

        /**
         * Formation tolerances with an explicit final-approach speed, as a fraction of the NPC's base speed. The final
         * approach is the last {@link #FINAL_APPROACH} blocks to a slot. A slower final approach lets the unit's speed
         * fall before its completion point, so it does not pass the point and curve away (see the precision notes).
         */
        public static Precision formation(double arrival, double stopMargin, double finalSpeed) {
            return new Precision(arrival, FORMATION_REPATH, Math.min(FORMATION_PATH_MARGIN, arrival),
                    Math.min(stopMargin, arrival), true, true, finalSpeed);
        }

        /** True when the Citizens margins are the NPC's own values. */
        public boolean keepsNpcMargins() {
            return Double.isNaN(distanceMargin);
        }
    }

    private final Logger log;
    private final Map<UUID, Assignment> assignments = new HashMap<>();
    /**
     * The Citizens margins each NPC had before this class first changed them, keyed by NPC id. Standard paths restore
     * these values, so no owner inherits another owner's margins. One pair of doubles per NPC; not removed when a
     * unit is released, because a later owner must still restore the original values.
     */
    private final Map<Integer, double[]> originalMargins = new HashMap<>();
    /** The pathfinder type each NPC had before this class first changed it. Restored on every standard path. */
    private final Map<Integer, PathfinderType> originalPathfinders = new HashMap<>();
    /** The base speed each NPC had before this class first changed it. Restored on every non-final path. */
    private final Map<Integer, Float> originalSpeeds = new HashMap<>();

    private static final class Assignment {
        final Owner owner;
        final PathProgress progress = new PathProgress();
        /** The point the NPC is currently driven toward: an intermediate waypoint or the final goal. */
        Location aim;
        /** The final goal the current aim belongs to. */
        Location aimGoal;
        /** True when the aim is the final goal rather than a waypoint. */
        boolean aimIsFinal;
        /** True when the current path is the explicit final approach to a formation slot (see {@link #FINAL_APPROACH}). */
        boolean finalLeg;
        /** Whether the current path is a formation final approach issued at its final speed. */
        boolean slowLeg;
        /** Corrected final-approach paths issued toward the current slot (see {@link #settleAim}). */
        int corrections;
        Location destination;
        /** The tolerances of the owner that issued the current path. */
        Precision precision;
        UUID entity;
        Location lastLocation;
        /** The goal the last pass received, and the number of passes. Diagnostics only. */
        Location lastGoal;
        int passes;
        final FailedPathState failedPath = new FailedPathState();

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
        return drive(bot, npc, who, goalForAttempt, Precision.standard(arrival), elapsedTicks);
    }

    /** Like {@link #drive(Bot, NPC, Owner, IntFunction, double, int)}, with the owner's full tolerances. */
    public Outcome drive(Bot bot, NPC npc, Owner who, IntFunction<Location> goalForAttempt, Precision precision,
                         int elapsedTicks) {
        double arrival = precision.arrival();
        if (!MovementPolicy.accepts(who, bot.state())) {
            return Outcome.REFUSED;
        }
        if (!isSpawned(npc)) {
            return Outcome.WAITING;
        }
        Assignment a = assignmentFor(bot, npc, who);
        a.precision = precision;
        Location goal = goalForAttempt.apply(a.progress.failures());
        a.lastGoal = goal;
        a.passes++;
        if (!isUsableGoal(npc, goal)) {
            // An invalid or unloadable goal is not evaluated, so it neither counts as a failure nor uses up retry time.
            cancel(npc);
            a.destination = null;
            a.aim = null;
            return Outcome.WAITING;
        }
        Location here = npc.getEntity().getLocation();
        if (a.failedPath.failed()) {
            FailedPathState.Verdict verdict = a.failedPath.tick(coordinates(goal), here.distance(goal) <= arrival,
                    elapsedTicks);
            if (verdict == FailedPathState.Verdict.HOLD) {
                return Outcome.FAILED;
            }
            // Recovered at the goal, or re-armed. Both start from a clean attempt sequence on the unit's own ring slot.
            a.progress.reset();
            a.aim = null;
            if (verdict == FailedPathState.Verdict.RECOVERED) {
                a.destination = null;
                return Outcome.ARRIVED;
            }
            goal = goalForAttempt.apply(0);
            if (!isUsableGoal(npc, goal)) {
                cancel(npc);
                a.destination = null;
                return Outcome.WAITING;
            }
            here = npc.getEntity().getLocation();
        }
        Entity self = npc.getEntity();
        if (a.aim == null || a.aimGoal.distance(goal) > precision.repath()
                || (!a.aimIsFinal && here.distance(a.aim) <= PathSegments.WAYPOINT_ARRIVAL)) {
            // A new segment: the goal changed, the previous waypoint was reached, or this is the first pass.
            double[] next = PathSegments.aimFor(new double[]{here.getX(), here.getY(), here.getZ()},
                    new double[]{goal.getX(), goal.getY(), goal.getZ()});
            a.aimIsFinal = !PathSegments.needsWaypoint(here.distance(goal));
            a.aim = new Location(goal.getWorld(), next[0], next[1], next[2]);
            a.aimGoal = goal.clone();
            a.corrections = 0;
        }
        boolean slotFinal = precision.slotArrival() && a.aimIsFinal;
        if (slotFinal) {
            // The slot is the goal. The A* pathfinder ends a path within the stop margin of the slot itself, so the aim
            // is the slot. The aim follows the slot on every pass. Re-pathing still waits for the repath distance.
            a.aim = goal.clone();
            a.aimGoal = goal.clone();
        }
        if (!isLoaded(a.aim)) {
            cancel(npc);
            a.destination = null;
            return Outcome.WAITING;
        }
        // Arrival at a formation slot is measured to the slot itself, never to the centre used as the aim.
        double distance = slotFinal ? here.distance(goal) : here.distance(a.aim);
        boolean navigating = npc.getNavigator().isNavigating();
        double aimArrival = a.aimIsFinal ? arrival : PathSegments.WAYPOINT_ARRIVAL;
        boolean settling = slotFinal && precision.citizensPathfinder();
        if (settling) {
            // Accepted only at the settle radius, which is tighter than the completion margin (see settleAim). After the
            // corrections are used up, the unit is accepted at the completion margin, as before.
            double accept = a.corrections >= MAX_CORRECTIONS ? precision.distanceMargin() : FORMATION_SETTLE;
            aimArrival = Math.min(aimArrival, accept);
        }
        boolean reaim = settling && navigating && distance <= REAIM_RADIUS;
        if (settling && distance > FORMATION_SETTLE && distance <= arrival
                && a.corrections < MAX_CORRECTIONS && (!navigating || reaim)) {
            // Either Citizens completed the path outside the settle radius, or the unit is close and still walking an old
            // aim. Aim one margin beyond the slot, on the far side from the unit: completion fires at the first point within
            // the margin of that node, which is the slot when the unit is on that line.
            a.corrections++;
            double[] aim = settleAim(here.getX(), here.getZ(), goal.getX(), goal.getZ(), precision.distanceMargin());
            issue(npc, a, new Location(goal.getWorld(), aim[0], goal.getY(), aim[1]), false);
            return Outcome.MOVING;
        }
        // Only formation slots resume after a premature path end. Other owners keep the failure rule unchanged.
        PathProgress.Verdict verdict = a.progress.observe(distance, aimArrival, navigating, moved(a, self), elapsedTicks,
                precision.slotArrival());
        if (settling && verdict == PathProgress.Verdict.FAILED && distance <= arrival) {
            // The retry rules ran out while the unit is inside the arrival radius: accept it there, as before.
            verdict = PathProgress.Verdict.ARRIVED;
        }
        if (verdict == PathProgress.Verdict.ARRIVED && !a.aimIsFinal) {
            // A waypoint is reached, not the goal: the next pass aims at the next segment.
            cancel(npc);
            a.destination = null;
            a.aim = null;
            return Outcome.MOVING;
        }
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
            a.failedPath.clear();
            a.destination = null;
            a.aim = null;
            a.progress.reset();
            a.progress.issued();
            noTeleport(npc);
            // Combat uses the NPC's own margins, whatever a formation owner set on this NPC before.
            applyMargins(npc, Precision.standard(REPATH_DISTANCE), false);
            npc.getNavigator().setTarget(target, false);
        }
        if (a.failedPath.failed()) {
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
                a.failedPath.fail(coordinates(target.getLocation()));
                log.log(Level.FINE, "Unit {0} could not reach its target and disengages", bot.username());
                return Outcome.FAILED;
            }
            case RETRY -> {
                noTeleport(npc);
                npc.getNavigator().setTarget(target, false);
                a.progress.issued();
                return Outcome.MOVING;
            }
            default -> {
                if (!navigating) {
                    noTeleport(npc);
                    npc.getNavigator().setTarget(target, false);
                }
                return Outcome.MOVING;
            }
        }
    }

    /** A goal can be evaluated: it exists, its world is the unit's world, and its chunk is loaded. */
    private static boolean isUsableGoal(NPC npc, Location goal) {
        return goal != null && goal.getWorld() != null && npc.getEntity().getWorld() == goal.getWorld()
                && isLoaded(goal);
    }

    /**
     * Cancels the unit's path and forgets its assignment, whatever the owner. Restores the NPC's own Citizens margins
     * and pathfinder, so the next owner starts from the NPC's defaults. Safe for a missing NPC.
     */
    public void release(UUID botId, NPC npc) {
        if (assignments.remove(botId) != null) {
            cancel(npc);
            if (isSpawned(npc)) {
                applyMargins(npc, Precision.standard(REPATH_DISTANCE), false);
            }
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
        return a != null && a.failedPath.failed();
    }

    /**
     * Read-only description of a unit's navigation for diagnostics: owner, current aim, whether the aim is the final
     * goal, retry state and the time since the last failure. Does not change any state.
     */
    public String describe(UUID botId) {
        Assignment a = assignments.get(botId);
        if (a == null) {
            return "nav=none";
        }
        String aim = a.aim == null ? "-" : fmt(a.aim.getX()) + "," + fmt(a.aim.getY()) + "," + fmt(a.aim.getZ());
        String goal = a.lastGoal == null ? "-" : fmt(a.lastGoal.getX()) + "," + fmt(a.lastGoal.getZ());
        return "nav[owner=" + a.owner + " goal=" + goal + " passes=" + a.passes + " aim=" + aim + " final="
                + a.aimIsFinal + " failed=" + a.failedPath.failed()
                + " failures=" + a.progress.failures() + " failedTicks=" + a.failedPath.failedTicks()
                + " rearms=" + a.failedPath.rearms() + " resumes=" + a.progress.resumes()
                + " corrections=" + a.corrections + " slow=" + a.slowLeg
                + (a.precision == null ? "" : " speed=" + fmt(a.precision.finalSpeed())) + "]";
    }

    private Outcome apply(Bot bot, NPC npc, Assignment a, Location goal, PathProgress.Verdict verdict,
                          boolean navigating) {
        Location aim = a.aim;
        switch (verdict) {
            case ARRIVED -> {
                cancel(npc);
                a.destination = null;
                return Outcome.ARRIVED;
            }
            case FAILED -> {
                cancel(npc);
                a.destination = null;
                a.failedPath.fail(coordinates(goal));
                log.log(Level.FINE, "Unit {0} has no path to its goal and holds position", bot.username());
                return Outcome.FAILED;
            }
            case RETRY -> {
                issue(npc, a, aim, true);
                return Outcome.MOVING;
            }
            case RESUME -> {
                // Citizens ended the path short of the goal while the unit was still closing in: path again to the same
                // aim, and keep the progress record so the resume count stays bounded.
                issue(npc, a, aim, false);
                return Outcome.MOVING;
            }
            default -> {
                boolean enteredFinalApproach = a.precision.citizensPathfinder() && a.aimIsFinal && !a.finalLeg
                        && npc.getEntity().getLocation().distance(aim) <= FINAL_APPROACH;
                if (a.destination == null || a.destination.distance(aim) > a.precision.repath() || enteredFinalApproach) {
                    issue(npc, a, aim, false);
                } else if (!navigating) {
                    issue(npc, a, aim, false);
                }
                return Outcome.MOVING;
            }
        }
    }

    private void issue(NPC npc, Assignment a, Location aim, boolean fresh) {
        noTeleport(npc);
        Location here = npc.getEntity().getLocation();
        a.finalLeg = a.precision.citizensPathfinder() && a.aimIsFinal && here.distance(aim) <= FINAL_APPROACH;
        a.slowLeg = a.finalLeg;
        applyMargins(npc, a.precision, a.slowLeg);
        if (a.finalLeg) {
            // Final approach: a one-node explicit path to the slot. Citizens completes it within the stop margin of the
            // slot itself, not of a block corner (see the class constant comment).
            npc.getNavigator().setTarget(List.of(aim.toVector()));
        } else {
            npc.getNavigator().setTarget(aim);
        }
        a.destination = aim.clone();
        a.entity = null;
        if (fresh) {
            a.progress.issued();
        }
    }

    /**
     * Disables Citizens' stuck action for the NPC's default parameters, which every {@code setTarget} call uses. A
     * stuck navigation then ends instead of teleporting the NPC; the failed path is handled by {@link PathProgress}
     * and the bounded retry above. This is defence in depth on b4200 (see the class comment).
     */
    private static void noTeleport(NPC npc) {
        npc.getNavigator().getDefaultParameters().stuckAction(null);
    }

    /**
     * Sets the Citizens margins and pathfinder for the next path of this NPC. Called before every path the navigator
     * issues. Formation slots use Citizens' A* pathfinder; every other owner gets the NPC's original values.
     */
    private void applyMargins(NPC npc, Precision precision, boolean finalApproach) {
        var params = npc.getNavigator().getDefaultParameters();
        double[] original = originalMargins.computeIfAbsent(npc.getId(),
                id -> new double[]{params.distanceMargin(), params.pathDistanceMargin()});
        PathfinderType originalType = originalPathfinders.computeIfAbsent(npc.getId(), id -> params.pathfinderType());
        float originalSpeed = originalSpeeds.computeIfAbsent(npc.getId(), id -> params.baseSpeed());
        params.baseSpeed(finalApproach ? (float) precision.finalSpeed() : originalSpeed);
        if (precision.keepsNpcMargins()) {
            params.distanceMargin(original[0]).pathDistanceMargin(original[1]);
        } else {
            params.pathDistanceMargin(precision.pathMargin()).distanceMargin(precision.distanceMargin());
        }
        params.pathfinderType(precision.citizensPathfinder() ? PathfinderType.CITIZENS : originalType);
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
        a.precision = Precision.standard(REPATH_DISTANCE);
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

    private static double[] coordinates(Location l) {
        return new double[]{l.getX(), l.getY(), l.getZ()};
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

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }
}
