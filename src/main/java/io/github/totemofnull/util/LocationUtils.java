package io.github.totemofnull.util;

import org.bukkit.Location;
import org.bukkit.block.Block;

/** Location helpers used by navigation and tactical teleports. */
public final class LocationUtils {

    private LocationUtils() {
    }

    /** True when the two-block column at the location is passable and the block below is solid. */
    public static boolean isStandable(Location feet) {
        Block feetBlock = feet.getBlock();
        Block headBlock = feetBlock.getRelative(0, 1, 0);
        Block ground = feetBlock.getRelative(0, -1, 0);
        return passable(feetBlock) && passable(headBlock) && ground.getType().isSolid();
    }

    /**
     * Finds a collision-safe standing spot near {@code center}, searching outward in
     * square rings up to {@code radius}. Returns null when none exists.
     */
    public static Location findStandingSpot(Location center, int radius) {
        for (int r = 0; r <= radius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    for (int dy = 2; dy >= -2; dy--) {
                        Location candidate = center.clone().add(dx, dy, dz);
                        if (isStandable(candidate)) {
                            candidate.setYaw(center.getYaw());
                            return candidate.add(0.5, 0, 0.5);
                        }
                    }
                }
            }
        }
        return null;
    }

    private static boolean passable(Block block) {
        return block.isPassable() && !block.isLiquid();
    }
}
