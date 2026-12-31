package io.github.totemofnull.construction;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Minimal, bounded reader for Minecraft binary NBT (Java edition, big-endian, named root tag).
 * Used only for Sponge schematics. Every length is checked against the remaining bytes and the
 * decompressed size is capped, so a malformed or hostile file fails with an {@link IOException}.
 *
 * <p>Value types: Byte, Short, Integer, Long, Float, Double, byte[], String, List, Map (ordered), int[], long[].
 */
public final class NbtReader {

    static final int TAG_END = 0;
    static final int TAG_BYTE = 1;
    static final int TAG_SHORT = 2;
    static final int TAG_INT = 3;
    static final int TAG_LONG = 4;
    static final int TAG_FLOAT = 5;
    static final int TAG_DOUBLE = 6;
    static final int TAG_BYTE_ARRAY = 7;
    static final int TAG_STRING = 8;
    static final int TAG_LIST = 9;
    static final int TAG_COMPOUND = 10;
    static final int TAG_INT_ARRAY = 11;
    static final int TAG_LONG_ARRAY = 12;

    /** Decompressed NBT larger than this is rejected before parsing. */
    public static final int MAX_DECOMPRESSED_BYTES = 32 * 1024 * 1024;
    private static final int MAX_DEPTH = 64;
    private static final int MAX_STRING_BYTES = 65_535;

    private final ByteBuffer buf;

    private NbtReader(ByteBuffer buf) {
        this.buf = buf;
    }

    /** Reads a gzip-compressed or plain NBT file and returns the root compound. */
    public static Map<String, Object> readRootCompound(byte[] file) throws IOException {
        byte[] raw = isGzip(file) ? gunzip(file) : file;
        NbtReader reader = new NbtReader(ByteBuffer.wrap(raw));
        int type = reader.readByte() & 0xFF;
        if (type != TAG_COMPOUND) {
            throw new IOException("NBT root must be a compound tag, found type " + type + ".");
        }
        reader.readString();
        return reader.readCompound(0);
    }

    static boolean isGzip(byte[] file) {
        return file.length >= 2 && (file[0] & 0xFF) == 0x1F && (file[1] & 0xFF) == 0x8B;
    }

    static byte[] gunzip(byte[] file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(file))) {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) {
                if (out.size() + n > MAX_DECOMPRESSED_BYTES) {
                    throw new IOException("Decompressed schematic exceeds " + MAX_DECOMPRESSED_BYTES + " bytes.");
                }
                out.write(chunk, 0, n);
            }
        }
        return out.toByteArray();
    }

    private void need(int bytes) throws IOException {
        if (bytes < 0 || buf.remaining() < bytes) {
            throw new IOException("Unexpected end of NBT data.");
        }
    }

    private byte readByte() throws IOException {
        need(1);
        return buf.get();
    }

    private String readString() throws IOException {
        need(2);
        int length = buf.getShort() & 0xFFFF;
        if (length > MAX_STRING_BYTES) {
            throw new IOException("NBT string longer than " + MAX_STRING_BYTES + " bytes.");
        }
        need(length);
        byte[] bytes = new byte[length];
        buf.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private int readLength() throws IOException {
        need(4);
        int length = buf.getInt();
        if (length < 0) {
            throw new IOException("Negative NBT array length.");
        }
        return length;
    }

    private Map<String, Object> readCompound(int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("NBT nesting deeper than " + MAX_DEPTH + ".");
        }
        Map<String, Object> map = new LinkedHashMap<>();
        while (true) {
            int type = readByte() & 0xFF;
            if (type == TAG_END) {
                return map;
            }
            String name = readString();
            map.put(name, readPayload(type, depth + 1));
        }
    }

    private Object readPayload(int type, int depth) throws IOException {
        switch (type) {
            case TAG_BYTE:
                return readByte();
            case TAG_SHORT:
                need(2);
                return buf.getShort();
            case TAG_INT:
                need(4);
                return buf.getInt();
            case TAG_LONG:
                need(8);
                return buf.getLong();
            case TAG_FLOAT:
                need(4);
                return buf.getFloat();
            case TAG_DOUBLE:
                need(8);
                return buf.getDouble();
            case TAG_BYTE_ARRAY: {
                int length = readLength();
                need(length);
                byte[] bytes = new byte[length];
                buf.get(bytes);
                return bytes;
            }
            case TAG_STRING:
                return readString();
            case TAG_LIST:
                return readList(depth);
            case TAG_COMPOUND:
                return readCompound(depth);
            case TAG_INT_ARRAY: {
                int length = readLength();
                need(length * 4);
                int[] values = new int[length];
                for (int i = 0; i < length; i++) {
                    values[i] = buf.getInt();
                }
                return values;
            }
            case TAG_LONG_ARRAY: {
                int length = readLength();
                need(length * 8);
                long[] values = new long[length];
                for (int i = 0; i < length; i++) {
                    values[i] = buf.getLong();
                }
                return values;
            }
            default:
                throw new IOException("Unknown NBT tag type " + type + ".");
        }
    }

    private List<Object> readList(int depth) throws IOException {
        int elementType = readByte() & 0xFF;
        int length = readLength();
        if (length > 0 && elementType == TAG_END) {
            throw new IOException("NBT list has elements but type END.");
        }
        // Each element needs at least one byte, so this bounds the allocation by the remaining input.
        if (length > buf.remaining()) {
            throw new IOException("NBT list length exceeds the remaining data.");
        }
        List<Object> list = new ArrayList<>(length);
        for (int i = 0; i < length; i++) {
            list.add(readPayload(elementType, depth));
        }
        return list;
    }
}
