package io.github.totemofnull.listeners;

import io.github.totemofnull.combat.CombatManager;
import io.github.totemofnull.construction.BuildManager;
import io.github.totemofnull.core.ArmyManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * When the leader disconnects, the army stops combat and pauses construction.
 * Units hold their positions and do not follow an offline leader. The army and its
 * ownership are kept; nothing is regenerated when the leader returns.
 */
public final class PlayerQuitListener implements Listener {

    private final ArmyManager armies;
    private final CombatManager combat;
    private final BuildManager builds;

    public PlayerQuitListener(ArmyManager armies, CombatManager combat, BuildManager builds) {
        this.armies = armies;
        this.combat = combat;
        this.builds = builds;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        armies.armyOfLeader(event.getPlayer().getUniqueId()).ifPresent(army -> {
            combat.release(army);
            builds.pause(army);
        });
    }
}
