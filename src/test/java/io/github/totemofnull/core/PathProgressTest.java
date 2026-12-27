package io.github.totemofnull.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Stall, retry and failure detection for one navigation goal. Tick-based, no Bukkit. */
class PathProgressTest {

    /** Feeds idle observations until the verdict changes from MOVING, and returns that verdict. */
    private static PathProgress.Verdict idleUntilVerdict(PathProgress p, double distance, boolean navigating) {
        for (int i = 0; i < 100; i++) {
            PathProgress.Verdict v = p.observe(distance, 2.0, navigating, 0.0, 10);
            if (v != PathProgress.Verdict.MOVING) {
                return v;
            }
        }
        fail("no verdict after 100 observations");
        return null;
    }

    @Test
    void arrivalWithinToleranceEndsThePath() {
        PathProgress p = new PathProgress();
        assertEquals(PathProgress.Verdict.ARRIVED, p.observe(1.5, 2.0, true, 0.0, 10));
    }

    @Test
    void closingInOnTheGoalCountsAsProgressEvenWithoutMovementSample() {
        PathProgress p = new PathProgress();
        assertEquals(PathProgress.Verdict.MOVING, p.observe(12.0, 2.0, true, 0.0, 10));
        assertEquals(PathProgress.Verdict.MOVING, p.observe(11.0, 2.0, true, 0.0, 10));
        assertEquals(PathProgress.Verdict.MOVING, p.observe(10.0, 2.0, true, 0.0, 10));
    }

    @Test
    void movingUnitIsNeverStalledEvenWhenFarFromGoal() {
        PathProgress p = new PathProgress();
        for (int i = 0; i < 50; i++) {
            assertEquals(PathProgress.Verdict.MOVING, p.observe(20.0, 2.0, true, 0.5, 10),
                    "a unit that moves is making progress");
        }
    }

    @Test
    void idleUnitIsRetriedThenFails() {
        PathProgress p = new PathProgress();
        p.observe(20.0, 2.0, true, 0.0, 10);
        for (int attempt = 1; attempt <= PathProgress.MAX_FAILURES; attempt++) {
            assertEquals(PathProgress.Verdict.RETRY, idleUntilVerdict(p, 20.0, true), "attempt " + attempt);
            assertEquals(attempt, p.failures());
            p.issued();
        }
        assertEquals(PathProgress.Verdict.FAILED, idleUntilVerdict(p, 20.0, true),
                "the goal is abandoned after the retry budget");
    }

    @Test
    void navigatorStoppingBeforeArrivalIsARetryAfterGrace() {
        PathProgress p = new PathProgress();
        assertEquals(PathProgress.Verdict.MOVING, p.observe(10.0, 2.0, false, 0.0, 10), "startup grace");
        assertEquals(PathProgress.Verdict.MOVING, p.observe(10.0, 2.0, false, 0.0, 10), "startup grace");
        assertEquals(PathProgress.Verdict.RETRY, p.observe(10.0, 2.0, false, 0.0, 10));
    }

    @Test
    void arrivalClearsTheFailureHistory() {
        PathProgress p = new PathProgress();
        idleUntilVerdict(p, 20.0, true);
        assertEquals(1, p.failures());
        assertEquals(PathProgress.Verdict.ARRIVED, p.observe(1.0, 2.0, false, 0.0, 10));
        assertEquals(0, p.failures());
    }

    @Test
    void resetRestoresAFailedGoalToFullBudget() {
        PathProgress p = new PathProgress();
        for (int i = 0; i <= PathProgress.MAX_FAILURES; i++) {
            idleUntilVerdict(p, 20.0, true);
            p.issued();
        }
        p.reset();
        assertEquals(0, p.failures());
        assertEquals(PathProgress.Verdict.RETRY, idleUntilVerdict(p, 20.0, true));
    }
}
