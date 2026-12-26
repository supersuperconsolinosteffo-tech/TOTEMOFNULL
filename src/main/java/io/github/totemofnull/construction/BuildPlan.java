package io.github.totemofnull.construction;

import java.util.List;

/**
 * Immutable, deterministically ordered set of block placements relative to a
 * schematic origin. Entries are sorted by Y ascending, then by 8x8 spatial sector,
 * then by X and Z. Block states are kept as full Bukkit block-data strings.
 */
public record BuildPlan(String schematicName, List<BuildEntry> entries, int width, int height, int length,
                        int skippedAir) {

    public BuildPlan {
        entries = List.copyOf(entries);
    }

    /** One placement. Offsets are relative to the plan origin; {@code blockData} is a full block-state string. */
    public record BuildEntry(int dx, int dy, int dz, String blockData) {
    }
}
