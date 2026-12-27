package io.github.totemofnull.core;

import io.github.totemofnull.core.ChunkTicketManager.ChunkKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Chunk transitions and ownership changes, with a recording port instead of a server. Every
 * test checks the server operations that were issued, in order.
 */
class ChunkTicketManagerTest {

    private static final UUID WORLD = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID OTHER_WORLD = UUID.fromString("00000000-0000-0000-0000-0000000000a2");

    /** Records add/remove calls. A chunk whose world is not loaded makes addTicket fail. */
    private static final class RecordingPort implements ChunkTicketManager.TicketPort {
        final List<String> calls = new ArrayList<>();
        boolean worldLoaded = true;

        @Override
        public boolean addTicket(ChunkKey key) {
            if (!worldLoaded) {
                return false;
            }
            calls.add("add " + key.x() + "," + key.z() + "@" + key.world().toString().substring(34));
            return true;
        }

        @Override
        public void removeTicket(ChunkKey key) {
            calls.add("remove " + key.x() + "," + key.z() + "@" + key.world().toString().substring(34));
        }
    }

    private RecordingPort port;
    private ChunkTicketManager manager;
    private final UUID unit = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        port = new RecordingPort();
        manager = new ChunkTicketManager(port);
    }

    private String at(int x, int z) {
        return x + "," + z + "@" + WORLD.toString().substring(34);
    }

    @Test
    void firstAcquireAddsOneTicket() {
        manager.acquireChunk(unit, WORLD, 0, 0);
        assertEquals(List.of("add " + at(0, 0)), port.calls);
        assertTrue(manager.holds(unit));
    }

    @Test
    void movingIntoNewChunkAddsNewTicketBeforeRemovingOld() {
        manager.acquireChunk(unit, WORLD, 0, 0);
        manager.acquireChunk(unit, WORLD, 1, 0);
        assertEquals(List.of("add " + at(0, 0), "add " + at(1, 0), "remove " + at(0, 0)), port.calls);
        assertEquals(new ChunkKey(WORLD, 1, 0), manager.chunkOf(unit));
    }

    @Test
    void staysInSameChunkMeansNoServerWork() {
        manager.acquireChunk(unit, WORLD, 2, 2);
        int before = port.calls.size();
        for (int i = 0; i < 100; i++) {
            manager.acquireChunk(unit, WORLD, 2, 2);
        }
        assertEquals(before, port.calls.size());
    }

    @Test
    void repeatedMovementLeavesNoStaleTicket() {
        int[][] path = {{0, 0}, {1, 0}, {1, 1}, {0, 1}, {0, 0}, {5, 5}, {0, 0}};
        for (int[] step : path) {
            manager.acquireChunk(unit, WORLD, step[0], step[1]);
        }
        manager.release(unit);
        long adds = port.calls.stream().filter(c -> c.startsWith("add")).count();
        long removes = port.calls.stream().filter(c -> c.startsWith("remove")).count();
        assertEquals(adds, removes, "every added ticket is removed exactly once: " + port.calls);
        assertEquals(0, manager.heldChunks());
    }

    @Test
    void sharedChunkHasOneTicketUntilLastOwnerLeaves() {
        manager.acquireChunk(unit, WORLD, 3, 3);
        manager.acquireChunk(other, WORLD, 3, 3);
        assertEquals(1, port.calls.stream().filter(c -> c.startsWith("add")).count(), "no duplicate ticket");
        manager.release(unit);
        assertFalse(port.calls.contains("remove " + at(3, 3)), "still held by the other unit");
        manager.release(other);
        assertEquals(1, port.calls.stream().filter(c -> c.startsWith("remove")).count());
    }

    @Test
    void releaseIsIdempotent() {
        manager.acquireChunk(unit, WORLD, 4, 4);
        manager.release(unit);
        manager.release(unit);
        assertEquals(1, port.calls.stream().filter(c -> c.startsWith("remove")).count(), "no second removal");
    }

    @Test
    void failedAddKeepsTheOldChunkAndRetriesLater() {
        manager.acquireChunk(unit, WORLD, 0, 0);
        port.worldLoaded = false;
        manager.acquireChunk(unit, WORLD, 9, 9);
        assertEquals(new ChunkKey(WORLD, 0, 0), manager.chunkOf(unit), "old ticket kept when new one fails");
        assertFalse(port.calls.contains("remove " + at(0, 0)), "old chunk not released early");
        port.worldLoaded = true;
        manager.acquireChunk(unit, WORLD, 9, 9);
        assertEquals(new ChunkKey(WORLD, 9, 9), manager.chunkOf(unit));
        assertTrue(port.calls.contains("remove " + at(0, 0)));
    }

    @Test
    void failedFirstAddLeavesUnitWithoutTicket() {
        port.worldLoaded = false;
        manager.acquireChunk(unit, WORLD, 1, 1);
        assertFalse(manager.holds(unit));
        assertEquals(0, manager.heldChunks());
    }

    @Test
    void worldChangeMovesTheTicketAcrossWorlds() {
        manager.acquireChunk(unit, WORLD, 0, 0);
        manager.acquireChunk(unit, OTHER_WORLD, 0, 0);
        assertEquals(new ChunkKey(OTHER_WORLD, 0, 0), manager.chunkOf(unit));
        assertEquals(3, port.calls.size(), "add in new world, then remove in old world");
        assertTrue(port.calls.get(2).startsWith("remove"));
    }

    @Test
    void releaseAllRemovesEachChunkOnceAndAllowsReacquire() {
        manager.acquireChunk(unit, WORLD, 0, 0);
        manager.acquireChunk(other, WORLD, 7, 7);
        manager.releaseAll();
        assertEquals(2, port.calls.stream().filter(c -> c.startsWith("remove")).count());
        assertEquals(0, manager.heldChunks());
        manager.acquireChunk(unit, WORLD, 0, 0);
        assertTrue(manager.holds(unit), "tickets can be taken again after shutdown-style release");
    }
}
