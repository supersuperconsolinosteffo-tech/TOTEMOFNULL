package io.github.totemofnull.npc;

import java.util.EnumMap;
import java.util.Map;

/**
 * Pure description of the NULL armor appearance. The Bukkit layer
 * (NullEquipmentManager) translates these values into real armor trim
 * metadata. The trim pattern is always FLOW and is never configurable.
 *
 * <p>Visual profile per rank (all pieces are Netherite armor, which is dark):
 * <ul>
 *   <li>SOLDIER: all four pieces Netherite trim. Uniform, no accent.</li>
 *   <li>GENERAL: Netherite trim, chestplate with the General trim (default Redstone).</li>
 *   <li>COMMANDER: helmet and chestplate with the Commander trim (default Amethyst).</li>
 *   <li>APEX: all four pieces with the Apex trim (default Quartz), the most visible contrast on black.</li>
 * </ul>
 */
public final class ArmorTrimSpec {

    public static final String PATTERN = "FLOW";
    public static final String ARMOR_MATERIAL = "NETHERITE";

    public enum Slot { HELMET, CHESTPLATE, LEGGINGS, BOOTS }

    private static final String DEFAULT_GENERAL = "REDSTONE";
    private static final String DEFAULT_COMMANDER = "AMETHYST";
    private static final String DEFAULT_APEX = "QUARTZ";

    private ArmorTrimSpec() {
    }

    /** Trim material per slot for the given rank, with the default rank accents. */
    public static Map<Slot, String> forRank(NullRank rank) {
        return forRank(rank, DEFAULT_GENERAL, DEFAULT_COMMANDER, DEFAULT_APEX);
    }

    /** Trim material per slot for the given rank, with configured accent materials. */
    public static Map<Slot, String> forRank(NullRank rank, String general, String commander, String apex) {
        Map<Slot, String> map = new EnumMap<>(Slot.class);
        for (Slot slot : Slot.values()) {
            map.put(slot, ARMOR_MATERIAL);
        }
        switch (rank) {
            case SOLDIER -> {
            }
            case GENERAL -> map.put(Slot.CHESTPLATE, general);
            case COMMANDER -> {
                map.put(Slot.HELMET, commander);
                map.put(Slot.CHESTPLATE, commander);
            }
            case APEX -> {
                for (Slot slot : Slot.values()) {
                    map.put(slot, apex);
                }
            }
        }
        return map;
    }

    /** Optional leader cosmetic profile: Emerald Flow on all four pieces. */
    public static Map<Slot, String> leaderEmeraldProfile() {
        Map<Slot, String> map = new EnumMap<>(Slot.class);
        for (Slot slot : Slot.values()) {
            map.put(slot, "EMERALD");
        }
        return map;
    }
}
