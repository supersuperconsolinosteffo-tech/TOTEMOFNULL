package io.github.totemofnull.totem;

import io.github.totemofnull.config.PluginSettings;
import io.github.totemofnull.core.Army;
import io.github.totemofnull.core.ArmyManager;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.logging.Level;

/**
 * Executes the Void Link: every bound NULL unit is removed from the world
 * (its stasis representation is invalidated), with configured particles and sounds.
 * Removal uses NPC destruction rather than death, so no items are dropped.
 */
public final class VoidLinkManager {

    private final Plugin plugin;
    private final PluginSettings settings;
    private final ArmyManager armies;
    /** Number of Void Links that actually removed an army. One counter, so it does not grow with the armies. */
    private long executions;

    public VoidLinkManager(Plugin plugin, PluginSettings settings, ArmyManager armies) {
        this.plugin = plugin;
        this.settings = settings;
        this.armies = armies;
    }

    /**
     * Triggers the Void Link for one army.
     *
     * @param reason human-readable trigger description for logs
     * @return the number of NULL units removed
     */
    public int trigger(Army army, String reason) {
        // Idempotency: an army that is no longer registered has already been voided. A duplicate trigger does nothing,
        // so it cannot remove units twice or release chunk tickets twice.
        if (armies.army(army.id()).isEmpty()) {
            plugin.getLogger().log(Level.FINE, "Void Link for army {0} skipped: it is no longer registered ({1})",
                    new Object[]{army.id(), reason});
            return 0;
        }
        plugin.getLogger().log(Level.INFO, "Void Link triggered for army {0}: {1}", new Object[]{army.id(), reason});
        executions++;
        java.util.List<Location> positions = new java.util.ArrayList<>();
        for (var bot : army.bots()) {
            Location loc = armies.locationOf(bot);
            if (loc != null) {
                positions.add(loc);
            }
        }
        int removed = armies.destroyArmy(army);
        for (Location loc : positions) {
            playEffects(loc);
        }
        return removed;
    }

    /** How many Void Links have executed on this server run. Used by the functional harness to count triggers. */
    public long executions() {
        return executions;
    }

    private void playEffects(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        if (settings.voidLinkParticles) {
            world.spawnParticle(Particle.SQUID_INK, loc.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.02);
            world.spawnParticle(Particle.SMOKE, loc.clone().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.01);
        }
        if (settings.voidLinkSounds) {
            world.playSound(loc, Sound.ENTITY_WITHER_DEATH, 1.0f, 0.6f);
            world.playSound(loc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.5f);
        }
    }
}
