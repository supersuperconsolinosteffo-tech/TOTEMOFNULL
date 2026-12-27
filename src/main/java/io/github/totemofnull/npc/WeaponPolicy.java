package io.github.totemofnull.npc;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Hand equipment for each NULL rank. The policy is plain data (material names and enchantment levels), so the
 * progression can be unit-tested without a Bukkit server. {@link NullEquipmentManager} turns it into items.
 *
 * <p>Decisions where the specification gives no exact values:
 * <ul>
 *   <li>SOLDIER: Netherite sword, Sharpness III; shield, Unbreaking II.</li>
 *   <li>GENERAL: Netherite sword, Sharpness V, Fire Aspect II, Sweeping Edge III; shield, Unbreaking III, Mending I.</li>
 *   <li>COMMANDER: Netherite axe, Sharpness V; shield, Unbreaking III, Mending I.</li>
 *   <li>APEX: the maximum sword set from {@link EnchantmentPolicy#SWORD}; shield, Unbreaking III, Mending I.</li>
 *   <li>No crossbow is assigned. A NULL unit has two hand slots and the shield uses the off-hand, so a crossbow
 *       needs a ranged combat mode that does not exist yet. This is recorded as a limitation, not faked.</li>
 * </ul>
 */
public final class WeaponPolicy {

    /** A Minecraft item by its enum name (for example {@code NETHERITE_SWORD}) with enchantment levels by key. */
    public record Item(String material, Map<String, Integer> enchantments) {
        public Item {
            enchantments = Map.copyOf(enchantments);
        }
    }

    /** The main-hand and off-hand items of one rank. */
    public record Loadout(Item mainHand, Item offHand) {
    }

    private static final Map<NullRank, Loadout> LOADOUTS = new EnumMap<>(NullRank.class);

    static {
        Item shieldBasic = new Item("SHIELD", levels("unbreaking", 2));
        Item shield = new Item("SHIELD", levels("unbreaking", 3, "mending", 1));
        LOADOUTS.put(NullRank.SOLDIER, new Loadout(
                new Item("NETHERITE_SWORD", levels("sharpness", 3, "unbreaking", 3, "mending", 1)), shieldBasic));
        LOADOUTS.put(NullRank.GENERAL, new Loadout(
                new Item("NETHERITE_SWORD", levels("sharpness", 5, "fire_aspect", 2, "sweeping_edge", 3,
                        "unbreaking", 3, "mending", 1)), shield));
        LOADOUTS.put(NullRank.COMMANDER, new Loadout(
                new Item("NETHERITE_AXE", levels("sharpness", 5, "unbreaking", 3, "mending", 1)), shield));
        LOADOUTS.put(NullRank.APEX, new Loadout(
                new Item("NETHERITE_SWORD", EnchantmentPolicy.SWORD), shield));
    }

    private WeaponPolicy() {
    }

    public static Loadout forRank(NullRank rank) {
        Loadout loadout = LOADOUTS.get(rank);
        if (loadout == null) {
            throw new IllegalArgumentException("No loadout for rank " + rank);
        }
        return loadout;
    }

    private static Map<String, Integer> levels(Object... pairs) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], (Integer) pairs[i + 1]);
        }
        return map;
    }
}
