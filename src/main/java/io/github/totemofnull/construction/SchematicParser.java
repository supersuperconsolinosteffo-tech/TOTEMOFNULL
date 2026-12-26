package io.github.totemofnull.construction;

import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.world.block.BlockState;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Parses schematic files with the WorldEdit/FAWE clipboard API. Only reads the file:
 * nothing is pasted into the world. Designed to run off the main thread, since it
 * performs file I/O and does not touch Bukkit world state.
 */
public final class SchematicParser {

    /** Hard cap on the number of cells inspected, protecting the server from huge files. */
    public static final long MAX_VOLUME = 4_000_000L;

    private static final Set<String> AIR_IDS = Set.of("minecraft:air", "minecraft:cave_air", "minecraft:void_air");

    private SchematicParser() {
    }

    public static BuildPlan parse(Path file, String schematicName, boolean skipAir) throws IOException {
        ClipboardFormat format = ClipboardFormats.findByFile(file.toFile());
        if (format == null) {
            throw new IOException("Unsupported schematic format: " + file.getFileName());
        }
        Clipboard clipboard;
        try (InputStream in = Files.newInputStream(file); ClipboardReader reader = format.getReader(in)) {
            clipboard = reader.read();
        }
        Region region = clipboard.getRegion();
        BlockVector3 min = region.getMinimumPoint();
        BlockVector3 max = region.getMaximumPoint();
        int width = max.getX() - min.getX() + 1;
        int height = max.getY() - min.getY() + 1;
        int length = max.getZ() - min.getZ() + 1;
        long volume = (long) width * height * length;
        if (volume > MAX_VOLUME) {
            throw new IOException("Schematic volume " + volume + " exceeds the limit of " + MAX_VOLUME);
        }

        List<BuildPlan.BuildEntry> entries = new ArrayList<>();
        int skipped = 0;
        for (int y = min.getY(); y <= max.getY(); y++) {
            for (int z = min.getZ(); z <= max.getZ(); z++) {
                for (int x = min.getX(); x <= max.getX(); x++) {
                    BlockState state = clipboard.getBlock(BlockVector3.at(x, y, z));
                    String data = state.getAsString();
                    if (skipAir && isAir(data)) {
                        skipped++;
                        continue;
                    }
                    entries.add(new BuildPlan.BuildEntry(x - min.getX(), y - min.getY(), z - min.getZ(), data));
                }
            }
        }
        entries.sort(ORDER);
        return new BuildPlan(schematicName, entries, width, height, length, skipped);
    }

    static boolean isAir(String blockData) {
        String id = blockData.indexOf('[') >= 0 ? blockData.substring(0, blockData.indexOf('[')) : blockData;
        return AIR_IDS.contains(id);
    }

    /** Y ascending, then 8x8 sector, then X, then Z: deterministic and layered bottom-up. */
    static final Comparator<BuildPlan.BuildEntry> ORDER = Comparator
            .comparingInt(BuildPlan.BuildEntry::dy)
            .thenComparingInt(e -> e.dx() >> 3)
            .thenComparingInt(e -> e.dz() >> 3)
            .thenComparingInt(BuildPlan.BuildEntry::dx)
            .thenComparingInt(BuildPlan.BuildEntry::dz);
}
