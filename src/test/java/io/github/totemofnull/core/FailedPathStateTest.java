package io.github.totemofnull.core;

import io.github.totemofnull.core.FailedPathState.Verdict;
import io.github.totemofnull.core.MovementPolicy.Owner;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Retry policy of a failed navigation path (see {@link FailedPathState}). Each test asserts the state transition and
 * the counters, not only that a method was called. Rules that need a live NPC (Citizens cancellation, chunk loading
 * inside the navigator, removal of an NPC) are covered by the live functional harness; this file states what is
 * verified without a server.
 */
class FailedPathStateTest {

    /** The production controller passes ticks in steps of this size (formation.update-interval-ticks). */
    private static final int STEP = 10;

    private static final double[] GOAL = {10.0, 64.0, 10.0};

    /** 1. A stationary valid goal holds for exactly REARM_TICKS, then re-arms once and records one re-arm. */
    @Test
    void stationaryGoalHoldsUntilTheIntervalThenRearms() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        for (int t = 0; t < FailedPathState.REARM_TICKS - STEP; t += STEP) {
            assertEquals(Verdict.HOLD, s.tick(GOAL, false, STEP), "held at " + (t + STEP) + " ticks");
        }
        assertEquals(Verdict.REARM, s.tick(GOAL, false, STEP), "re-armed at exactly REARM_TICKS");
        assertFalse(s.failed(), "a re-arm clears the failed state");
        assertEquals(0, s.failedTicks(), "the wait counter restarts after a re-arm");
        assertEquals(1, s.rearms(), "one completed cycle is recorded");
    }

    /** 2. A goal that moves more than REARM_DISTANCE re-arms at once, before the interval has passed. */
    @Test
    void movingGoalRearmsBeforeTheIntervalWhenItMovesFarEnough() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        assertEquals(Verdict.HOLD, s.tick(GOAL, false, STEP), "a stationary goal holds");
        double[] moved = {GOAL[0] + FailedPathState.REARM_DISTANCE + 0.5, GOAL[1], GOAL[2]};
        assertEquals(Verdict.REARM, s.tick(moved, false, STEP), "a goal that moved beyond the threshold re-arms");
        assertEquals(1, s.rearms());
    }

    /** 2b. A goal that moves a little (inside REARM_DISTANCE) does not re-arm and does not reset the wait. */
    @Test
    void smallGoalMovementHoldsAndKeepsAccruingTime() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        double[] near = {GOAL[0] + 1.0, GOAL[1], GOAL[2]};
        assertEquals(Verdict.HOLD, s.tick(near, false, STEP));
        assertEquals(STEP, s.failedTicks(), "time keeps accruing while the goal moves less than the threshold");
        assertEquals(0, s.rearms());
    }

    /** 3. A changed goal invalidates the old failure: the comparison is against where the goal was when it failed. */
    @Test
    void changedGoalIsComparedWithTheGoalThatFailed() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        double[] far = {GOAL[0] + 50.0, GOAL[1], GOAL[2]};
        assertEquals(Verdict.REARM, s.tick(far, false, STEP), "a goal changed by 50 blocks is a new goal");
        s.fail(far);
        assertEquals(Verdict.HOLD, s.tick(far, false, STEP), "the new failure is measured from the new goal");
        assertEquals(STEP, s.failedTicks(), "the new failure starts its own wait at zero");
    }

    /** 4. An invalid or unreachable goal (no goal this pass) neither re-arms nor accrues time. */
    @Test
    void invalidGoalAccruesNothingAndNeverRearms() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        for (int i = 0; i < 100; i++) {
            assertEquals(Verdict.HOLD, s.tick(null, false, STEP), "no goal holds on every pass");
        }
        assertTrue(s.failed(), "an invalid goal keeps the failed state");
        assertEquals(0, s.failedTicks(), "no wait time accrues while the goal is invalid");
        assertEquals(0, s.rearms(), "no cycle completes while the goal is invalid");
    }

    /** 5. Combat taking ownership clears the state (the navigator replaces the assignment; this is the reset rule). */
    @Test
    void ownershipHandoverClearsFailureHistory() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        s.tick(GOAL, false, STEP);
        s.clear();
        assertFalse(s.failed(), "the failure does not survive a handover");
        assertEquals(0, s.failedTicks());
        assertEquals(Verdict.HOLD, s.tick(GOAL, false, STEP), "a cleared state never re-arms by itself");
        assertEquals(0, s.rearms(), "a handover is not a completed retry cycle");
    }

    /** 6. Combat releasing ownership: the new owner's state starts empty, and no old failure is replayed. */
    @Test
    void newAssignmentStartsWithNoFailureHistory() {
        FailedPathState before = new FailedPathState();
        before.fail(GOAL);
        before.tick(GOAL, false, 100);
        FailedPathState after = new FailedPathState();
        assertFalse(after.failed(), "a fresh assignment has no failure");
        assertEquals(Verdict.HOLD, after.tick(GOAL, false, 10_000), "a fresh assignment never re-arms");
        assertEquals(0, after.failedTicks());
    }

    /** 7. NPC removal: clear() drops the state, and a missing goal afterwards cannot revive it. */
    @Test
    void removalClearsTheStateAndAbandonsTheRetry() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        s.clear();
        assertEquals(Verdict.HOLD, s.tick(null, false, 1000));
        assertFalse(s.failed());
        assertEquals(0, s.rearms(), "removal does not count as a completed cycle");
        assertEquals(Verdict.HOLD, s.tick(GOAL, false, 1000), "no retry after removal");
    }

    /** 8. Chunk unavailable: the navigator passes null when the goal chunk is not loaded, so nothing accrues. */
    @Test
    void unloadedChunkAccruesNothingWhileTheGoalIsUnknown() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        assertEquals(Verdict.HOLD, s.tick(null, false, FailedPathState.REARM_TICKS * 2));
        assertEquals(0, s.failedTicks(), "time spent with the chunk unloaded is not counted against the retry");
        assertEquals(Verdict.HOLD, s.tick(GOAL, false, STEP), "after reload the wait continues from zero");
        assertEquals(STEP, s.failedTicks());
    }

    /** 9. Successful recovery: a unit already at its goal recovers at once, without waiting for the interval. */
    @Test
    void recoveryAtGoalClearsTheStateWithoutAnAttempt() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        assertEquals(Verdict.RECOVERED, s.tick(GOAL, true, STEP), "a unit within arrival of the goal recovers");
        assertFalse(s.failed(), "recovery clears the failed state");
        assertEquals(0, s.rearms(), "a recovery is not a re-arm cycle");
    }

    /** 10. Repeated failures across several windows: each completed window is counted, and the wait restarts. */
    @Test
    void repeatedFailureCyclesAreCountedAcrossWindows() {
        FailedPathState s = new FailedPathState();
        int cycles = 4;
        for (int c = 1; c <= cycles; c++) {
            s.fail(GOAL);
            int ticks = 0;
            Verdict v;
            do {
                v = s.tick(GOAL, false, STEP);
                ticks += STEP;
            } while (v == Verdict.HOLD);
            assertEquals(Verdict.REARM, v, "cycle " + c + " re-arms");
            assertEquals(FailedPathState.REARM_TICKS, ticks, "cycle " + c + " lasts exactly REARM_TICKS");
            assertEquals(c, s.rearms(), "the cycle counter increments once per window");
        }
    }

    /** 11. Cleanup: clear() resets every per-failure field; the cumulative counter is kept for diagnostics only. */
    @Test
    void cleanupResetsThePerFailureStateButKeepsTheDiagnosticCount() {
        FailedPathState s = new FailedPathState();
        s.fail(GOAL);
        while (s.tick(GOAL, false, STEP) == Verdict.HOLD) {
            // run one full window
        }
        s.fail(GOAL);
        s.tick(GOAL, false, STEP);
        s.clear();
        assertFalse(s.failed());
        assertEquals(0, s.failedTicks());
        assertEquals(1, s.rearms(), "the completed cycle stays visible after clear");
    }

    /** 12. No retry while another owner holds navigation: the gate is MovementPolicy, which refuses the request. */
    @Test
    void retryIsGatedByTheOwnerOfTheCurrentActivity() {
        assertFalse(MovementPolicy.accepts(Owner.MOVEMENT, BotState.COMBAT), "movement may not retry during combat");
        assertFalse(MovementPolicy.accepts(Owner.MOVEMENT, BotState.PASSIVE), "a passive unit holds, never retries");
        assertFalse(MovementPolicy.accepts(Owner.COMBAT, BotState.FOLLOW), "combat may not drive a follower");
        assertTrue(MovementPolicy.accepts(Owner.MOVEMENT, BotState.FOLLOW), "the owner of FOLLOW may retry");
    }
}
