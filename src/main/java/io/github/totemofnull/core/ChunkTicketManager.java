package io.github.totemofnull.core;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.logging.Logger;

/**
 * Keeps the chunks of NULL units force-loaded through the plugin chunk ticket API. Must be called on the main
 * server thread. Ticket ownership follows {@link ChunkTicketLedger}; the server state is changed only on
 * transitions.
 */
public final class ChunkTicketManager {

    /** Chunk identity: world UID plus chunk coordinates. */
    public record ChunkKey(UUID world, int x, int z) {
    }

    private final Plugin plugin;
    private final Logger log;
    private final ChunkTicketLedger<ChunkKey> ledger = new ChunkTicketLedger<>();

    public ChunkTicketManager(Plugin plugin, Logger log) {
        this.plugin = plugin;
        this.log = log;
    }

    /** Holds the chunk containing the location for the owner (a NULL unit id). */
    public void acquire(UUID owner, Location location) {
        if (location == null || location.getWorld() == null) {
            return;
        }
        World world = location.getWorld();
        ChunkKey key = new ChunkKey(world.getUID(), location.getBlockX() >> 4, location.getBlockZ() >> 4);
        ChunkTicketLedger.Transition<ChunkKey> t = ledger.acquire(owner, key);
        if (t.released() != null) {
            releaseTicket(t.released());
        }
        if (t.acquired() != null) {
            Chunk chunk = world.getChunkAt(key.x(), key.z());
            if (!chunk.isLoaded()) {
                chunk.load(true);
            }
            chunk.addPluginChunkTicket(plugin);
            chunk.setForceLoaded(true);
        }
    }

    /** Releases the owner's chunk (unit removed, died, army deleted, Void Link, or shutdown). Idempotent. */
    public void release(UUID owner) {
        ChunkTicketLedger.Transition<ChunkKey> t = ledger.release(owner);
        if (t.released() != null) {
            releaseTicket(t.released());
        }
    }

    /** Releases every ticket this plugin holds. Used on shutdown. */
    public void releaseAll() {
        for (ChunkKey key : ledger.releaseAll()) {
            releaseTicket(key);
        }
    }

    public boolean holds(UUID owner) {
        return ledger.holds(owner);
    }

    public int heldChunks() {
        return ledger.chunkCount();
    }

    private void releaseTicket(ChunkKey key) {
        World world = plugin.getServer().getWorld(key.world());
        if (world == null) {
            log.warning("World of chunk ticket " + key + " is gone; ticket dropped with it.");
            return;
        }
        Chunk chunk = world.getChunkAt(key.x(), key.z());
        chunk.setForceLoaded(false);
        if (!chunk.removePluginChunkTicket(plugin)) {
            log.warning("No chunk ticket to remove at " + key);
        }
    }
}
