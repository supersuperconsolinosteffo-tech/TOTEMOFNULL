package io.github.totemofnull.core;

/**
 * Tick-based progress tracking for one navigation goal. A path makes progress when the unit moves or gets closer
 * to its goal. A unit that stays idle for {@link #STALL_TICKS} is considered stalled, and a navigator that stops
 * before arrival is a failed path. A stall triggers a retry; after {@link #MAX_FAILURES} retries the path has failed.
 * This class does no Bukkit work, so it can be unit tested.
 */
public final class PathProgress {

    /**
     * MOVING: keep going. ARRIVED: the goal is reached. RETRY: a failure was counted, issue a new path.
     * RESUME: Citizens ended the path short of the goal but the unit has closed distance since the last observation,
     * so issue a new path toward the same goal. A resume is not a failure, and each one needs new progress, so the
     * number of resumes for one goal is bounded by the starting distance divided by {@link #MOVE_EPSILON}.
     */
    public enum Verdict { MOVING, ARRIVED, RETRY, RESUME, FAILED }

    /** Ticks without progress before a path counts as stalled (3 seconds). */
    public static final int STALL_TICKS = 60;
    /** Retries before the goal is abandoned until it moves. */
    public static final int MAX_FAILURES = 3;
    /** Blocks of movement or approach that count as progress. */
    static final double MOVE_EPSILON = 0.2;
    /** Ticks after issuing a path during which the navigator may still be starting up. */
    static final int START_GRACE_TICKS = 20;

    private double bestDistance = Double.MAX_VALUE;
    private int idleTicks;
    private int sinceIssue;
    private int failures;
    private int resumes;

    /** Called when a new path is issued to a new goal. */
    public void issued() {
        sinceIssue = 0;
        idleTicks = 0;
        bestDistance = Double.MAX_VALUE;
    }

    /** Clears the failure history, for example after arrival or when a failed goal has moved. */
    public void reset() {
        failures = 0;
        resumes = 0;
        issued();
    }

    /** Premature completions of the current goal that were resumed without counting a failure. */
    public int resumes() {
        return resumes;
    }

    public int failures() {
        return failures;
    }

    /**
     * @param distance       current distance to the goal
     * @param arrival        distance at which the goal counts as reached
     * @param navigating     whether the navigator still has an active path
     * @param movedBlocks    how far the unit moved since the previous observation
     * @param elapsedTicks   ticks since the previous observation
     */
    public Verdict observe(double distance, double arrival, boolean navigating, double movedBlocks, int elapsedTicks) {
        return observe(distance, arrival, navigating, movedBlocks, elapsedTicks, false);
    }

    /**
     * Like {@link #observe(double, double, boolean, double, int)}. When {@code resumable} is true, a path that ends
     * short of the goal after the unit has closed distance returns {@link Verdict#RESUME} instead of a failure.
     * COMBAT chases a living entity and keeps the non-resumable rule.
     */
    public Verdict observe(double distance, double arrival, boolean navigating, double movedBlocks, int elapsedTicks,
                           boolean resumable) {
        sinceIssue += Math.max(0, elapsedTicks);
        if (distance <= arrival) {
            reset();
            return Verdict.ARRIVED;
        }
        if (!navigating && sinceIssue > START_GRACE_TICKS) {
            if (resumable && bestDistance != Double.MAX_VALUE && distance < bestDistance - MOVE_EPSILON) {
                // The navigator ended short of the goal, but the unit is closer than at any earlier observation of
                // this goal. The caller issues a new path; bestDistance keeps the progress, so this is bounded.
                bestDistance = distance;
                sinceIssue = 0;
                idleTicks = 0;
                resumes++;
                return Verdict.RESUME;
            }
            return fail();
        }
        boolean progressed = movedBlocks >= MOVE_EPSILON || distance < bestDistance - MOVE_EPSILON;
        bestDistance = Math.min(bestDistance, distance);
        if (progressed) {
            idleTicks = 0;
            return Verdict.MOVING;
        }
        idleTicks += Math.max(0, elapsedTicks);
        return idleTicks >= STALL_TICKS ? fail() : Verdict.MOVING;
    }

    private Verdict fail() {
        failures++;
        idleTicks = 0;
        sinceIssue = 0;
        bestDistance = Double.MAX_VALUE;
        return failures > MAX_FAILURES ? Verdict.FAILED : Verdict.RETRY;
    }
}
