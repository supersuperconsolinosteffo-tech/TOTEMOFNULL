package io.github.totemofnull.core;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ticket lifecycle: one ticket per occupied chunk, released exactly when the last owner leaves. */
class ChunkTicketLedgerTest {

    private final ChunkTicketLedger<String> ledger = new ChunkTicketLedger<>();
    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();

    @Test
    void firstOwnerAcquiresTicketAndSecondOwnerDoesNot() {
        assertEquals("c1", ledger.acquire(a, "c1").acquired());
        assertNull(ledger.acquire(b, "c1").acquired());
        assertEquals(2, ledger.ownerCount("c1"));
    }

    @Test
    void ticketIsReleasedOnlyWhenLastOwnerLeaves() {
        ledger.acquire(a, "c1");
        ledger.acquire(b, "c1");
        assertNull(ledger.release(a).released());
        assertEquals("c1", ledger.release(b).released());
        assertEquals(0, ledger.chunkCount());
    }

    @Test
    void releaseIsIdempotent() {
        ledger.acquire(a, "c1");
        assertEquals("c1", ledger.release(a).released());
        assertNull(ledger.release(a).released(), "second release is a no-op, so no duplicate removal");
        assertFalse(ledger.holds(a));
    }

    @Test
    void repeatedAcquireOfSameChunkCreatesNoDuplicateTicket() {
        ledger.acquire(a, "c1");
        ChunkTicketLedger.Transition again = ledger.acquire(a, "c1");
        assertNull(again.acquired());
        assertNull(again.released());
        assertEquals(1, ledger.ownerCount("c1"));
    }

    @Test
    void movingBetweenChunksReleasesTheOldOneAndAcquiresTheNew() {
        ledger.acquire(a, "c1");
        ChunkTicketLedger.Transition move = ledger.acquire(a, "c2");
        assertEquals("c2", move.acquired());
        assertEquals("c1", move.released());
        assertEquals("c2", ledger.chunkOf(a));
    }

    @Test
    void releaseAllReturnsEveryHeldChunkOnce() {
        ledger.acquire(a, "c1");
        ledger.acquire(b, "c2");
        assertEquals(2, ledger.releaseAll().size());
        assertEquals(0, ledger.chunkCount());
        assertFalse(ledger.holds(a));
    }

    @Test
    void releasingAnUnknownOwnerChangesNothing() {
        ledger.acquire(a, "c1");
        assertNull(ledger.release(b).released());
        assertTrue(ledger.holds(a));
    }
}
