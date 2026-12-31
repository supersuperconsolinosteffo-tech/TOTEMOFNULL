package io.github.totemofnull.construction;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Turns a Sponge schematic (v2 or v3) into a {@link BuildPlan}. Reading and planning are pure Java and run off the
 * main thread. Nothing is pasted into the world: the plan is only a list of placements for NPC construction.
 *
 * <p>Air is skipped when {@code skipAir} is set. Air is never placed, so existing blocks at air positions are not
 * removed. The stored Offset is recorded in the plan format text and is not applied: the origin is chosen by the
 * leader.
 */
public final class SchematicParser {

    /** Limits that the leader's configuration supplies. */
    public record Limits(int maxDimension, int maxBlocks) {
        public static final Limits DEFAULT = new Limits(64, 4096);
    }

    private static final Set<String> AIR_IDS = Set.of("minecraft:air", "minecraft:cave_air", "minecraft:void_air");

    private SchematicParser() {
    }

    public static BuildPlan parse(Path file, String schematicName, boolean skipAir, int rotationDegrees,
                                  Limits limits) throws IOException {
        if (Files.size(file) > Integer.MAX_VALUE) {
            throw new IOException("Schematic file is too large to read.");
        }
        return parse(Files.readAllBytes(file), schematicName, skipAir, rotationDegrees, limits);
    }

    public static BuildPlan parse(byte[] file, String schematicName, boolean skipAir, int rotationDegrees,
                                  Limits limits) throws IOException {
        if (rotationDegrees % 90 != 0 || rotationDegrees < 0 || rotationDegrees > 270) {
            throw new IOException("Rotation must be 0, 90, 180 or 270 degrees.");
        }
        int turns = rotationDegrees / 90;
        SpongeSchematicReader.Grid grid = SpongeSchematicReader.read(file, limits.maxDimension());
        int w = grid.width();
        int h = grid.height();
        int l = grid.length();

        List<BuildPlan.BuildEntry> entries = new ArrayList<>();
        int skipped = 0;
        int index = 0;
        for (int y = 0; y < h; y++) {
            for (int z = 0; z < l; z++) {
                for (int x = 0; x < w; x++) {
                    String state = grid.palette()[grid.cells()[index++]];
                    if (skipAir && isAir(state)) {
                        skipped++;
                        continue;
                    }
                    if (entries.size() >= limits.maxBlocks()) {
                        throw new IOException("Schematic has more than " + limits.maxBlocks()
                                + " non-air blocks; the limit is " + limits.maxBlocks() + ".");
                    }
                    int[] rotated = rotatePosition(x, z, w, l, turns);
                    String finalState = BlockStateRotation.rotate(state, turns);
                    entries.add(new BuildPlan.BuildEntry(rotated[0], y, rotated[1], finalState));
                }
            }
        }
        entries.sort(ORDER);
        int outWidth = turns % 2 == 1 ? l : w;
        int outLength = turns % 2 == 1 ? w : l;
        String format = "Sponge v" + grid.version() + " (Offset " + grid.offset()[0] + "," + grid.offset()[1] + ","
                + grid.offset()[2] + " not applied)";
        return new BuildPlan(schematicName, entries, outWidth, h, outLength, skipped, format, rotationDegrees);
    }

    /**
     * Maps a source (x, z) to its position after {@code turns} clockwise quarter turns, normalised so that the
     * minimum coordinates are 0. The mapping matches {@link BlockStateRotation}: facing north becomes east after one
     * turn.
     */
    static int[] rotatePosition(int x, int z, int w, int l, int turns) {
        int cx = x;
        int cz = z;
        int cw = w;
        int cl = l;
        for (int t = 0; t < turns; t++) {
            int nx = cl - 1 - cz;
            int nz = cx;
            cx = nx;
            cz = nz;
            int swap = cw;
            cw = cl;
            cl = swap;
        }
        return new int[]{cx, cz};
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
