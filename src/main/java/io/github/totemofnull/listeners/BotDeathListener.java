package io.github.totemofnull.listeners;

import io.github.totemofnull.core.ArmyManager;
import io.github.totemofnull.core.Bot;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.plugin.Plugin;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

/**
 * Handles a NULL unit's death. Drops are cleared, so no construction items or equipment
 * fall to the ground. The bot's work returns to the shared queue through the removal hooks,
 * and the NPC is destroyed on the next tick, outside the death event.
 */
public final class BotDeathListener implements Listener {

    private final Plugin plugin;
    private final ArmyManager armies;

    public BotDeathListener(Plugin plugin, ArmyManager armies) {
        this.plugin = plugin;
        this.armies = armies;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent event) {
        armies.botOfEntity(event.getEntity()).ifPresent(bot -> {
            event.getDrops().clear();
            event.setDroppedExp(0);
            int npcId = bot.npcId();
            armies.removeDeadBot(bot);
            plugin.getServer().getScheduler().runTask(plugin, () -> destroyNpc(npcId, bot));
        });
    }

    private void destroyNpc(int npcId, Bot bot) {
        var registry = CitizensAPI.getNPCRegistry();
        NPC npc = registry == null ? null : registry.getById(npcId);
        if (npc != null) {
            npc.destroy();
        }
        plugin.getLogger().info("NULL unit " + bot.username() + " was destroyed in combat.");
    }
}
