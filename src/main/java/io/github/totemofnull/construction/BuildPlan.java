package io.github.totemofnull.construction;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/**
 * Immutable, deterministically ordered set of block placements relative to the build origin. It is only a plan:
 * producing one never touches the world. Entries are sorted by Y ascending, then by 8x8 spatial sector, then by
 * X and Z. Block states are full block-data strings, already rotated.
 *
 * @param format          the source format and its notes, for example "Sponge v3 (Offset not applied)"
 * @param rotationDegrees the quarter-turn rotation that was applied: 0, 90, 180 or 270
 */
public record BuildPlan(String schematicName, List<BuildEntry> entries, int width, int height, int length,
                        int skippedAir, String format, int rotationDegrees) {

    public BuildPlan {
        entries = List.copyOf(entries);
    }

    /** One placement. Offsets are relative to the plan origin; {@code blockData} is a full block-state string. */
    public record BuildEntry(int dx, int dy, int dz, String blockData) {
    }

    /**
     * SHA-256 over the rotation and every entry in order. Stored with progress so that a restore detects a schematic
     * file that changed on disk, even when the block count is the same.
     */
    public String fingerprint() {
        StringBuilder text = new StringBuilder().append("rot=").append(rotationDegrees).append('\n');
        for (BuildEntry e : entries) {
            text.append(e.dx()).append(',').append(e.dy()).append(',').append(e.dz()).append(',')
                    .append(e.blockData()).append('\n');
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }
}
