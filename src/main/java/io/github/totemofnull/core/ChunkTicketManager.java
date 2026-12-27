package io.github.totemofnull.core;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Keeps the chunks that NULL units occupy force-loaded through the plugin chunk ticket API.
 *
 * <p>Ownership bookkeeping lives in {@link ChunkTicketLedger}. The server calls go through a
 * {@link TicketPort}, so the ordering rules can be unit-tested without a server:
 * <ul>
 *   <li>a unit that moves into a new chunk gets the new ticket before the old one is removed;</li>
 *   <li>if the new ticket cannot be added (world not loaded) the unit keeps its old ticket;</li>
 *   <li>a chunk gets at most one ticket from this plugin, however many units share it;</li>
 *   <li>no server work happens while a unit stays in the same chunk.</li>
 * </ul>
 * Must be called on the main server thread.
 */
public final class ChunkTicketManager {

    /** Chunk identity: world UID plus chunk coordinates. */
    public record ChunkKey(UUID world, int x, int z) {
    }

    /** The server operations behind the bookkeeping. Production uses the Bukkit chunk API. */
    interface TicketPort {
        /** Force-loads the chunk with this plugin's ticket. Returns false when the world is not loaded. */
        boolean addTicket(ChunkKey key);

        /** Removes this plugin's ticket and force-load flag. Does nothing when the chunk is not loaded. */
        void removeTicket(ChunkKey key);
    }

    private final TicketPort port;
    private final ChunkTicketLedger<ChunkKey> ledger = new ChunkTicketLedger<>();

    public ChunkTicketManager(Plugin plugin, Logger log) {
        this(new BukkitTicketPort(plugin, log));
    }

    ChunkTicketManager(TicketPort port) {
        this.port = port;
    }

    /** Holds the chunk that contains the location for the owner (a NULL unit id). */
    public void acquire(UUID owner, Location location) {
        if (location == null || location.getWorld() == null) {
            return;
        }
        World world = location.getWorld();
        acquireChunk(owner, world.getUID(), location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    /** Coordinate form of {@link #acquire(UUID, Location)}. Package-private so the rules are unit-testable. */
    void acquireChunk(UUID owner, UUID world, int chunkX, int chunkZ) {
        ChunkKey key = new ChunkKey(world, chunkX, chunkZ);
        if (key.equals(ledger.chunkOf(owner))) {
            return; // still in the same chunk: no server work
        }
        // Add the new ticket first. If it fails, the owner keeps its old chunk untouched.
        if (ledger.ownerCount(key) == 0 && !port.addTicket(key)) {
            return;
        }
        ChunkTicketLedger.Transition<ChunkKey> t = ledger.acquire(owner, key);
        if (t.released() != null) {
            port.removeTicket(t.released());
        }
    }

    /** Releases the owner's chunk (unit removed, died, army deleted, Void Link, or shutdown). Idempotent. */
    public void release(UUID owner) {
        ChunkTicketLedger.Transition<ChunkKey> t = ledger.release(owner);
        if (t.released() != null) {
            port.removeTicket(t.released());
        }
    }

    /** Releases every ticket this plugin holds. Used on shutdown. */
    public void releaseAll() {
        for (ChunkKey key : ledger.releaseAll()) {
            port.removeTicket(key);
        }
    }

    public boolean holds(UUID owner) {
        return ledger.holds(owner);
    }

    /** The chunk the owner is currently ticketed in, or null. */
    public ChunkKey chunkOf(UUID owner) {
        return ledger.chunkOf(owner);
    }

    public int heldChunks() {
        return ledger.chunkCount();
    }

    /** Bukkit implementation of the port. */
    private static final class BukkitTicketPort implements TicketPort {
        private final Plugin plugin;
        private final Logger log;

        BukkitTicketPort(Plugin plugin, Logger log) {
            this.plugin = plugin;
            this.log = log;
        }

        @Override
        public boolean addTicket(ChunkKey key) {
            World world = plugin.getServer().getWorld(key.world());
            if (world == null) {
                log.warning("Cannot hold chunk " + key + ": its world is not loaded.");
                return false;
            }
            Chunk chunk = world.getChunkAt(key.x(), key.z());
            chunk.addPluginChunkTicket(plugin);
            chunk.setForceLoaded(true);
            return true;
        }

        @Override
        public void removeTicket(ChunkKey key) {
            World world = plugin.getServer().getWorld(key.world());
            if (world == null || !world.isChunkLoaded(key.x(), key.z())) {
                // The world or chunk is gone, and its tickets went with it. Nothing to remove, and no load.
                return;
            }
            Chunk chunk = world.getChunkAt(key.x(), key.z());
            chunk.setForceLoaded(false);
            if (!chunk.removePluginChunkTicket(plugin)) {
                log.log(Level.WARNING, "No chunk ticket of TotemOfNull was present at " + key);
            }
        }
    }
}
