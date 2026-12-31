package io.github.totemofnull.core;

/**
 * The failed-path state of one navigation assignment: whether the last path failed, where the goal was when it
 * failed, and how long the unit has waited since. It decides when a failed path is re-armed. It does no Bukkit work,
 * so the rules can be unit tested; {@link UnitNavigator} supplies the goal and the elapsed ticks.
 *
 * <p>Rules (the retry policy):
 * <ul>
 *   <li>A failed path holds until either the goal has moved more than {@link #REARM_DISTANCE} from where it was when the
 *       path failed, or {@link #REARM_TICKS} have elapsed since the failure. Whichever comes first re-arms.</li>
 *   <li>A unit already within arrival of its goal has recovered: the failed state is dropped without a new attempt.</li>
 *   <li>Waiting time accrues only while the goal is known and loadable. A call without a goal (the goal is invalid,
 *       the world is missing or the chunk is unavailable) accrues nothing and never re-arms. The caller passes null in
 *       that case.</li>
 *   <li>A re-arm clears the state. The caller then starts a fresh attempt sequence, so each re-arm allows at most
 *       {@link PathProgress#MAX_FAILURES} retries, and a new failure is counted from zero.</li>
 *   <li>{@link #clear()} drops the state when the assignment changes owner (COMBAT, BUILD, PASSIVE, removal), so no
 *       failure from one activity leaks into the next.</li>
 * </ul>
 */
public final class FailedPathState {

    /** Verdict of one pass while a path is failed. */
    public enum Verdict {
        /** Keep the failed state; no new attempt. */
        HOLD,
        /** The state was cleared; a fresh attempt sequence may start. */
        REARM,
        /** The unit is already at its goal; the state was cleared and no attempt is needed. */
        RECOVERED
    }

    /** A failed goal must move more than this before it re-arms (the goal moved, not the unit). */
    public static final double REARM_DISTANCE = 3.0;
    /**
     * A failed path is also re-armed after this many ticks, even if the goal has not moved. Without this, a unit
     * stranded by a failed path toward a stationary leader would never try again.
     */
    public static final int REARM_TICKS = 200;

    private boolean failed;
    private double[] failedAt;
    private int failedTicks;
    /**
     * Number of re-arms since this state was created. Not reset by {@link #clear()}, so repeated failure cycles of one
     * assignment are visible in diagnostics. It does not influence the retry rules.
     */
    private int rearms;

    /** Records a failed path toward {@code goal} ({x, y, z}). */
    public void fail(double[] goal) {
        failed = true;
        failedAt = goal.clone();
        failedTicks = 0;
    }

    /** Drops the failed state. Safe to call when nothing failed. */
    public void clear() {
        failed = false;
        failedAt = null;
        failedTicks = 0;
    }

    public boolean failed() {
        return failed;
    }

    public int failedTicks() {
        return failedTicks;
    }

    /** How many failed cycles have been re-armed in this assignment. */
    public int rearms() {
        return rearms;
    }

    /**
     * One pass while the path is failed.
     *
     * @param goal         the current goal ({x, y, z}), or null when the goal is invalid or unloadable right now
     * @param atGoal       whether the unit is already within arrival of the goal
     * @param elapsedTicks ticks since the previous pass
     * @return {@link Verdict#RECOVERED} when the unit is at its goal, {@link Verdict#REARM} when the state was cleared
     *         and a new attempt may start, and {@link Verdict#HOLD} otherwise
     */
    public Verdict tick(double[] goal, boolean atGoal, int elapsedTicks) {
        if (!failed || goal == null) {
            return Verdict.HOLD;
        }
        if (atGoal) {
            clear();
            return Verdict.RECOVERED;
        }
        failedTicks += Math.max(0, elapsedTicks);
        boolean goalMoved = distance(failedAt, goal) > REARM_DISTANCE;
        if (!goalMoved && failedTicks < REARM_TICKS) {
            return Verdict.HOLD;
        }
        clear();
        rearms++;
        return Verdict.REARM;
    }

    private static double distance(double[] a, double[] b) {
        double dx = a[0] - b[0];
        double dy = a[1] - b[1];
        double dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
