package io.github.totemofnull.npc;

import io.github.totemofnull.config.PluginSettings;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.trait.trait.Equipment;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Builds real Bukkit items for NULL units (Netherite armor with FLOW trims,
 * maximum legitimate enchantments, Thorns stripped) and applies them to the
 * Citizens Equipment trait so they persist with the NPC.
 */
public final class NullEquipmentManager {

    private final PluginSettings settings;

    public NullEquipmentManager(PluginSettings settings) {
        this.settings = settings;
    }

    /** Applies the full equipment profile for the rank to the NPC. Returns the removed-enchantment report. */
    public List<String> apply(NPC npc, NullRank rank, boolean leaderProfile) {
        List<String> removed = new ArrayList<>();
        Map<ArmorTrimSpec.Slot, String> trims = leaderProfile
                ? leaderTrims()
                : rankTrims(rank);
        Equipment equipment = npc.getOrAddTrait(Equipment.class);
        equipment.set(Equipment.EquipmentSlot.HELMET, armor(Material.NETHERITE_HELMET, EnchantmentPolicy.HELMET,
                trims.get(ArmorTrimSpec.Slot.HELMET), removed));
        equipment.set(Equipment.EquipmentSlot.CHESTPLATE, armor(Material.NETHERITE_CHESTPLATE, EnchantmentPolicy.CHESTPLATE,
                trims.get(ArmorTrimSpec.Slot.CHESTPLATE), removed));
        equipment.set(Equipment.EquipmentSlot.LEGGINGS, armor(Material.NETHERITE_LEGGINGS, EnchantmentPolicy.LEGGINGS,
                trims.get(ArmorTrimSpec.Slot.LEGGINGS), removed));
        equipment.set(Equipment.EquipmentSlot.BOOTS, armor(Material.NETHERITE_BOOTS, EnchantmentPolicy.BOOTS,
                trims.get(ArmorTrimSpec.Slot.BOOTS), removed));
        WeaponPolicy.Loadout loadout = WeaponPolicy.forRank(rank);
        equipment.set(Equipment.EquipmentSlot.HAND, fromPolicy(loadout.mainHand()));
        equipment.set(Equipment.EquipmentSlot.OFF_HAND, fromPolicy(loadout.offHand()));
        return removed;
    }

    /** Sets the NPC's main hand. Used for the non-consumed visual block during construction. */
    public void setHand(NPC npc, ItemStack item) {
        npc.getOrAddTrait(Equipment.class).set(Equipment.EquipmentSlot.HAND, item);
    }

    /** Restores the rank's combat weapon in the main hand. */
    public void restoreWeapon(NPC npc, NullRank rank) {
        setHand(npc, combatWeapon(rank));
    }

    /** Non-consumed visual item: the block being placed, shown in the main hand. */
    public ItemStack buildVisual(Material blockMaterial) {
        return new ItemStack(blockMaterial.isItem() ? blockMaterial : Material.STONE);
    }

    /** The main-hand weapon of the rank, from {@link WeaponPolicy}. */
    public ItemStack combatWeapon(NullRank rank) {
        return fromPolicy(WeaponPolicy.forRank(rank).mainHand());
    }

    /** The off-hand shield of the rank, from {@link WeaponPolicy}. */
    public ItemStack shield(NullRank rank) {
        return fromPolicy(WeaponPolicy.forRank(rank).offHand());
    }

    private ItemStack fromPolicy(WeaponPolicy.Item item) {
        Material material;
        try {
            material = Material.valueOf(item.material());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Unknown material in weapon policy: " + item.material(), ex);
        }
        return enchanted(material, item.enchantments());
    }

    /** Builds one armor piece with the FLOW trim and Thorns removed. */
    public ItemStack armor(Material material, Map<String, Integer> levels, String trimMaterialKey, List<String> removedOut) {
        Map<String, Integer> clean = settings.prohibitThorns
                ? EnchantmentPolicy.sanitizeArmor(levels, removedOut)
                : levels;
        ItemStack item = enchanted(material, clean);
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof ArmorMeta armorMeta) {
            TrimMaterial trimMat = Registry.TRIM_MATERIAL.get(NamespacedKey.minecraft(trimMaterialKey.toLowerCase(Locale.ROOT)));
            TrimPattern pattern = Registry.TRIM_PATTERN.get(NamespacedKey.minecraft(ArmorTrimSpec.PATTERN.toLowerCase(Locale.ROOT)));
            if (trimMat == null || pattern == null) {
                throw new IllegalStateException("Trim registry entry missing: " + trimMaterialKey + " / " + ArmorTrimSpec.PATTERN);
            }
            armorMeta.setTrim(new ArmorTrim(trimMat, pattern));
            item.setItemMeta(armorMeta);
        }
        return item;
    }

    /** The trim material for each slot of a standard rank. */
    public Map<ArmorTrimSpec.Slot, String> rankTrims(NullRank rank) {
        Map<ArmorTrimSpec.Slot, String> map = new EnumMap<>(ArmorTrimSpec.Slot.class);
        map.putAll(ArmorTrimSpec.forRank(rank));
        switch (rank) {
            case GENERAL -> map.put(ArmorTrimSpec.Slot.CHESTPLATE, settings.generalChestplateTrim);
            case COMMANDER -> map.put(ArmorTrimSpec.Slot.CHESTPLATE, settings.commanderChestplateTrim);
            case APEX -> map.put(ArmorTrimSpec.Slot.CHESTPLATE, settings.apexChestplateTrim);
            default -> {
            }
        }
        return map;
    }

    private Map<ArmorTrimSpec.Slot, String> leaderTrims() {
        Map<ArmorTrimSpec.Slot, String> map = new EnumMap<>(ArmorTrimSpec.Slot.class);
        for (ArmorTrimSpec.Slot slot : ArmorTrimSpec.Slot.values()) {
            map.put(slot, settings.leaderProfileTrim);
        }
        return map;
    }

    private ItemStack enchanted(Material material, Map<String, Integer> levels) {
        ItemStack item = new ItemStack(material);
        for (Map.Entry<String, Integer> entry : levels.entrySet()) {
            Enchantment enchantment = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(entry.getKey()));
            if (enchantment == null) {
                throw new IllegalStateException("Enchantment missing from registry: " + entry.getKey());
            }
            item.addUnsafeEnchantment(enchantment, entry.getValue());
        }
        return item;
    }

    /**
     * Validates a fully built armor item. Returns the problems found; an empty list means valid.
     * Thorns and wrong trim pattern are reported.
     */
    public static List<String> validateArmor(ItemStack item) {
        List<String> problems = new ArrayList<>();
        for (Enchantment e : item.getEnchantments().keySet()) {
            if (e.getKey().getKey().equals(EnchantmentPolicy.THORNS)) {
                problems.add("Thorns detected on " + item.getType());
            }
        }
        if (item.getItemMeta() instanceof ArmorMeta armorMeta && armorMeta.hasTrim()) {
            ArmorTrim trim = armorMeta.getTrim();
            if (trim != null && !trim.getPattern().getKey().getKey().equals("flow")) {
                problems.add("Trim pattern is not FLOW on " + item.getType());
            }
        }
        return problems;
    }
}
