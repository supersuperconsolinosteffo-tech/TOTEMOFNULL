package io.github.totemofnull.construction;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Lifecycle rules of a construction session: claims, reassignment, standing sites and restored progress. */
class BuildLifecycleTest {

    private static BuildSession sessionWith(BuildTaskQueue queue) {
        return new BuildSession(UUID.randomUUID(), "test", 0, null, queue, queue.size(), 0, 0L);
    }

    private static BuildTaskQueue queueOf(int n) {
        BuildTaskQueue q = new BuildTaskQueue(3);
        for (int i = 0; i < n; i++) {
            q.add(i, 0, 0, "minecraft:stone");
        }
        q.sortDeterministically();
        return q;
    }

    private static BuildTaskQueue.Task byIndex(BuildTaskQueue q, int index) {
        return q.tasks().stream().filter(t -> t.index() == index).findFirst().orElseThrow();
    }

    @Test
    void removedBuilderReleasesItsClaimToThePendingQueue() {
        BuildTaskQueue q = queueOf(2);
        BuildSession s = sessionWith(q);
        UUID victim = UUID.randomUUID();
        BuildTaskQueue.Task claimed = q.claimNext(victim).orElseThrow();
        q.markInProgress(claimed, victim);
        s.setCurrentTask(victim, claimed);

        s.releaseBot(victim);

        assertEquals(BuildTaskQueue.Status.PENDING, claimed.status());
        assertNull(claimed.owner());
        assertNull(s.currentTask(victim));
        assertEquals(0, q.count(BuildTaskQueue.Status.IN_PROGRESS));
    }

    @Test
    void anotherBuilderCanClaimTheReleasedTask() {
        BuildTaskQueue q = queueOf(1);
        BuildSession s = sessionWith(q);
        UUID victim = UUID.randomUUID();
        UUID survivor = UUID.randomUUID();
        BuildTaskQueue.Task claimed = q.claimNext(victim).orElseThrow();
        s.setCurrentTask(victim, claimed);
        s.releaseBot(victim);

        BuildTaskQueue.Task again = q.claimNext(survivor).orElseThrow();
        assertSame(claimed, again);
        assertEquals(survivor, again.owner());
    }

    @Test
    void releaseAllKeepsCompletedWorkAndDropsOnlyClaims() {
        BuildTaskQueue q = queueOf(2);
        BuildSession s = sessionWith(q);
        UUID bot = UUID.randomUUID();
        BuildTaskQueue.Task first = q.claimNext(bot).orElseThrow();
        q.markInProgress(first, bot);
        q.complete(first, bot);
        BuildTaskQueue.Task second = q.claimNext(bot).orElseThrow();
        s.setCurrentTask(bot, second);

        s.releaseAll();

        assertEquals(BuildTaskQueue.Status.COMPLETED, first.status());
        assertEquals(BuildTaskQueue.Status.PENDING, second.status());
        assertEquals(0, q.count(BuildTaskQueue.Status.CLAIMED));
        assertEquals(0, q.count(BuildTaskQueue.Status.IN_PROGRESS));
    }

    @Test
    void nullSiteReleasesTheReservationInsteadOfStoringNull() {
        BuildSession s = sessionWith(queueOf(1));
        UUID bot = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        s.setSite(bot, new int[]{4, 5, 6});
        assertTrue(s.siteTakenByOther(4, 5, 6, other));

        s.setSite(bot, null);

        assertNull(s.site(bot));
        assertFalse(s.siteTakenByOther(4, 5, 6, other));
        // A null entry must never make the lookup throw for other builders.
        assertDoesNotThrow(() -> s.siteTakenByOther(0, 0, 0, other));
    }

    @Test
    void failedSiteIsRejectedUntilTheTaskChanges() {
        BuildTaskQueue q = queueOf(2);
        BuildSession s = sessionWith(q);
        UUID bot = UUID.randomUUID();
        BuildTaskQueue.Task task = q.claimNext(bot).orElseThrow();
        s.setCurrentTask(bot, task);
        s.setSite(bot, new int[]{1, 2, 3});

        s.rejectSite(bot, s.site(bot));
        assertTrue(s.siteRejected(bot, 1, 2, 3));
        assertFalse(s.siteRejected(bot, 1, 2, 4));

        // Pausing or pausing-and-resuming keeps the rejection for the same task.
        s.releaseAll();
        assertTrue(s.siteRejected(bot, 1, 2, 3));

        // A new task (here: no task) clears the rejections.
        s.setCurrentTask(bot, null);
        assertFalse(s.siteRejected(bot, 1, 2, 3));
    }

    @Test
    void rejectingNoSiteIsHarmless() {
        BuildSession s = sessionWith(queueOf(1));
        assertDoesNotThrow(() -> s.rejectSite(UUID.randomUUID(), null));
    }

    @Test
    void restoredProgressRequeuesOnlyCompletedTasksThatFailTheWorldCheck() {
        BuildTaskQueue q = queueOf(3);
        q.restoreProgress(Map.of(0, BuildTaskQueue.Status.COMPLETED, 1, BuildTaskQueue.Status.COMPLETED));
        BuildTaskQueue.Task mismatched = byIndex(q, 1);
        assertEquals(BuildTaskQueue.Status.COMPLETED, mismatched.status());

        // World check fails (mismatch): the task goes back to the queue and can be claimed.
        assertTrue(q.requeue(mismatched));
        assertEquals(BuildTaskQueue.Status.PENDING, mismatched.status());
        // A pending task is never requeued again, so requeue cannot duplicate work.
        assertFalse(q.requeue(byIndex(q, 2)));
    }

    @Test
    void snapshotKeepsOnlyDurableProgress() {
        BuildTaskQueue q = queueOf(3);
        BuildTaskQueue.Task done = q.claimNext(UUID.randomUUID()).orElseThrow();
        UUID bot = UUID.randomUUID();
        q.markInProgress(done, bot);
        q.complete(done, bot);
        BuildTaskQueue.Task claimed = q.claimNext(UUID.randomUUID()).orElseThrow();
        assertNotNull(claimed);

        Map<Integer, BuildTaskQueue.Status> snapshot = q.snapshotProgress();

        assertEquals(Map.of(done.index(), BuildTaskQueue.Status.COMPLETED), snapshot);
    }

    @Test
    void lastStepDefaultsToNoneAndTracksTheLatestDecision() {
        BuildSession s = sessionWith(queueOf(1));
        UUID bot = UUID.randomUUID();
        assertEquals("none", s.lastStep(bot));
        s.noteStep(bot, "moving");
        s.noteStep(bot, "placing");
        assertEquals("placing", s.lastStep(bot));
    }
}
