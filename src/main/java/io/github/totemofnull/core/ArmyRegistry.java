package io.github.totemofnull.core;

import io.github.totemofnull.npc.NullRank;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Single source of truth for armies and bots. Enforces the ownership invariants:
 * one army per leader, one army per bot, and one bot per Citizens NPC id.
 * Not thread-safe; it is only accessed from the Bukkit main thread.
 */
public final class ArmyRegistry {

    private final Map<UUID, Army> armies = new LinkedHashMap<>();
    private final Map<UUID, UUID> armyByLeader = new HashMap<>();
    private final Map<UUID, Bot> bots = new HashMap<>();
    private final Map<Integer, UUID> botByNpcId = new HashMap<>();

    /** Returns the army owned by the leader, creating it when absent. */
    public Army armyForLeader(UUID leader, BotState defaultMode) {
        UUID existing = armyByLeader.get(leader);
        if (existing != null) {
            return armies.get(existing);
        }
        Army army = new Army(UUID.randomUUID(), leader, defaultMode);
        register(army);
        return army;
    }

    /** Registers an army loaded from persistence. Rejects duplicate ids or a second army for the same leader. */
    public void register(Army army) {
        if (armies.containsKey(army.id())) {
            throw new IllegalStateException("Duplicate army id " + army.id());
        }
        if (armyByLeader.containsKey(army.leader())) {
            throw new IllegalStateException("Leader " + army.leader() + " already owns an army");
        }
        armies.put(army.id(), army);
        armyByLeader.put(army.leader(), army.id());
    }

    public Optional<Army> armyOfLeader(UUID leader) {
        UUID id = armyByLeader.get(leader);
        return id == null ? Optional.empty() : Optional.ofNullable(armies.get(id));
    }

    public Optional<Army> army(UUID armyId) {
        return Optional.ofNullable(armies.get(armyId));
    }

    public Collection<Army> armies() {
        return List.copyOf(armies.values());
    }

    /** Adds a bot to an army. The NPC id must not already be bound to another bot. */
    public Bot addBot(Army army, UUID botId, int npcId, NullRank rank, String username, BotState state) {
        if (bots.containsKey(botId)) {
            throw new IllegalStateException("Duplicate bot id " + botId);
        }
        if (botByNpcId.containsKey(npcId)) {
            throw new IllegalStateException("NPC " + npcId + " is already bound to a NULL unit");
        }
        Bot bot = new Bot(botId, army.id(), npcId, rank, username, state);
        army.putBot(bot);
        bots.put(botId, bot);
        botByNpcId.put(npcId, botId);
        return bot;
    }

    public Optional<Bot> bot(UUID botId) {
        return Optional.ofNullable(bots.get(botId));
    }

    public Optional<Bot> botByNpcId(int npcId) {
        UUID id = botByNpcId.get(npcId);
        return id == null ? Optional.empty() : Optional.ofNullable(bots.get(id));
    }

    /** Returns the army that owns the bot, if any. */
    public Optional<Army> armyOfBot(Bot bot) {
        return army(bot.armyId());
    }

    /** Removes one bot from its army and from every index. */
    public void removeBot(Bot bot) {
        bots.remove(bot.id());
        botByNpcId.remove(bot.npcId());
        army(bot.armyId()).ifPresent(a -> a.removeBot(bot.id()));
    }

    /** Removes an army and all of its bots. Returns the removed bots so callers can clean up NPCs. */
    public List<Bot> removeArmy(Army army) {
        List<Bot> removed = new ArrayList<>();
        for (Bot bot : List.copyOf(army.bots())) {
            removed.add(bot);
            removeBot(bot);
        }
        armies.remove(army.id());
        armyByLeader.remove(army.leader());
        return removed;
    }

    public Set<String> takenUsernames() {
        Set<String> names = new HashSet<>();
        for (Bot bot : bots.values()) {
            names.add(bot.username());
        }
        return names;
    }

    public int botCount() {
        return bots.size();
    }
}
