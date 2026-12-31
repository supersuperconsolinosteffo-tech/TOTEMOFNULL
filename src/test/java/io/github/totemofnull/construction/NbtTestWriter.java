package io.github.totemofnull.construction;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Test-only NBT writer. It builds Sponge schematics in memory, so the reader is tested on real binary input
 * without depending on any schematic file.
 */
final class NbtTestWriter {

    /** A typed value so that the writer knows which NBT tag to emit. */
    record Short_(short value) {
    }

    private NbtTestWriter() {
    }

    static Map<String, Object> compound() {
        return new LinkedHashMap<>();
    }

    static byte[] gzippedRoot(Map<String, Object> root) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        out.writeByte(10);
        writeString(out, "Schematic");
        writeCompoundBody(out, root);
        out.flush();
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream zip = new GZIPOutputStream(gz)) {
            zip.write(raw.toByteArray());
        }
        return gz.toByteArray();
    }

    static byte[] plainRoot(Map<String, Object> root) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        out.writeByte(10);
        writeString(out, "");
        writeCompoundBody(out, root);
        out.flush();
        return raw.toByteArray();
    }

    private static void writeCompoundBody(DataOutputStream out, Map<String, Object> map) throws IOException {
        for (Map.Entry<String, Object> e : map.entrySet()) {
            writeNamed(out, e.getKey(), e.getValue());
        }
        out.writeByte(0);
    }

    private static void writeNamed(DataOutputStream out, String name, Object value) throws IOException {
        out.writeByte(tagOf(value));
        writeString(out, name);
        writePayload(out, value);
    }

    private static int tagOf(Object value) {
        if (value instanceof Short_) {
            return 2;
        }
        if (value instanceof Integer) {
            return 3;
        }
        if (value instanceof byte[]) {
            return 7;
        }
        if (value instanceof String) {
            return 8;
        }
        if (value instanceof List<?>) {
            return 9;
        }
        if (value instanceof Map<?, ?>) {
            return 10;
        }
        if (value instanceof int[]) {
            return 11;
        }
        throw new IllegalArgumentException("unsupported test value " + value.getClass());
    }

    @SuppressWarnings("unchecked")
    private static void writePayload(DataOutputStream out, Object value) throws IOException {
        if (value instanceof Short_ s) {
            out.writeShort(s.value());
        } else if (value instanceof Integer i) {
            out.writeInt(i);
        } else if (value instanceof byte[] b) {
            out.writeInt(b.length);
            out.write(b);
        } else if (value instanceof String s) {
            writeString(out, s);
        } else if (value instanceof List<?> list) {
            out.writeByte(list.isEmpty() ? 0 : tagOf(list.get(0)));
            out.writeInt(list.size());
            for (Object o : list) {
                writePayload(out, o);
            }
        } else if (value instanceof Map<?, ?> m) {
            writeCompoundBody(out, (Map<String, Object>) m);
        } else if (value instanceof int[] ints) {
            out.writeInt(ints.length);
            for (int i : ints) {
                out.writeInt(i);
            }
        }
    }

    private static void writeString(DataOutputStream out, String s) throws IOException {
        byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    /** Sponge varint encoding of cell palette indices. */
    static byte[] varints(int... values) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int v : values) {
            int x = v;
            while ((x & ~0x7F) != 0) {
                out.write((x & 0x7F) | 0x80);
                x >>>= 7;
            }
            out.write(x);
        }
        return out.toByteArray();
    }

    /** A Sponge v3 root with the given dimensions, palette (state to index) and cell indices in Sponge order. */
    static Map<String, Object> spongeV3(int w, int h, int l, Map<String, Object> palette, int... cells) {
        Map<String, Object> root = compound();
        root.put("Version", 3);
        root.put("DataVersion", new Short_((short) 4189));
        root.put("Width", new Short_((short) w));
        root.put("Height", new Short_((short) h));
        root.put("Length", new Short_((short) l));
        root.put("Offset", new int[]{0, 0, 0});
        Map<String, Object> blocks = compound();
        blocks.put("Palette", palette);
        blocks.put("Data", varints(cells));
        blocks.put("BlockEntities", new ArrayList<>());
        root.put("Blocks", blocks);
        return root;
    }

    /** A Sponge v2 root. */
    static Map<String, Object> spongeV2(int w, int h, int l, Map<String, Object> palette, int... cells) {
        Map<String, Object> root = compound();
        root.put("Version", 2);
        root.put("DataVersion", 3700);
        root.put("Width", new Short_((short) w));
        root.put("Height", new Short_((short) h));
        root.put("Length", new Short_((short) l));
        root.put("Offset", new int[]{5, -2, 3});
        root.put("PaletteMax", palette.size());
        root.put("Palette", palette);
        root.put("BlockData", varints(cells));
        root.put("BlockEntities", new ArrayList<>());
        return root;
    }

    static Map<String, Object> palette(String... states) {
        Map<String, Object> palette = compound();
        for (int i = 0; i < states.length; i++) {
            palette.put(states[i], i);
        }
        return palette;
    }
}
