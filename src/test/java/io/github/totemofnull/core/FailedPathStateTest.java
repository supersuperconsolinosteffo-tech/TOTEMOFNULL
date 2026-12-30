package io.github.totemofnull.core;

import io.github.totemofnull.core.FailedPathState.Verdict;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Retry policy of a failed navigation path (see {@link FailedPathState}). These tests cover the rules that do not need
 * a live NPC. Teleport safety, chunk loading and Citizens cancellation are tested live, in the functional harness.
 */
class FailedPathStateTest {

    /** The production controller passes ticks in steps of this size (MOVEMENT_TICK_INTERVAL). */
    private static final int STEP = 10;

    private static final double[] GOAL = {10.0, 64.0, 10.0};

    /** A stationary valid goal holds for exactly REARM_TICKS, then re-arms once. */
    @Test
    void stationaryGoalHoldsUntilTheIntervalThenRearms() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        for (int t = 0; t < FailedPathState.REARM_TICKS - STEP; t += STEP) {
            assertEquals(Verdict.HOLD, s.tick(GOAL, STEP), "held at " + (t + STEP) + " ticks");
        }
        assertEquals(Verdict.REARM, s.tick(GOAL, STEP), "re-armed at exactly REARM_TICKS");
        assertFalse(s.failed(), "a re-arm clears the failed state");
        assertEquals(0, s.failedTicks());
    }

    /** A goal that moves more than REARM_DISTANCE re-arms at once, before the interval. */
    @Test
    void movedGoalRearmsBeforeTheInterval() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        assertEquals(Verdict.HOLD, s.tick(GOAL, STEP));
        double[] moved = {GOAL[0] + FailedPathState.REARM_DISTANCE + 0.5, GOAL[1], GOAL[2]};
        assertEquals(Verdict.REARM, s.tick(moved, STEP));
    }

    /** A goal that moves exactly REARM_DISTANCE does not count as moved (the comparison is strict). */
    @Test
    void goalMovedExactlyTheDistanceDoesNotRearm() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        double[] edge = {GOAL[0] + FailedPathState.REARM_DISTANCE, GOAL[1], GOAL[2]};
        assertEquals(Verdict.HOLD, s.tick(edge, STEP));
    }

    /**
     * An invalid goal (null: no world, or a chunk that is not available) accrues no waiting time and never re-arms.
     * When the goal becomes valid again, the wait continues from where it was.
     */
    @Test
    void invalidGoalAccruesNoTimeAndNeverRearms() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        assertEquals(Verdict.HOLD, s.tick(GOAL, STEP));
        for (int i = 0; i < 100; i++) {
            assertEquals(Verdict.HOLD, s.tick(null, STEP));
        }
        assertTrue(s.failed(), "an invalid goal keeps the failed state");
        assertEquals(STEP, s.failedTicks(), "no time accrued while the goal was invalid");
        assertEquals(Verdict.HOLD, s.tick(GOAL, STEP));
    }

    /**
     * Dropping the state (owner change to COMBAT, BUILD or PASSIVE, or removal of the unit) prevents a stale failure
     * from re-arming in the next activity. The next failure starts its wait from zero.
     */
    @Test
    void clearedStateDoesNotLeakIntoTheNextActivity() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        assertEquals(Verdict.HOLD, s.tick(GOAL, 150));
        s.clear();
        assertFalse(s.failed());
        assertEquals(Verdict.HOLD, s.tick(GOAL, 500), "no state, no re-arm");
        s.clear();
        assertFalse(s.failed(), "clear is idempotent");
    }

    /** After a successful recovery (re-arm and arrival), a new failure is counted from zero. */
    @Test
    void newFailureAfterRecoveryStartsItsOwnWait() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        assertEquals(Verdict.REARM, s.tick(GOAL, FailedPathState.REARM_TICKS));
        s.fail(GOAL);
        assertEquals(0, s.failedTicks());
        assertEquals(Verdict.HOLD, s.tick(GOAL, FailedPathState.REARM_TICKS - STEP),
                "the earlier wait does not count toward the new failure");
        assertEquals(Verdict.REARM, s.tick(GOAL, STEP));
    }

    /**
     * Repeated failure: each re-arm allows one new attempt sequence, and the next re-arm waits the full interval again.
     * The state never re-arms twice in one pass, so requests do not overlap.
     */
    @Test
    void repeatedFailureRearmsOncePerInterval() {
        FailedPathState s = new FailedPathState();
        int rearms = 0;
        s.fail(GOAL);
        for (int t = 0; t < 10 * FailedPathState.REARM_TICKS; t += STEP) {
            if (s.tick(GOAL, STEP) == Verdict.REARM) {
                rearms++;
                s.fail(GOAL);
            }
        }
        assertEquals(10, rearms, "one re-arm per REARM_TICKS interval");
    }

    /** A negative elapsed value (a clock that did not advance) never shortens the wait. */
    @Test
    void negativeElapsedTicksDoNotShortenTheWait() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        assertEquals(Verdict.HOLD, s.tick(GOAL, -50));
        assertEquals(0, s.failedTicks());
    }
}
