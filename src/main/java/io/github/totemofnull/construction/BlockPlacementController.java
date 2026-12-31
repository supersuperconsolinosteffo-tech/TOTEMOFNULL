package io.github.totemofnull.construction;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Applies one exact block state at one location on the main thread, and checks the world afterwards.
 * Only air and liquid cells are replaced; existing solid blocks are never destroyed. The construction material is
 * virtual and is never consumed. Physics is not run for the placed block, so the placed state is exactly the planned
 * state, and neighbours are not changed.
 */
public final class BlockPlacementController {

    /**
     * PLACED: the NPC placed the block. ALREADY_PRESENT: the exact state was already there (restored work).
     * SKIPPED_AIR: air in the plan. BLOCKED: a different solid block is in the way. INVALID_DATA: the server cannot
     * parse the state. WORLD_UNLOADED: the world is not loaded.
     */
    public enum Outcome { PLACED, ALREADY_PRESENT, SKIPPED_AIR, BLOCKED, INVALID_DATA, WORLD_UNLOADED }

    private static final int MAX_REPORTED_INVALID = 5;
    private final Map<String, BlockData> cache = new HashMap<>();

    /** The canonical string of a state, or null when the server cannot parse it. */
    public String canonical(String blockData) {
        BlockData data = parsed(blockData);
        return data == null ? null : data.getAsString();
    }

    private BlockData parsed(String blockData) {
        BlockData data = cache.get(blockData);
        if (data == null) {
            try {
                data = Bukkit.createBlockData(blockData);
            } catch (IllegalArgumentException ex) {
                return null;
            }
            cache.put(blockData, data);
        }
        return data;
    }

    /** Up to five block-state strings that the server cannot parse. Empty when every state is valid. */
    public List<String> invalidStates(Collection<String> blockStates) {
        List<String> invalid = new ArrayList<>();
        for (String data : blockStates) {
            if (parsed(data) == null) {
                invalid.add(data);
                if (invalid.size() >= MAX_REPORTED_INVALID) {
                    break;
                }
            }
        }
        return invalid;
    }

    /** True when the block at the location has exactly the planned state. Must run on the main thread. */
    public boolean matches(Location location, String blockData) {
        World world = location.getWorld();
        BlockData expected = parsed(blockData);
        if (world == null || expected == null || !world.isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)) {
            return false;
        }
        return world.getBlockAt(location).getBlockData().getAsString().equals(expected.getAsString());
    }

    /** Places the block state at the location. Must be called on the main thread. */
    public Outcome place(Location location, String blockData, boolean particles) {
        World world = location.getWorld();
        if (world == null) {
            return Outcome.WORLD_UNLOADED;
        }
        if (!world.isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)) {
            return Outcome.WORLD_UNLOADED;
        }
        BlockData data = parsed(blockData);
        if (data == null) {
            return Outcome.INVALID_DATA;
        }
        if (data.getMaterial().isAir()) {
            return Outcome.SKIPPED_AIR;
        }
        Block block = world.getBlockAt(location);
        if (block.getBlockData().getAsString().equals(data.getAsString())) {
            return Outcome.ALREADY_PRESENT;
        }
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
