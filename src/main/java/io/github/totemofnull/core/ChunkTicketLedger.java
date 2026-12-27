package io.github.totemofnull.core;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Pure bookkeeping for chunk tickets. Each NULL unit holds at most one chunk ticket at a time; a chunk stays
 * force-loaded while at least one unit owns it. The methods report the transitions the caller must apply to the
 * server, so the lifecycle can be unit-tested without a running server.
 *
 * @param <K> chunk key type (world id plus chunk coordinates in production)
 */
public final class ChunkTicketLedger<K> {

    private final Map<K, Set<UUID>> ownersByChunk = new HashMap<>();
    private final Map<UUID, K> chunkByOwner = new HashMap<>();

    /**
     * Assigns the owner to a chunk, moving the owner from its previous chunk if needed.
     *
     * @return the chunk transitions required: {@code acquired} is the chunk key that just gained its first owner
     *     (ticket must be added), {@code released} is the previous chunk that just lost its last owner (ticket must
     *     be removed). Either may be null.
     */
    public Transition<K> acquire(UUID owner, K chunk) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(chunk, "chunk");
        K previous = chunkByOwner.get(owner);
        if (chunk.equals(previous)) {
            return Transition.none();
        }
        K released = null;
        if (previous != null) {
            released = detach(owner, previous);
        }
        Set<UUID> owners = ownersByChunk.computeIfAbsent(chunk, k -> new HashSet<>());
        boolean first = owners.isEmpty();
        owners.add(owner);
        chunkByOwner.put(owner, chunk);
        return new Transition<>(first ? chunk : null, released);
    }

    /**
     * Removes the owner from its chunk.
     *
     * @return the chunk whose last owner was removed (ticket must be removed), or null
     */
    public Transition<K> release(UUID owner) {
        K chunk = chunkByOwner.get(owner);
        if (chunk == null) {
            return Transition.none();
        }
        return new Transition<>(null, detach(owner, chunk));
    }

    /** Releases every owner. Returns all chunks that were held, each of which must lose its ticket. */
    public Set<K> releaseAll() {
        Set<K> held = new HashSet<>(ownersByChunk.keySet());
        ownersByChunk.clear();
        chunkByOwner.clear();
        return held;
    }

    public boolean holds(UUID owner) {
        return chunkByOwner.containsKey(owner);
    }

    public K chunkOf(UUID owner) {
        return chunkByOwner.get(owner);
    }

    public int ownerCount(K chunk) {
        Set<UUID> owners = ownersByChunk.get(chunk);
        return owners == null ? 0 : owners.size();
    }

    public int chunkCount() {
        return ownersByChunk.size();
    }

    private K detach(UUID owner, K chunk) {
        chunkByOwner.remove(owner);
        Set<UUID> owners = ownersByChunk.get(chunk);
        if (owners == null) {
            return null;
        }
        owners.remove(owner);
        if (owners.isEmpty()) {
            ownersByChunk.remove(chunk);
            return chunk;
        }
        return null;
    }

    /** Server work implied by a ledger change. A null field means no change for that direction. */
    public record Transition<K>(K acquired, K released) {
        static <K> Transition<K> none() {
            return new Transition<>(null, null);
        }
    }
}
