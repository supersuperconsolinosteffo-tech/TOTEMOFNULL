package io.github.totemofnull.sentinel;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.mcmonkey.sentinel.events.SentinelAttackEvent;
import org.mcmonkey.sentinel.events.SentinelChaseNewTargetEvent;
import org.mcmonkey.sentinel.events.SentinelWantsToPathEvent;

/**
 * Vetoes Sentinel's autonomous attacks, path requests and chase-target changes for NPCs managed by
 * {@link SentinelBridge}. Registered only when Sentinel 2.9.4 is active, so the Sentinel event classes are
 * never loaded otherwise.
 */
final class SentinelVetoListener implements Listener {

    private final SentinelBridge bridge;

    SentinelVetoListener(SentinelBridge bridge) {
        this.bridge = bridge;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onAttack(SentinelAttackEvent event) {
        if (bridge.isManaged(event.getNPC())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPath(SentinelWantsToPathEvent event) {
        if (bridge.isManaged(event.getNPC())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onChase(SentinelChaseNewTargetEvent event) {
        if (bridge.isManaged(event.getNPC())) {
            event.setCancelled(true);
        }
    }
}
