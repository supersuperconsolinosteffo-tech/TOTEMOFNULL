package io.github.totemofnull.totem;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.UUID;

/** Creates bound Totems of Null. Each totem carries the army UUID and the leader UUID. */
public final class NullTotemFactory {

    private static final List<String> LORE = List.of(
            "§8A fragment of the NULL stasis core.",
            "§8Its activation severs every NULL unit bound to it.",
            "§8Bound to one army. Keep it safe."
    );

    private final TotemIdentity identity;
    private final boolean curseOfVanishing;

    public NullTotemFactory(TotemIdentity identity, boolean curseOfVanishing) {
        this.identity = identity;
        this.curseOfVanishing = curseOfVanishing;
    }

    @SuppressWarnings("deprecation")
    public ItemStack create(UUID armyId, UUID leaderId) {
        ItemStack item = new ItemStack(Material.TOTEM_OF_UNDYING);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(TotemIdentity.DISPLAY_NAME);
        meta.setLore(LORE);
        if (curseOfVanishing) {
            Enchantment vanishing = Registry.ENCHANTMENT.get(NamespacedKey.minecraft("vanishing_curse"));
            if (vanishing == null) {
                throw new IllegalStateException("Curse of Vanishing is not present in this server's enchantment registry");
            }
            meta.addEnchant(vanishing, 1, true);
        }
        var pdc = meta.getPersistentDataContainer();
        pdc.set(identity.identityKey(), PersistentDataType.STRING, TotemIdentity.IDENTITY_VALUE);
        pdc.set(identity.versionKey(), PersistentDataType.STRING, TotemIdentity.VERSION_VALUE);
        pdc.set(identity.armyKey(), PersistentDataType.STRING, armyId.toString());
        pdc.set(identity.ownerKey(), PersistentDataType.STRING, leaderId.toString());
        item.setItemMeta(meta);
        return item;
    }
}
