package io.github.totemofnull.npc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Enchantment rules for NULL equipment, expressed with Bukkit-style keys
 * (lowercase enchantment names). Thorns is an absolute prohibition on any
 * NULL armor piece and is stripped by {@link #sanitizeArmor(Map)}.
 */
public final class EnchantmentPolicy {

    public static final String THORNS = "thorns";

    /** Maximum legitimate levels for the Netherite armor pieces, as specified. */
    public static final Map<String, Integer> HELMET = levels(
            "protection", 4, "unbreaking", 3, "mending", 1, "respiration", 3, "aqua_affinity", 1);
    public static final Map<String, Integer> CHESTPLATE = levels(
            "protection", 4, "unbreaking", 3, "mending", 1);
    public static final Map<String, Integer> LEGGINGS = levels(
            "protection", 4, "unbreaking", 3, "mending", 1, "swift_sneak", 3);
    public static final Map<String, Integer> BOOTS = levels(
            "protection", 4, "unbreaking", 3, "mending", 1,
            "feather_falling", 4, "depth_strider", 3, "soul_speed", 3);

    public static final Map<String, Integer> SWORD = levels(
            "sharpness", 5, "unbreaking", 3, "mending", 1, "fire_aspect", 2,
            "looting", 3, "sweeping_edge", 3, "knockback", 2);

    private EnchantmentPolicy() {
    }

    /**
     * Removes forbidden enchantments from an armor enchantment map.
     *
     * @return the sanitized copy; the removed keys are reported via {@code removedOut}
     */
    public static Map<String, Integer> sanitizeArmor(Map<String, Integer> enchantments, List<String> removedOut) {
        Map<String, Integer> clean = new LinkedHashMap<>(enchantments);
        if (clean.remove(THORNS) != null && removedOut != null) {
            removedOut.add(THORNS);
        }
        return clean;
    }

    /** Returns the list of validation failures; an empty list means the armor map is valid. */
    public static List<String> validateArmor(Map<String, Integer> enchantments) {
        List<String> problems = new ArrayList<>();
        if (enchantments.containsKey(THORNS)) {
            problems.add("Thorns is prohibited on NULL armor");
        }
        return problems;
    }

    private static Map<String, Integer> levels(Object... pairs) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], (Integer) pairs[i + 1]);
        }
        return Map.copyOf(map);
    }
}
