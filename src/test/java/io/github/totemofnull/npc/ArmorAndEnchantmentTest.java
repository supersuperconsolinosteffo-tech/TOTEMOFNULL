package io.github.totemofnull.npc;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ArmorAndEnchantmentTest {

    @Test
    void soldierUsesNetheriteEverywhere() {
        Map<ArmorTrimSpec.Slot, String> m = ArmorTrimSpec.forRank(NullRank.SOLDIER);
        for (ArmorTrimSpec.Slot slot : ArmorTrimSpec.Slot.values()) {
            assertEquals("NETHERITE", m.get(slot), slot.name());
        }
    }

    @Test
    void generalUsesRedstoneOnlyOnChestplate() {
        Map<ArmorTrimSpec.Slot, String> m = ArmorTrimSpec.forRank(NullRank.GENERAL);
        assertEquals("REDSTONE", m.get(ArmorTrimSpec.Slot.CHESTPLATE));
        assertEquals("NETHERITE", m.get(ArmorTrimSpec.Slot.HELMET));
        assertEquals("NETHERITE", m.get(ArmorTrimSpec.Slot.LEGGINGS));
        assertEquals("NETHERITE", m.get(ArmorTrimSpec.Slot.BOOTS));
    }

    @Test
    void commanderAndApexUseQuartzOnlyOnChestplate() {
        for (NullRank rank : new NullRank[] {NullRank.COMMANDER, NullRank.APEX}) {
            Map<ArmorTrimSpec.Slot, String> m = ArmorTrimSpec.forRank(rank);
            assertEquals("QUARTZ", m.get(ArmorTrimSpec.Slot.CHESTPLATE), rank.name());
            assertEquals("NETHERITE", m.get(ArmorTrimSpec.Slot.HELMET), rank.name());
            assertEquals("NETHERITE", m.get(ArmorTrimSpec.Slot.LEGGINGS), rank.name());
            assertEquals("NETHERITE", m.get(ArmorTrimSpec.Slot.BOOTS), rank.name());
        }
    }

    @Test
    void leaderProfileIsEmeraldOnAllPieces() {
        for (String material : ArmorTrimSpec.leaderEmeraldProfile().values()) {
            assertEquals("EMERALD", material);
        }
        assertEquals("FLOW", ArmorTrimSpec.PATTERN);
    }

    @Test
    void thornsIsNeverAcceptedOnAnyArmorPiece() {
        Map<String, Integer>[] pieces = new Map[] {
                EnchantmentPolicy.HELMET, EnchantmentPolicy.CHESTPLATE,
                EnchantmentPolicy.LEGGINGS, EnchantmentPolicy.BOOTS};
        for (Map<String, Integer> piece : pieces) {
            assertFalse(piece.containsKey(EnchantmentPolicy.THORNS));
            assertTrue(EnchantmentPolicy.validateArmor(piece).isEmpty());
        }
    }

    @Test
    void thornsIsStrippedAndReportedWhenPresent() {
        Map<String, Integer> dirty = new java.util.LinkedHashMap<>(EnchantmentPolicy.CHESTPLATE);
        dirty.put(EnchantmentPolicy.THORNS, 3);
        assertFalse(EnchantmentPolicy.validateArmor(dirty).isEmpty());
        List<String> removed = new ArrayList<>();
        Map<String, Integer> clean = EnchantmentPolicy.sanitizeArmor(dirty, removed);
        assertFalse(clean.containsKey(EnchantmentPolicy.THORNS));
        assertEquals(List.of(EnchantmentPolicy.THORNS), removed);
        assertEquals(EnchantmentPolicy.CHESTPLATE.get("protection"), clean.get("protection"));
    }

    @Test
    void maximumLevelsMatchSpecification() {
        assertEquals(4, EnchantmentPolicy.BOOTS.get("protection"));
        assertEquals(4, EnchantmentPolicy.BOOTS.get("feather_falling"));
        assertEquals(3, EnchantmentPolicy.BOOTS.get("depth_strider"));
        assertEquals(3, EnchantmentPolicy.BOOTS.get("soul_speed"));
        assertEquals(3, EnchantmentPolicy.HELMET.get("respiration"));
        assertEquals(1, EnchantmentPolicy.HELMET.get("aqua_affinity"));
        assertEquals(5, EnchantmentPolicy.SWORD.get("sharpness"));
    }
}
