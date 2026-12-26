package io.github.totemofnull.totem;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Optional;
import java.util.UUID;

/**
 * Reads and validates the PersistentDataContainer identity of a Totem of Null.
 * Display name, lore, enchantments and material are never trusted on their own:
 * a vanilla Totem of Undying has no identity tag and is always rejected.
 */
public final class TotemIdentity {

    public static final String IDENTITY_VALUE = "null_totem";
    public static final String VERSION_VALUE = "1";
    public static final String DISPLAY_NAME = "§0§lTotem of Null";

    private final NamespacedKey identityKey;
    private final NamespacedKey armyKey;
    private final NamespacedKey ownerKey;
    private final NamespacedKey versionKey;

    public TotemIdentity(Plugin plugin) {
        this.identityKey = new NamespacedKey(plugin, "totem_identity");
        this.armyKey = new NamespacedKey(plugin, "army_uuid");
        this.ownerKey = new NamespacedKey(plugin, "owner_uuid");
        this.versionKey = new NamespacedKey(plugin, "totem_version");
    }

    public NamespacedKey identityKey() { return identityKey; }
    public NamespacedKey armyKey() { return armyKey; }
    public NamespacedKey ownerKey() { return ownerKey; }
    public NamespacedKey versionKey() { return versionKey; }

    /** Pure validation of the identity tags, usable without a server. */
    public static boolean isValidTags(String identity, String version, String army, String owner) {
        return IDENTITY_VALUE.equals(identity)
                && VERSION_VALUE.equals(version)
                && parseUuid(army).isPresent()
                && parseUuid(owner).isPresent();
    }

    /** True when the item is a valid, bound Totem of Null. */
    public boolean isTotemOfNull(ItemStack item) {
        return readTags(item).isPresent();
    }

    /** Army id stored on a valid Totem of Null. */
    public Optional<UUID> armyId(ItemStack item) {
        return readTags(item).map(Tags::army);
    }

    /** Leader UUID stored on a valid Totem of Null. */
    public Optional<UUID> ownerId(ItemStack item) {
        return readTags(item).map(Tags::owner);
    }

    private Optional<Tags> readTags(ItemStack item) {
        if (item == null || item.getType() != Material.TOTEM_OF_UNDYING || !item.hasItemMeta()) {
            return Optional.empty();
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return Optional.empty();
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String identity = pdc.get(identityKey, PersistentDataType.STRING);
        String version = pdc.get(versionKey, PersistentDataType.STRING);
        String army = pdc.get(armyKey, PersistentDataType.STRING);
        String owner = pdc.get(ownerKey, PersistentDataType.STRING);
        if (!isValidTags(identity, version, army, owner)) {
            return Optional.empty();
        }
        return Optional.of(new Tags(UUID.fromString(army), UUID.fromString(owner)));
    }

    static Optional<UUID> parseUuid(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(raw));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    private record Tags(UUID army, UUID owner) {
    }
}
