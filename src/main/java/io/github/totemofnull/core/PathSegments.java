package io.github.totemofnull.core;

/**
 * Splits a long walk into pathfinding segments. Citizens cancels a navigation as STUCK when its target is farther
 * than the NPC's pathfinding range (100 blocks by default), and its default stuck action teleports the NPC onto the
 * target. A unit that must travel farther than {@link #SEGMENT_LENGTH} is therefore driven toward intermediate
 * waypoints on the straight line to its goal, so every pathfinding request stays far below that range and no
 * teleport can occur. This class is pure geometry and does no Bukkit work, so it can be unit tested.
 */
public final class PathSegments {

    /** Longest single pathfinding request, far below Citizens' default range of 100 blocks. */
    public static final double SEGMENT_LENGTH = 32.0;
    /** Distance at which an intermediate waypoint counts as reached. The final goal uses the caller's arrival. */
    public static final double WAYPOINT_ARRIVAL = 2.0;

    /** Extra ring radius per failed attempt, so a retry widens the unit's own ring instead of taking a neighbour's. */
    public static final double RETRY_RADIUS_STEP = 1.0;
    /** Failed attempts beyond this do not widen the ring further. */
    public static final int MAX_RETRY_RINGS = 3;

    private PathSegments() {
    }

    /** Ring radius for a unit after {@code failedAttempts} failed paths: the base radius plus one step per failure. */
    public static double retryRadius(double baseRadius, int failedAttempts) {
        return baseRadius + RETRY_RADIUS_STEP * Math.min(Math.max(0, failedAttempts), MAX_RETRY_RINGS);
    }

    /** True when a goal at this distance must be reached through waypoints. */
    public static boolean needsWaypoint(double distanceToGoal) {
        return distanceToGoal > SEGMENT_LENGTH;
    }

    /**
     * The point to aim at next: the goal itself when it is within one segment, otherwise the point
     * {@link #SEGMENT_LENGTH} blocks from {@code from} along the straight line to {@code goal}.
     *
     * @param from current position as {x, y, z}
     * @param goal final goal as {x, y, z}
     * @return a new {x, y, z} array
     */
    public static double[] aimFor(double[] from, double[] goal) {
        double dx = goal[0] - from[0];
        double dy = goal[1] - from[1];
        double dz = goal[2] - from[2];
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!needsWaypoint(distance)) {
            return goal.clone();
        }
        double k = SEGMENT_LENGTH / distance;
        return new double[]{from[0] + dx * k, from[1] + dy * k, from[2] + dz * k};
    }
}
