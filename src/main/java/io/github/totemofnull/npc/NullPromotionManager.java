package io.github.totemofnull.npc;

import io.github.totemofnull.core.Bot;
import net.citizensnpcs.api.npc.NPC;

import java.util.Set;

/**
 * Promotes a NULL unit one rank at a time. The new username and the equipment are
 * computed first; the bot's fields change only after everything succeeded, so a
 * failed promotion leaves the unit unchanged. Internal identity is never touched.
 */
public final class NullPromotionManager {

    private final NullNameGenerator names;
    private final NullEquipmentManager equipment;
    private final NullSkinManager skins;
    private final boolean apexEnabled;

    public NullPromotionManager(NullNameGenerator names, NullEquipmentManager equipment, NullSkinManager skins,
                                boolean apexEnabled) {
        this.names = names;
        this.equipment = equipment;
        this.skins = skins;
        this.apexEnabled = apexEnabled;
    }

    /**
     * @param taken usernames already in use
     * @return the new username
     * @throws IllegalArgumentException when the promotion is not the next step or APEX is disabled
     */
    public String promote(Bot bot, NPC npc, NullRank target, boolean leaderProfile, Set<String> taken) {
        if (bot.rank().next() != target) {
            throw new IllegalArgumentException("Cannot promote " + bot.rank() + " directly to " + target
                    + "; the next rank is " + bot.rank().next());
        }
        if (target == NullRank.APEX && !apexEnabled) {
            throw new IllegalArgumentException("APEX rank is disabled in the configuration");
        }
        String newName = names.generateUnique(target, taken);
        NullRank oldRank = bot.rank();
        String oldName = bot.username();
        try {
            equipment.apply(npc, target, leaderProfile);
            npc.setName(newName);
            // The new rank's skin is requested only here, after the name and equipment succeeded.
            skins.applyFor(npc, target);
        } catch (RuntimeException ex) {
            equipment.apply(npc, oldRank, leaderProfile);
            npc.setName(oldName);
            throw ex;
        }
        bot.setRank(target);
        bot.setUsername(newName);
        return newName;
    }
}
