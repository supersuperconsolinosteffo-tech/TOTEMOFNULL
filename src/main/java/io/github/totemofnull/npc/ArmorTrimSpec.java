package io.github.totemofnull.npc;

import java.util.EnumMap;
import java.util.Map;

/**
 * Pure description of the NULL armor appearance. The Bukkit layer
 * (NullArmorTrimManager) translates these values into real armor trim
 * metadata. The trim pattern is always FLOW and is never configurable.
 */
public final class ArmorTrimSpec {

    public static final String PATTERN = "FLOW";
    public static final String ARMOR_MATERIAL = "NETHERITE";

    public enum Slot { HELMET, CHESTPLATE, LEGGINGS, BOOTS }

    private ArmorTrimSpec() {
    }

    /** Standard trim material per slot for the given rank. */
    public static Map<Slot, String> forRank(NullRank rank) {
        Map<Slot, String> map = new EnumMap<>(Slot.class);
        map.put(Slot.HELMET, "NETHERITE");
        map.put(Slot.LEGGINGS, "NETHERITE");
        map.put(Slot.BOOTS, "NETHERITE");
        map.put(Slot.CHESTPLATE, switch (rank) {
            case SOLDIER -> "NETHERITE";
            case GENERAL -> "REDSTONE";
            case COMMANDER, APEX -> "QUARTZ";
        });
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
