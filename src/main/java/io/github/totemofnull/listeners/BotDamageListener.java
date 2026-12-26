package io.github.totemofnull.listeners;

import io.github.totemofnull.combat.FriendlyFireProtection;
import io.github.totemofnull.combat.FriendlyFireProtection.Role;
import io.github.totemofnull.core.ArmyManager;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;

/**
 * Friendly-fire prevention. Runs first (LOWEST priority) so that no NULL-side
 * damage reaches the combat logic. Attackers are resolved through projectile
 * shooters and explosion sources, so indirect damage is covered too.
 */
public final class BotDamageListener implements Listener {

    private final ArmyManager armies;

    public BotDamageListener(ArmyManager armies) {
        this.armies = armies;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        Entity source = resolveSource(event.getDamager());
        Role attacker = roleOf(source);
        Role victim = roleOf(event.getEntity());
        boolean explosion = event.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                || event.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION;
        boolean blocked = explosion
                ? FriendlyFireProtection.blocksExplosion(attacker, victim)
                : FriendlyFireProtection.blocksDamage(attacker, victim);
        if (blocked) {
            event.setCancelled(true);
        }
    }

    /** Projectiles resolve to their shooter; primed TNT resolves to its igniter. */
    static Entity resolveSource(Entity damager) {
        Entity current = damager;
        for (int depth = 0; depth < 4 && current != null; depth++) {
            if (current instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
                current = shooter;
            } else if (current instanceof TNTPrimed tnt && tnt.getSource() != null) {
                current = tnt.getSource();
            } else {
                break;
            }
        }
        return current;
    }

    Role roleOf(Entity entity) {
        if (entity == null) {
            return Role.NONE;
        }
        if (entity instanceof Player player && armies.armyOfLeader(player.getUniqueId()).isPresent()) {
            return Role.LEADER;
        }
        if (armies.botOfEntity(entity).isPresent()) {
            return Role.UNIT;
        }
        return Role.NONE;
    }
}
