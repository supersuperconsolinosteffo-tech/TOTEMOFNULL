package io.github.totemofnull.construction;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Applies one exact block state at one location on the main thread.
 * Only air and liquid cells are replaced; existing solid blocks are never destroyed.
 * The construction material is virtual and is never consumed.
 */
public final class BlockPlacementController {

    public enum Outcome { PLACED, SKIPPED_AIR, BLOCKED, INVALID_DATA, WORLD_UNLOADED }

    private final Map<String, BlockData> cache = new HashMap<>();

    /** Returns the first block-state string that the server cannot parse, if any. */
    public Optional<String> firstInvalid(Collection<String> blockStates) {
        for (String data : blockStates) {
            if (!cache.containsKey(data)) {
                try {
                    cache.put(data, Bukkit.createBlockData(data));
                } catch (IllegalArgumentException ex) {
                    return Optional.of(data);
                }
            }
        }
        return Optional.empty();
    }

    /** Places the block state at the location. Must be called on the main thread. */
    public Outcome place(Location location, String blockData, boolean particles) {
        World world = location.getWorld();
        if (world == null) {
            return Outcome.WORLD_UNLOADED;
        }
        BlockData data = cache.get(blockData);
        if (data == null) {
            try {
                data = Bukkit.createBlockData(blockData);
            } catch (IllegalArgumentException ex) {
                return Outcome.INVALID_DATA;
            }
            cache.put(blockData, data);
        }
        if (data.getMaterial().isAir()) {
            return Outcome.SKIPPED_AIR;
        }
        Block block = world.getBlockAt(location);
        if (!block.getType().isAir() && !block.isLiquid()) {
            return Outcome.BLOCKED;
        }
        block.setBlockData(data, false);
        if (particles) {
            world.spawnParticle(Particle.SQUID_INK, location.clone().add(0.5, 0.5, 0.5), 6, 0.2, 0.2, 0.2, 0.01);
        }
        return Outcome.PLACED;
    }
}
