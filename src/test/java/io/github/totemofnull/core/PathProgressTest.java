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

    @Test
    void prematureEndAfterProgressResumesWithoutCountingAFailure() {
        PathProgress p = new PathProgress();
        p.issued();
        assertEquals(PathProgress.Verdict.MOVING, p.observe(5.0, 0.95, true, 0.0, 10, true));
        // Citizens ended the path at 3.0 from the goal: closer than 5.0, so the unit resumes toward the goal.
        assertEquals(PathProgress.Verdict.RESUME, p.observe(3.0, 0.95, false, 0.0, 30, true));
        assertEquals(0, p.failures());
        assertEquals(1, p.resumes());
    }

    @Test
    void prematureEndWithoutProgressStillCountsAFailure() {
        PathProgress p = new PathProgress();
        p.issued();
        assertEquals(PathProgress.Verdict.MOVING, p.observe(1.07, 0.95, true, 0.0, 10, true));
        // The same distance, and the navigator has stopped: no progress, so this is a real failure.
        assertEquals(PathProgress.Verdict.RETRY, p.observe(1.07, 0.95, false, 0.0, 30, true));
        assertEquals(1, p.failures());
        assertEquals(0, p.resumes());
    }

    @Test
    void combatKeepsTheNonResumableRule() {
        PathProgress p = new PathProgress();
        p.issued();
        assertEquals(PathProgress.Verdict.MOVING, p.observe(5.0, 0.95, true, 0.0, 10));
        // Without the resumable flag the same premature end is a failure, as it was before this change.
        assertEquals(PathProgress.Verdict.RETRY, p.observe(3.0, 0.95, false, 0.0, 30));
        assertEquals(0, p.resumes());
    }

    @Test
    void resumesAreBoundedByTheDistanceTheUnitCovers() {
        PathProgress p = new PathProgress();
        p.issued();
        double d = 10.0;
        assertEquals(PathProgress.Verdict.MOVING, p.observe(d, 0.95, true, 0.0, 10, true));
        PathProgress.Verdict last = PathProgress.Verdict.MOVING;
        int guard = 0;
        while (last != PathProgress.Verdict.ARRIVED && guard++ < 200) {
            // Each premature end leaves the unit 0.3 blocks closer: progress, so each is a resume.
            d -= 0.3;
            last = p.observe(d, 0.95, false, 0.0, 30, true);
            assertNotEquals(PathProgress.Verdict.FAILED, last, "a progressing unit must not fail");
            assertNotEquals(PathProgress.Verdict.RETRY, last, "a progressing unit must not count a failure");
        }
        assertEquals(PathProgress.Verdict.ARRIVED, last);
        assertEquals(0, p.failures());
        // Bounded: about (10 - 0.95) / 0.3 resumes, far below the guard.
        assertTrue(p.resumes() <= 35, "resumes=" + p.resumes());
    }

    @Test
    void repeatedPrematureEndsWithoutProgressEventuallyFail() {
        PathProgress p = new PathProgress();
        p.issued();
        assertEquals(PathProgress.Verdict.MOVING, p.observe(1.07, 0.95, true, 0.0, 10, true));
        PathProgress.Verdict last = PathProgress.Verdict.MOVING;
        for (int i = 0; i < 10 && last != PathProgress.Verdict.FAILED; i++) {
            last = p.observe(1.07, 0.95, false, 0.0, 30, true);
        }
        assertEquals(PathProgress.Verdict.FAILED, last);
        assertEquals(0, p.resumes());
    }

    @Test
    void aUnitOutsideTheSettleRadiusIsNotArrivedWhenItStops() {
        // A formation unit that stopped 0.8 from its slot (outside the 0.5 settle radius, inside the 1.45 arrival) must
        // not count as arrived: it is retried, and only accepted at the arrival radius once the retries run out.
        PathProgress p = new PathProgress();
        p.issued();
        PathProgress.Verdict v = p.observe(0.8, 0.5, false, 0.0, 30, true);
        assertTrue(v == PathProgress.Verdict.RETRY || v == PathProgress.Verdict.RESUME, v.toString());
        assertNotEquals(PathProgress.Verdict.ARRIVED, v);
    }

    @Test
    void aUnitWithinTheSettleRadiusIsArrived() {
        PathProgress p = new PathProgress();
        p.issued();
        assertEquals(PathProgress.Verdict.ARRIVED, p.observe(0.4, 0.5, false, 0.0, 30, true));
    }
}
