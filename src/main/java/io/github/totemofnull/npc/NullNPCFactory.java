package io.github.totemofnull.npc;

import io.github.totemofnull.sentinel.SentinelBridge;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import org.bukkit.Location;
import org.bukkit.entity.EntityType;

import java.util.logging.Logger;

/**
 * Creates Citizens NPCs for NULL units. NPCs are real Citizens entities that are
 * persisted by Citizens; the plugin never simulates NPCs with fake entities.
 */
public final class NullNPCFactory {

    private final NullEquipmentManager equipment;
    private final NullSkinManager skins;
    private final Logger log;
    private final SentinelBridge sentinel;

    public NullNPCFactory(NullEquipmentManager equipment, NullSkinManager skins, SentinelBridge sentinel, Logger log) {
        this.equipment = equipment;
        this.skins = skins;
        this.sentinel = sentinel;
        this.log = log;
    }

    /** Creates, skins, equips and spawns a NULL unit. The username is applied verbatim. */
    public NPC create(String username, NullRank rank, boolean leaderProfile, Location location) {
        NPCRegistry registry = CitizensAPI.getNPCRegistry();
        if (registry == null) {
            throw new IllegalStateException("Citizens is not enabled; cannot create NULL units");
        }
        NPC npc = registry.createNPC(EntityType.PLAYER, username);
        // Citizens protects NPCs from damage by default. NULL units must take damage to take part in combat.
        npc.setProtected(false);
        // NULL units never carry a Sentinel trait: Sentinel would compete with UnitNavigator and CombatManager.
        sentinel.disableAutonomy(npc);
        if (!skins.applyBlackSkin(npc)) {
            log.warning("NULL unit " + username + " has no configured black skin; it uses the default skin until skins.texture/skins.signature are set.");
        }
        equipment.apply(npc, rank, leaderProfile);
        if (!npc.spawn(location)) {
            npc.destroy();
            throw new IllegalStateException("Citizens failed to spawn NULL unit at " + location);
        }
        return npc;
    }
}
