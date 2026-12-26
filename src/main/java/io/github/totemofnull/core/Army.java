package io.github.totemofnull.core;

import org.bukkit.Location;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One NULL army, owned by exactly one leader player. The army is referenced by
 * its immutable UUID, which is also stored in every bound Totem of Null.
 */
public final class Army {

    private final UUID id;
    private final UUID leader;
    private BotState mode;
    private Location guardPoint;
    private UUID target;
    private final Map<UUID, Bot> bots = new LinkedHashMap<>();

    public Army(UUID id, UUID leader, BotState mode) {
        this.id = id;
        this.leader = leader;
        this.mode = mode;
    }

    public UUID id() { return id; }
    public UUID leader() { return leader; }
    public BotState mode() { return mode; }
    public Location guardPoint() { return guardPoint; }
    public UUID target() { return target; }

    public void setMode(BotState mode) { this.mode = mode; }
    public void setGuardPoint(Location guardPoint) { this.guardPoint = guardPoint; }
    public void setTarget(UUID target) { this.target = target; }

    public Collection<Bot> bots() {
        return Collections.unmodifiableCollection(bots.values());
    }

    public Bot bot(UUID botId) {
        return bots.get(botId);
    }

    public int size() {
        return bots.size();
    }

    void putBot(Bot bot) {
        bots.put(bot.id(), bot);
    }

    void removeBot(UUID botId) {
        bots.remove(botId);
    }
}
