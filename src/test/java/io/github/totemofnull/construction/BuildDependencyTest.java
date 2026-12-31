package io.github.totemofnull.construction;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BuildDependencyTest {

    /** Foundation at (0,0,0) and (1,0,0); a block at (0,1,0) rests on the foundation at (0,0,0). */
    private static BuildTaskQueue layered(int retryLimit) {
        BuildTaskQueue q = new BuildTaskQueue(retryLimit);
        q.add(0, 1, 0, "minecraft:oak_log[axis=y]");
        q.add(0, 0, 0, "minecraft:stone");
        q.add(1, 0, 0, "minecraft:stone");
        q.sortDeterministically();
        return q;
    }

    @Test
    void supportedBlockIsNotClaimedBeforeItsSupportIsComplete() {
        BuildTaskQueue q = layered(3);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        BuildTaskQueue.Task foundation = q.claimNext(a).orElseThrow();
        assertEquals(0, foundation.y());
        BuildTaskQueue.Task other = q.claimNext(b).orElseThrow();
        assertEquals(0, other.y(), "the second claim must be the other foundation, not the block above");
        assertNull(other.support());
        assertTrue(q.claimNext(b).isEmpty(), "nothing is ready while the foundation is still in progress");
        assertEquals(1, q.blockedCount());
        q.complete(foundation, a);
        BuildTaskQueue.Task upper = q.claimNext(a).orElseThrow();
        assertEquals(1, upper.y());
        assertSame(foundation, upper.support());
    }

    @Test
    void failedSupportLeavesTheDependentPendingAndStalls() {
        BuildTaskQueue q = layered(0);
        UUID a = UUID.randomUUID();
        BuildTaskQueue.Task base = q.claimNext(a).orElseThrow();
        assertEquals(0, base.y());
        q.fail(base, a);
        assertEquals(BuildTaskQueue.Status.FAILED, base.status());
        // The other foundation is still placeable.
        BuildTaskQueue.Task other = q.claimNext(a).orElseThrow();
        assertEquals(0, other.y());
        q.complete(other, a);
        assertFalse(q.isFinished());
        assertTrue(q.isStalled(), "the block above a failed foundation can never become ready");
        assertEquals(1, q.blockedCount());
    }

    @Test
    void everyCompletedTaskHasExactlyOneClaim() {
        BuildTaskQueue q = layered(3);
        UUID bot = UUID.randomUUID();
        while (true) {
            var next = q.claimNext(bot);
            if (next.isEmpty()) {
                break;
            }
            q.complete(next.get(), bot);
        }
        assertTrue(q.isFinished());
        for (BuildTaskQueue.Task t : q.tasks()) {
            assertEquals(1, t.claims(), "task " + t.index() + " was claimed more than once");
        }
    }

    @Test
    void taskLookupFindsThePlannedPosition() {
        BuildTaskQueue q = layered(1);
        assertTrue(q.taskAt(0, 1, 0).isPresent());
        assertTrue(q.taskAt(5, 5, 5).isEmpty());
    }

    @Test
    void requeuedTaskBecomesPlaceableAgain() {
        BuildTaskQueue q = layered(1);
        UUID bot = UUID.randomUUID();
        BuildTaskQueue.Task t = q.claimNext(bot).orElseThrow();
        q.complete(t, bot);
        assertTrue(q.requeue(t));
        assertEquals(BuildTaskQueue.Status.PENDING, t.status());
        assertFalse(q.requeue(t), "only completed tasks can be requeued");
    }
}
