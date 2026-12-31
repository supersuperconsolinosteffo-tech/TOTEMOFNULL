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

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Turns Totem of Null events into Void Link triggers. Which event counts is decided by the configured
 * {@link VoidLinkMode}; this listener only reports what happened, and each handler returns at once when its trigger
 * is not the configured one.
 *
 * <ul>
 *   <li>{@link VoidLinkMode.Trigger#POP}: {@link EntityResurrectEvent} with a bound Totem of Null in the hand that
 *       was used. Ordinary Totems of Undying have no identity tag and never match.</li>
 *   <li>{@link VoidLinkMode.Trigger#DESTRUCTION}, two events only:
 *       <ol>
 *         <li>{@link PlayerDeathEvent} while the bound Totem is in the inventory and is not among the drops. This
 *             is the Curse of Vanishing removal. A totem that drops on death is not destroyed.</li>
 *         <li>{@link EntityDamageEvent} on a dropped Item that is bound and takes fire, lava or lava-flow damage and
 *             dies from it.</li>
 *       </ol>
 *   </li>
 * </ul>
 *
 * Moving, swapping, dropping, picking up or storing a totem is not a trigger in any mode. Each trigger is checked
 * against the army in the server registry and the leader in the army record. Item lore and display names are never
 * read. Duplicate events are safe because {@link VoidLinkManager#trigger} does nothing for an army that is already
 * removed.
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

    /** POP: a totem is used to survive a lethal hit. The hand that held it is taken from the event. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onResurrect(EntityResurrectEvent event) {
        if (!settings.voidLinkMode.accepts(VoidLinkMode.Trigger.POP)) {
            return;
        }
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        EquipmentSlot hand = event.getHand();
        if (hand == null) {
            return;
        }
        Optional<UUID> armyId = identity.armyId(player.getInventory().getItem(hand));
        if (armyId.isEmpty()) {
            return; // ordinary Totem of Undying, or an unbound copy
        }
        resolveOwnedArmy(armyId.get(), player.getUniqueId())
                .ifPresent(a -> voidLink.trigger(a, "totem activated by " + player.getName()));
    }

    /**
     * DESTRUCTION (death): a bound totem that the player held and that is not among the drops was removed. With
     * Curse of Vanishing the totem never drops. Counts are compared per army, so a dropped totem of the same army
     * does not hide a destroyed one.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        if (!settings.voidLinkMode.accepts(VoidLinkMode.Trigger.DESTRUCTION) || event.getKeepInventory()) {
            return;
        }
        Player player = event.getEntity();
        Map<UUID, Integer> held = boundCounts(player.getInventory().getContents(), player.getUniqueId());
        if (held.isEmpty()) {
            return;
        }
        Map<UUID, Integer> dropped = boundCounts(event.getDrops().toArray(new ItemStack[0]), player.getUniqueId());
        for (Map.Entry<UUID, Integer> entry : held.entrySet()) {
            if (entry.getValue() > dropped.getOrDefault(entry.getKey(), 0)) {
                resolveOwnedArmy(entry.getKey(), player.getUniqueId()).ifPresent(a ->
                        voidLink.trigger(a, "bound totem destroyed on death of " + player.getName()));
            }
        }
    }

    /**
     * DESTRUCTION (item): a dropped bound totem takes fire or lava damage. The item is removed by the server when that
     * damage kills it, so the trigger is decided on the next tick: only a removed item counts. Cancelled damage is
     * ignored. The army is resolved from the registry, and the leader must match the one stored on the totem.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemDamage(EntityDamageEvent event) {
        if (!settings.voidLinkMode.accepts(VoidLinkMode.Trigger.DESTRUCTION)
                || !(event.getEntity() instanceof Item item)) {
            return;
        }
        EntityDamageEvent.DamageCause cause = event.getCause();
        if (cause != EntityDamageEvent.DamageCause.FIRE && cause != EntityDamageEvent.DamageCause.FIRE_TICK
                && cause != EntityDamageEvent.DamageCause.LAVA) {
            return;
        }
        ItemStack stack = item.getItemStack();
        Optional<UUID> armyId = identity.armyId(stack);
        Optional<UUID> owner = identity.ownerId(stack);
        if (armyId.isEmpty() || owner.isEmpty()) {
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (item.isValid()) {
                return; // the item survived the hit
            }
            resolveOwnedArmy(armyId.get(), owner.get())
                    .ifPresent(a -> voidLink.trigger(a, "bound totem destroyed by " + cause));
        });
    }

    /** Counts the bound totems of one owner in a stack list, per army. Invalid or foreign totems are not counted. */
    private Map<UUID, Integer> boundCounts(ItemStack[] stacks, UUID owner) {
        Map<UUID, Integer> counts = new HashMap<>();
        for (ItemStack stack : stacks) {
            Optional<UUID> armyId = identity.armyId(stack);
            if (armyId.isPresent() && identity.ownerId(stack).filter(owner::equals).isPresent()) {
                counts.merge(armyId.get(), 1, Integer::sum);
            }
        }
        return counts;
    }

    /** The army with this id, only when its leader is the claimed owner. Anything else is ignored with a warning. */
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
