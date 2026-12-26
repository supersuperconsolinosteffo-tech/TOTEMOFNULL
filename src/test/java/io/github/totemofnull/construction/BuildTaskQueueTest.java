package io.github.totemofnull.construction;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BuildTaskQueueTest {

    private static BuildTaskQueue queueOf(int n) {
        BuildTaskQueue q = new BuildTaskQueue(3);
        for (int i = 0; i < n; i++) {
            q.add(i, i % 3, 0, "minecraft:stone");
        }
        q.sortDeterministically();
        return q;
    }

    @Test
    void sortsByYThenXThenZ() {
        BuildTaskQueue q = new BuildTaskQueue(1);
        q.add(5, 2, 0, "a");
        q.add(1, 0, 0, "b");
        q.add(0, 0, 0, "c");
        q.sortDeterministically();
        BuildTaskQueue.Task first = q.claimNext(UUID.randomUUID()).orElseThrow();
        assertEquals(0, first.y());
        assertEquals(0, first.x());
    }

    @Test
    void claimsAreUniqueUnderConcurrency() throws Exception {
        int tasks = 2000;
        BuildTaskQueue q = queueOf(tasks);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        Set<Integer> claimed = ConcurrentHashMap.newKeySet();
        List<Future<?>> futures = new ArrayList<>();
        for (int b = 0; b < 8; b++) {
            UUID bot = UUID.randomUUID();
            futures.add(pool.submit(() -> {
                Optional<BuildTaskQueue.Task> t;
                while ((t = q.claimNext(bot)).isPresent()) {
                    assertTrue(claimed.add(t.get().index()), "duplicate claim");
                    q.complete(t.get(), bot);
                }
            }));
        }
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();
        assertEquals(tasks, claimed.size());
        assertTrue(q.isFinished());
        assertEquals(tasks, q.count(BuildTaskQueue.Status.COMPLETED));
    }

    @Test
    void deadBotReleasesItsTasksBackToPending() {
        BuildTaskQueue q = queueOf(4);
        UUID dead = UUID.randomUUID();
        BuildTaskQueue.Task t = q.claimNext(dead).orElseThrow();
        assertTrue(q.markInProgress(t, dead));
        assertEquals(1, q.releaseOwner(dead));
        assertEquals(4, q.count(BuildTaskQueue.Status.PENDING));
    }

    @Test
    void combatReleaseKeepsCompletedWork() {
        BuildTaskQueue q = queueOf(3);
        UUID bot = UUID.randomUUID();
        BuildTaskQueue.Task done = q.claimNext(bot).orElseThrow();
        assertTrue(q.complete(done, bot));
        q.claimNext(bot);
        q.releaseAllClaims();
        assertEquals(1, q.count(BuildTaskQueue.Status.COMPLETED));
        assertEquals(2, q.count(BuildTaskQueue.Status.PENDING));
    }

    @Test
    void wrongOwnerCannotCompleteOrFail() {
        BuildTaskQueue q = queueOf(1);
        UUID owner = UUID.randomUUID();
        UUID intruder = UUID.randomUUID();
        BuildTaskQueue.Task t = q.claimNext(owner).orElseThrow();
        assertFalse(q.complete(t, intruder));
        assertFalse(q.fail(t, intruder));
        assertEquals(owner, t.owner());
    }

    @Test
    void failuresRetryThenBecomeFailed() {
        BuildTaskQueue q = new BuildTaskQueue(2);
        q.add(0, 0, 0, "a");
        UUID bot = UUID.randomUUID();
        for (int attempt = 1; attempt <= 2; attempt++) {
            BuildTaskQueue.Task t = q.claimNext(bot).orElseThrow();
            assertTrue(q.fail(t, bot));
            assertEquals(BuildTaskQueue.Status.PENDING, t.status());
        }
        BuildTaskQueue.Task last = q.claimNext(bot).orElseThrow();
        q.fail(last, bot);
        assertEquals(BuildTaskQueue.Status.FAILED, last.status());
        assertTrue(q.isFinished());
    }
}
