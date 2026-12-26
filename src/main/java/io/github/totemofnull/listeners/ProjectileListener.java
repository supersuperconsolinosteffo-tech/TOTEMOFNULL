package io.github.totemofnull.listeners;

import io.github.totemofnull.combat.CombatManager;
import io.github.totemofnull.core.ArmyManager;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;

/** Records which NULL unit fired each projectile, so friendly fire can be attributed correctly. */
public final class ProjectileListener implements Listener {

    private final ArmyManager armies;
    private final CombatManager combat;

    public ProjectileListener(ArmyManager armies, CombatManager combat) {
        this.armies = armies;
        this.combat = combat;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLaunch(ProjectileLaunchEvent event) {
        Projectile projectile = event.getEntity();
        if (projectile.getShooter() instanceof org.bukkit.entity.Entity shooter) {
            armies.botOfEntity(shooter).ifPresent(bot ->
                    combat.projectiles.track(projectile.getUniqueId(), bot.id(), org.bukkit.Bukkit.getCurrentTick()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onHit(ProjectileHitEvent event) {
        combat.projectiles.untrack(event.getEntity().getUniqueId());
    }
}
