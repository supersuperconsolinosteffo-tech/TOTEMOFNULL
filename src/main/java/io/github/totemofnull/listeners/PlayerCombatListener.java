package io.github.totemofnull.listeners;

import io.github.totemofnull.combat.CombatManager;
import io.github.totemofnull.core.ArmyManager;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

/**
 * Automatic aggro. There is no attack command. Offensive aggro: the leader hits an
 * entity. Defensive aggro: the leader or any NULL unit is hit by an entity.
 * Runs after friendly-fire protection, so blocked damage never starts combat.
 */
public final class PlayerCombatListener implements Listener {

    private final ArmyManager armies;
    private final CombatManager combat;

    public PlayerCombatListener(ArmyManager armies, CombatManager combat) {
        this.armies = armies;
        this.combat = combat;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        Entity attacker = BotDamageListener.resolveSource(event.getDamager());
        Entity victim = event.getEntity();

        if (attacker instanceof Player player) {
            armies.armyOfLeader(player.getUniqueId())
                    .ifPresent(army -> combat.engage(army, victim, "leader attacked " + victim.getType()));
        }
        if (victim instanceof Player player) {
            armies.armyOfLeader(player.getUniqueId())
                    .ifPresent(army -> combat.engage(army, attacker, "leader was attacked"));
        }
        armies.botOfEntity(victim).ifPresent(bot ->
                armies.army(bot.armyId()).ifPresent(army -> combat.onUnitAttacked(army, bot, attacker, "unit was attacked")));
    }
}
