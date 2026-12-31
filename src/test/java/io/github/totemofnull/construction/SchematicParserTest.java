package io.github.totemofnull.construction;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SchematicParserTest {

    private static final SchematicParser.Limits LIMITS = new SchematicParser.Limits(64, 4096);

    /** 2 wide, 2 high, 1 long: stone, air, stairs (facing east) above stone, stone. */
    private static Map<String, Object> sample() {
        Map<String, Object> palette = NbtTestWriter.palette("minecraft:stone", "minecraft:air",
                "minecraft:oak_stairs[facing=east,half=bottom]");
        // Sponge order: y, then z, then x. y0: stone, air. y1: stairs, stone.
        return NbtTestWriter.spongeV3(2, 2, 1, palette, 0, 1, 2, 0);
    }

    private static BuildPlan parse(Map<String, Object> root, int rotation) throws IOException {
        return SchematicParser.parse(NbtTestWriter.gzippedRoot(root), "test", true, rotation, LIMITS);
    }

    @Test
    void readsSpongeV3AndSkipsAir() throws Exception {
        BuildPlan plan = parse(sample(), 0);
        assertEquals(2, plan.width());
        assertEquals(2, plan.height());
        assertEquals(1, plan.length());
        assertEquals(1, plan.skippedAir());
        assertEquals(3, plan.entries().size());
        assertEquals(new BuildPlan.BuildEntry(0, 0, 0, "minecraft:stone"), plan.entries().get(0));
        assertEquals(new BuildPlan.BuildEntry(0, 1, 0, "minecraft:oak_stairs[facing=east,half=bottom]"), plan.entries().get(1));
        assertEquals(new BuildPlan.BuildEntry(1, 1, 0, "minecraft:stone"), plan.entries().get(2));
        assertTrue(plan.format().startsWith("Sponge v3"));
    }

    @Test
    void readsSpongeV2UncompressedAndReportsOffsetAsNotApplied() throws Exception {
        Map<String, Object> palette = NbtTestWriter.palette("minecraft:stone", "minecraft:air",
                "minecraft:oak_stairs[facing=east,half=bottom]");
        byte[] file = NbtTestWriter.plainRoot(NbtTestWriter.spongeV2(2, 2, 1, palette, 0, 1, 2, 0));
        BuildPlan plan = SchematicParser.parse(file, "v2", true, 0, LIMITS);
        assertEquals(3, plan.entries().size());
        assertTrue(plan.format().contains("Sponge v2"));
        assertTrue(plan.format().contains("Offset 5,-2,3 not applied"));
    }

    @Test
    void rotationNinetyMapsPositionsAndFacing() throws Exception {
        // 2 wide, 1 long: stairs facing east at x=0, stone at x=1.
        Map<String, Object> palette = NbtTestWriter.palette("minecraft:oak_stairs[facing=east,half=bottom]", "minecraft:stone");
        BuildPlan plan = parse(spongeWide(palette, 0, 1), 90);
        assertEquals(1, plan.width());
        assertEquals(2, plan.length());
        assertEquals(90, plan.rotationDegrees());
        assertEquals(new BuildPlan.BuildEntry(0, 0, 0, "minecraft:oak_stairs[facing=south,half=bottom]"), plan.entries().get(0));
        assertEquals(new BuildPlan.BuildEntry(0, 0, 1, "minecraft:stone"), plan.entries().get(1));
    }

    @Test
    void rotationOneEightyMapsPositionsAndFacing() throws Exception {
        Map<String, Object> palette = NbtTestWriter.palette("minecraft:oak_stairs[facing=east,half=bottom]", "minecraft:stone");
        BuildPlan plan = parse(spongeWide(palette, 0, 1), 180);
        assertEquals(2, plan.width());
        assertEquals(1, plan.length());
        // The stone (east of the stairs) moves to the west side; the stairs move to x=1 and face west.
        assertEquals(new BuildPlan.BuildEntry(0, 0, 0, "minecraft:stone"), plan.entries().get(0));
        assertEquals(new BuildPlan.BuildEntry(1, 0, 0, "minecraft:oak_stairs[facing=west,half=bottom]"), plan.entries().get(1));
    }

    @Test
    void rotationTwoSeventyIsCounterClockwiseFromAbove() throws Exception {
        Map<String, Object> palette = NbtTestWriter.palette("minecraft:oak_stairs[facing=east,half=bottom]", "minecraft:stone");
        BuildPlan plan = parse(spongeWide(palette, 0, 1), 270);
        assertEquals(1, plan.width());
        assertEquals(2, plan.length());
        // East (stone) goes north; west (stairs) goes south and its east facing becomes north.
        assertEquals(new BuildPlan.BuildEntry(0, 0, 0, "minecraft:stone"), plan.entries().get(0));
        assertEquals(new BuildPlan.BuildEntry(0, 0, 1, "minecraft:oak_stairs[facing=north,half=bottom]"), plan.entries().get(1));
    }

    @Test
    void fingerprintChangesWithRotationAndContent() throws Exception {
        BuildPlan a = parse(sample(), 0);
        assertEquals(a.fingerprint(), parse(sample(), 0).fingerprint());
        assertNotEquals(a.fingerprint(), parse(sample(), 90).fingerprint());
    }

    @Test
    void rejectsUnsupportedVersion() {
        Map<String, Object> root = sample();
        root.put("Version", 1);
        IOException ex = assertThrows(IOException.class, () -> parse(root, 0));
        assertTrue(ex.getMessage().contains("Unsupported Sponge schematic version 1"));
    }

    @Test
    void rejectsLegacyFileWithoutVersion() throws Exception {
        Map<String, Object> root = NbtTestWriter.compound();
        root.put("Width", new NbtTestWriter.Short_((short) 1));
        IOException ex = assertThrows(IOException.class, () -> parse(root, 0));
        assertTrue(ex.getMessage().contains("Not a Sponge schematic"));
    }

    @Test
    void rejectsDimensionsAboveLimit() {
        Map<String, Object> palette = NbtTestWriter.palette("minecraft:stone");
        Map<String, Object> root = NbtTestWriter.spongeV3(100, 1, 1, palette, new int[100]);
        IOException ex = assertThrows(IOException.class, () -> parse(root, 0));
        assertTrue(ex.getMessage().contains("per-axis limit"));
    }

    @Test
    void rejectsTooManyBlocks() {
        Map<String, Object> palette = NbtTestWriter.palette("minecraft:stone");
        int[] cells = new int[10];
        Map<String, Object> root = NbtTestWriter.spongeV3(10, 1, 1, palette, cells);
        IOException ex = assertThrows(IOException.class, () -> SchematicParser.parse(NbtTestWriter.gzippedRoot(root),
                "x", true, 0, new SchematicParser.Limits(64, 5)));
        assertTrue(ex.getMessage().contains("more than 5"));
    }

    @Test
    void rejectsPaletteIndexOutOfRange() {
        Map<String, Object> palette = NbtTestWriter.palette("minecraft:stone");
        Map<String, Object> root = NbtTestWriter.spongeV3(2, 1, 1, palette, 0, 7);
        IOException ex = assertThrows(IOException.class, () -> parse(root, 0));
        assertTrue(ex.getMessage().contains("palette index 7"));
    }

    @Test
    void rejectsTrailingBlockData() {
        Map<String, Object> palette = NbtTestWriter.palette("minecraft:stone");
        Map<String, Object> root = NbtTestWriter.spongeV3(1, 1, 1, palette, 0, 0);
        IOException ex = assertThrows(IOException.class, () -> parse(root, 0));
        assertTrue(ex.getMessage().contains("trailing"));
    }

    @Test
    void rejectsBlockEntities() {
        Map<String, Object> root = sample();
        @SuppressWarnings("unchecked")
        Map<String, Object> blocks = (Map<String, Object>) root.get("Blocks");
        blocks.put("BlockEntities", List.of(NbtTestWriter.compound()));
        IOException ex = assertThrows(IOException.class, () -> parse(root, 0));
        assertTrue(ex.getMessage().contains("Block entities"));
    }

    @Test
    void rejectsMalformedBlockState() {
        Map<String, Object> palette = NbtTestWriter.palette("Stone Block");
        Map<String, Object> root = NbtTestWriter.spongeV3(1, 1, 1, palette, 0);
        IOException ex = assertThrows(IOException.class, () -> parse(root, 0));
        assertTrue(ex.getMessage().contains("not a valid block state"));
    }

    @Test
    void rejectsUnsupportedRotationAngle() {
        IOException ex = assertThrows(IOException.class, () -> parse(sample(), 45));
        assertTrue(ex.getMessage().contains("0, 90, 180 or 270"));
    }

    @Test
    void rejectsTruncatedFileWithoutCrashing() throws Exception {
        byte[] full = NbtTestWriter.plainRoot(sample());
        byte[] cut = java.util.Arrays.copyOf(full, full.length / 2);
        assertThrows(IOException.class, () -> SchematicParser.parse(cut, "cut", true, 0, LIMITS));
    }

    @Test
    void rejectsGarbageBytes() {
        assertThrows(IOException.class, () -> SchematicParser.parse(new byte[]{1, 2, 3, 4, 5}, "junk", true, 0, LIMITS));
    }

    /** A 2-wide, 1-long Sponge v3 schematic. The cells are palette indices in x order. */
    private static Map<String, Object> spongeWide(Map<String, Object> palette, int... cells) {
        return NbtTestWriter.spongeV3(2, 1, 1, palette, cells);
    }
}
