package io.github.totemofnull.construction;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reads Sponge schematic files, versions 2 and 3, from their NBT form. Only the file is read: nothing is placed
 * in the world. The result is a raw grid of palette indices and palette strings, which {@link SchematicParser}
 * turns into a construction plan.
 *
 * <p>Supported layout:
 * <ul>
 *   <li>v2: root tags Version, Width, Height, Length, Offset, Palette, BlockData, BlockEntities.</li>
 *   <li>v3: the same dimensions at the root; palette and data inside the Blocks compound (Palette, Data).</li>
 * </ul>
 * Legacy MCEdit {@code .schematic} files, Sponge v1 and any other version are rejected with a message.
 */
public final class SpongeSchematicReader {

    /** Hard upper bound on the cell count, checked before any allocation. */
    public static final long MAX_CELLS = 1_000_000L;
    static final int MAX_PALETTE = 4096;
    private static final Pattern BLOCK_STATE = Pattern.compile(
            "[a-z0-9_.-]+:[a-z0-9_./-]+(\\[[a-z0-9_]+=[a-z0-9_+-]+(,[a-z0-9_]+=[a-z0-9_+-]+)*])?");

    /**
     * A decoded schematic.
     *
     * @param version     2 or 3
     * @param width       X size
     * @param height      Y size
     * @param length      Z size
     * @param offset      the stored Offset, informational only
     * @param palette     block-state string per palette index
     * @param cells       palette index per cell, in Sponge order: index = (y * length + z) * width + x
     */
    public record Grid(int version, int width, int height, int length, int[] offset, String[] palette, int[] cells) {
    }

    private SpongeSchematicReader() {
    }

    public static Grid read(byte[] file, int maxDimension) throws IOException {
        Map<String, Object> root = NbtReader.readRootCompound(file);
        if (!root.containsKey("Version") && root.get("Schematic") instanceof Map<?, ?> wrapped) {
            @SuppressWarnings("unchecked")
            Map<String, Object> inner = (Map<String, Object>) wrapped;
            root = inner;
        }
        if (!root.containsKey("Version")) {
            throw new IOException("Not a Sponge schematic: no Version tag (legacy .schematic files are not supported).");
        }
        int version = intTag(root, "Version");
        if (version != 2 && version != 3) {
            throw new IOException("Unsupported Sponge schematic version " + version + ": supported versions are 2 and 3.");
        }
        int width = intTag(root, "Width");
        int height = intTag(root, "Height");
        int length = intTag(root, "Length");
        if (width < 1 || height < 1 || length < 1) {
            throw new IOException("Schematic dimensions must be positive, found " + width + "x" + height + "x" + length + ".");
        }
        if (width > maxDimension || height > maxDimension || length > maxDimension) {
            throw new IOException("Schematic is " + width + "x" + height + "x" + length + "; the per-axis limit is "
                    + maxDimension + ".");
        }
        long cellCount = (long) width * height * length;
        if (cellCount > MAX_CELLS) {
            throw new IOException("Schematic volume " + cellCount + " exceeds the hard limit of " + MAX_CELLS + ".");
        }
        int[] offset = root.containsKey("Offset") ? intArray(root, "Offset") : new int[]{0, 0, 0};

        Map<String, Object> palette;
        byte[] data;
        if (version == 3) {
            Map<String, Object> blocks = compound(root, "Blocks");
            palette = compound(blocks, "Palette");
            data = bytes(blocks, "Data");
        } else {
            palette = compound(root, "Palette");
            data = bytes(root, "BlockData");
        }
        String[] states = paletteStates(palette);
        int[] cells = decodeVarints(data, cellCount, states.length);
        if (hasBlockEntities(root, version)) {
            throw new IOException("Block entities (chests, signs and similar) are not supported by construction.");
        }
        return new Grid(version, width, height, length, offset, states, cells);
    }

    private static String[] paletteStates(Map<String, Object> palette) throws IOException {
        if (palette.isEmpty() || palette.size() > MAX_PALETTE) {
            throw new IOException("Palette must contain between 1 and " + MAX_PALETTE + " entries, found "
                    + palette.size() + ".");
        }
        String[] states = new String[palette.size()];
        for (Map.Entry<String, Object> e : palette.entrySet()) {
            if (!(e.getValue() instanceof Integer index) || index < 0 || index >= states.length) {
                throw new IOException("Palette entry '" + e.getKey() + "' has an invalid index.");
            }
            if (states[index] != null) {
                throw new IOException("Palette index " + index + " is used twice.");
            }
            if (!BLOCK_STATE.matcher(e.getKey()).matches()) {
                throw new IOException("Palette entry '" + e.getKey() + "' is not a valid block state.");
            }
            states[index] = e.getKey();
        }
        return states;
    }

    /** Sponge stores each cell index as a varint (7 bits per byte, high bit = continuation). */
    static int[] decodeVarints(byte[] data, long expectedCells, int paletteSize) throws IOException {
        int[] cells = new int[(int) expectedCells];
        int pos = 0;
        for (int i = 0; i < cells.length; i++) {
            int value = 0;
            int shift = 0;
            while (true) {
                if (pos >= data.length) {
                    throw new IOException("Block data ends after " + i + " of " + cells.length + " cells.");
                }
                int b = data[pos++] & 0xFF;
                value |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    break;
                }
                shift += 7;
                if (shift > 28) {
                    throw new IOException("Malformed varint in block data at cell " + i + ".");
                }
            }
            if (value < 0 || value >= paletteSize) {
                throw new IOException("Block data references palette index " + value + " at cell " + i
                        + ", but the palette has " + paletteSize + " entries.");
            }
            cells[i] = value;
        }
        if (pos != data.length) {
            throw new IOException("Block data has " + (data.length - pos) + " unused trailing byte(s).");
        }
        return cells;
    }

    private static boolean hasBlockEntities(Map<String, Object> root, int version) throws IOException {
        Object list = version == 3 ? compound(root, "Blocks").get("BlockEntities") : root.get("BlockEntities");
        if (list == null) {
            return false;
        }
        if (!(list instanceof List<?> entries)) {
            throw new IOException("BlockEntities is not a list.");
        }
        return !entries.isEmpty();
    }

    private static int intTag(Map<String, Object> map, String key) throws IOException {
        Object value = map.get(key);
        if (value instanceof Short s) {
            return s;
        }
        if (value instanceof Integer i) {
            return i;
        }
        if (value instanceof Byte b) {
            return b;
        }
        throw new IOException("Missing or non-integer tag '" + key + "'.");
    }

    private static int[] intArray(Map<String, Object> map, String key) throws IOException {
        if (map.get(key) instanceof int[] values && values.length == 3) {
            return values.clone();
        }
        throw new IOException("Tag '" + key + "' must be an int array of three values.");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> compound(Map<String, Object> map, String key) throws IOException {
        if (map.get(key) instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        throw new IOException("Missing compound tag '" + key + "'.");
    }

    private static byte[] bytes(Map<String, Object> map, String key) throws IOException {
        if (map.get(key) instanceof byte[] b) {
            return b;
        }
        throw new IOException("Missing byte array tag '" + key + "'.");
    }
}
