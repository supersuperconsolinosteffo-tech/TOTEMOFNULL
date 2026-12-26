package io.github.totemofnull.totem;

import io.github.totemofnull.config.PluginSettings;
import io.github.totemofnull.core.Army;
import io.github.totemofnull.core.ArmyManager;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Detects real activations of a bound Totem of Null. Ordinary totems and
 * copies that fail PDC validation or ownership checks are ignored.
 * Item movement between slots or containers never triggers anything.
 */
public final class NullTotemListener implements Listener {

    private final Plugin plugin;
    private final PluginSettings settings;
    private final TotemIdentity identity;
    private final ArmyManager armies;
    private final VoidLinkManager voidLink;

    public NullTotemListener(Plugin plugin, PluginSettings settings, TotemIdentity identity,
                             ArmyManager armies, VoidLinkManager voidLink) {
        this.plugin = plugin;
        this.settings = settings;
        this.identity = identity;
        this.armies = armies;
        this.voidLink = voidLink;
    }

    /** Activation: the totem is popped. The hand that held it is taken from the event. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onResurrect(EntityResurrectEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        EquipmentSlot hand = event.getHand();
        if (hand == null) {
            return;
        }
        ItemStack used = player.getInventory().getItem(hand);
        Optional<UUID> armyId = identity.armyId(used);
        if (armyId.isEmpty()) {
            return; // ordinary Totem of Undying or unbound copy
        }
        if (settings.voidLinkMode == VoidLinkMode.ADMIN_RECALL) {
            plugin.getLogger().info("A Totem of Null was popped but the mode is ADMIN_RECALL; ignoring activation.");
            return;
        }
        Optional<Army> army = resolveOwnedArmy(armyId.get(), player.getUniqueId());
        army.ifPresent(a -> voidLink.trigger(a, "totem activated by " + player.getName()));
    }

    /** Destruction: with Curse of Vanishing a bound totem is removed on death and never drops. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        if (settings.voidLinkMode != VoidLinkMode.TOTEM_DESTROYED || event.getKeepInventory()) {
            return;
        }
        Player player = event.getEntity();
        for (ItemStack stack : player.getInventory().getContents()) {
            Optional<UUID> armyId = identity.armyId(stack);
            if (armyId.isEmpty() || identity.ownerId(stack).filter(player.getUniqueId()::equals).isEmpty()) {
                continue;
            }
            boolean survivedAsDrop = event.getDrops().stream()
                    .anyMatch(d -> armyId.get().equals(identity.armyId(d).orElse(null)));
            if (!survivedAsDrop) {
                resolveOwnedArmy(armyId.get(), player.getUniqueId())
                        .ifPresent(a -> voidLink.trigger(a, "bound totem destroyed on death of " + player.getName()));
                return;
            }
        }
    }

    /** Destruction: a dropped bound totem that burns or is lava-killed is destroyed. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemDamage(EntityDamageEvent event) {
        if (settings.voidLinkMode != VoidLinkMode.TOTEM_DESTROYED || !(event.getEntity() instanceof Item item)) {
            return;
        }
        EntityDamageEvent.DamageCause cause = event.getCause();
        if (cause != EntityDamageEvent.DamageCause.FIRE && cause != EntityDamageEvent.DamageCause.FIRE_TICK
                && cause != EntityDamageEvent.DamageCause.LAVA) {
            return;
        }
        ItemStack stack = item.getItemStack();
        Optional<UUID> armyId = identity.armyId(stack);
        if (armyId.isEmpty()) {
            return;
        }
        if (item.getHealth() - event.getFinalDamage() <= 0) {
            armies.army(armyId.get()).ifPresent(a -> voidLink.trigger(a, "bound totem destroyed by " + cause));
        }
    }

    private Optional<Army> resolveOwnedArmy(UUID armyId, UUID claimedOwner) {
        Optional<Army> army = armies.army(armyId);
        if (army.isEmpty()) {
            plugin.getLogger().log(Level.WARNING, "Totem of Null references unknown army {0}; ignoring.", armyId);
            return Optional.empty();
        }
        if (!army.get().leader().equals(claimedOwner)) {
            plugin.getLogger().log(Level.WARNING, "Totem of Null owner does not match army leader; ignoring.");
            return Optional.empty();
        }
        return army;
    }
}
