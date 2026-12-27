package io.github.totemofnull.npc;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rank progression for hand equipment, checked as data. The live harness checks the real NPC items. */
class WeaponPolicyTest {

    private static int level(Map<String, Integer> enchantments, String key) {
        return enchantments.getOrDefault(key, 0);
    }

    @Test
    void everyRankHasALoadout() {
        for (NullRank rank : NullRank.values()) {
            assertTrue(WeaponPolicy.forRank(rank) != null, rank.name());
        }
    }

    @Test
    void ranksDoNotShareAnIdenticalLoadout() {
        Set<WeaponPolicy.Loadout> seen = new HashSet<>();
        for (NullRank rank : NullRank.values()) {
            assertTrue(seen.add(WeaponPolicy.forRank(rank)), "duplicate loadout for " + rank);
        }
    }

    @Test
    void meleeWeaponsAreNetheriteSwordOrAxe() {
        for (NullRank rank : NullRank.values()) {
            String material = WeaponPolicy.forRank(rank).mainHand().material();
            assertTrue(material.equals("NETHERITE_SWORD") || material.equals("NETHERITE_AXE"),
                    rank + " uses " + material);
        }
    }

    @Test
    void commanderUsesAxeAndOthersUseSword() {
        assertEquals("NETHERITE_AXE", WeaponPolicy.forRank(NullRank.COMMANDER).mainHand().material());
        assertEquals("NETHERITE_SWORD", WeaponPolicy.forRank(NullRank.SOLDIER).mainHand().material());
        assertEquals("NETHERITE_SWORD", WeaponPolicy.forRank(NullRank.GENERAL).mainHand().material());
        assertEquals("NETHERITE_SWORD", WeaponPolicy.forRank(NullRank.APEX).mainHand().material());
    }

    @Test
    void everyRankWearsAShieldOffHand() {
        for (NullRank rank : NullRank.values()) {
            assertEquals("SHIELD", WeaponPolicy.forRank(rank).offHand().material(), rank.name());
        }
    }

    @Test
    void noRankAssignsRangedWeapons() {
        for (NullRank rank : NullRank.values()) {
            WeaponPolicy.Loadout loadout = WeaponPolicy.forRank(rank);
            for (String material : new String[]{loadout.mainHand().material(), loadout.offHand().material()}) {
                assertFalse(material.contains("BOW") || material.equals("CROSSBOW"), rank + " has " + material);
            }
        }
    }

    @Test
    void sharpnessAndShieldProgressMonotonically() {
        NullRank[] order = {NullRank.SOLDIER, NullRank.GENERAL, NullRank.COMMANDER, NullRank.APEX};
        for (int i = 1; i < order.length; i++) {
            Map<String, Integer> prev = WeaponPolicy.forRank(order[i - 1]).mainHand().enchantments();
            Map<String, Integer> cur = WeaponPolicy.forRank(order[i]).mainHand().enchantments();
            assertTrue(level(cur, "sharpness") >= level(prev, "sharpness"),
                    order[i] + " sharpness below " + order[i - 1]);
            assertTrue(level(WeaponPolicy.forRank(order[i]).offHand().enchantments(), "unbreaking")
                    >= level(WeaponPolicy.forRank(order[i - 1]).offHand().enchantments(), "unbreaking"),
                    order[i] + " shield below " + order[i - 1]);
        }
        assertNotEquals(level(WeaponPolicy.forRank(NullRank.SOLDIER).mainHand().enchantments(), "sharpness"),
                level(WeaponPolicy.forRank(NullRank.GENERAL).mainHand().enchantments(), "sharpness"));
    }

    @Test
    void enchantmentLevelsWithinVanillaMaximums() {
        Map<String, Integer> maxLevels = Map.of("sharpness", 5, "unbreaking", 3, "mending", 1,
                "fire_aspect", 2, "sweeping_edge", 3, "looting", 3, "knockback", 2);
        for (NullRank rank : NullRank.values()) {
            WeaponPolicy.Loadout loadout = WeaponPolicy.forRank(rank);
            for (Map<String, Integer> enchantments : new Map[]{loadout.mainHand().enchantments(),
                    loadout.offHand().enchantments()}) {
                for (Map.Entry<String, Integer> e : enchantments.entrySet()) {
                    assertTrue(e.getValue() <= maxLevels.get(e.getKey()), rank + " " + e);
                }
            }
        }
    }

    @Test
    void noWeaponOrShieldCarriesThorns() {
        for (NullRank rank : NullRank.values()) {
            WeaponPolicy.Loadout loadout = WeaponPolicy.forRank(rank);
            assertFalse(loadout.mainHand().enchantments().containsKey(EnchantmentPolicy.THORNS));
            assertFalse(loadout.offHand().enchantments().containsKey(EnchantmentPolicy.THORNS));
        }
    }
}
