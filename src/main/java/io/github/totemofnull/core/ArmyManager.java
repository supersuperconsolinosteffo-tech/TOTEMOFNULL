package io.github.totemofnull.core;

import io.github.totemofnull.config.PluginSettings;
import io.github.totemofnull.npc.NullEquipmentManager;
import io.github.totemofnull.npc.NullNPCFactory;
import io.github.totemofnull.npc.NullNameGenerator;
import io.github.totemofnull.npc.NullPromotionManager;
import io.github.totemofnull.npc.NullRank;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.logging.Logger;

/**
 * Owns the army lifecycle: spawning, mode changes, regrouping, following,
 * promotion and teardown. All methods run on the Bukkit main thread.
 */
public final class ArmyManager {

    /** Ticks between movement passes. Movement is the owner of FOLLOW, GUARD and REGROUP navigation. */
    static final int MOVEMENT_TICK_INTERVAL = 10;
    /** A follower is arrived when it is this close to its ring spot; it then stops and holds. */
    static final double FOLLOW_ARRIVAL = 2.0;
    static final double REGROUP_ARRIVAL = 2.5;
    /** Spacing of guards around the guard point. Capped by the guard radius. */
    static final double GUARD_SPACING = 2.5;

    private final PluginSettings settings;
    private final ArmyRegistry registry = new ArmyRegistry();
    private final UnitNavigator navigator;
    private final NullNPCFactory npcFactory;
    private final NullEquipmentManager equipment;
    private final NullPromotionManager promotion;
    private final NullNameGenerator names;
    private final Logger log;
    private final List<Consumer<Bot>> botRemovedHooks = new ArrayList<>();
    private final List<Consumer<Army>> armyRemovedHooks = new ArrayList<>();
    private final List<Consumer<Army>> regroupHooks = new ArrayList<>();
    private final List<Consumer<Bot>> botSpawnedHooks = new ArrayList<>();

    public ArmyManager(PluginSettings settings, NullNPCFactory npcFactory, NullEquipmentManager equipment,
                       Logger log) {
        this.settings = settings;
        this.npcFactory = npcFactory;
        this.equipment = equipment;
        this.names = new NullNameGenerator(new Random(), settings.apexLength);
        this.promotion = new NullPromotionManager(names, equipment, settings.apexEnabled);
        this.log = log;
        this.navigator = new UnitNavigator(log);
    }

    public ArmyRegistry registry() { return registry; }
    /** The only path to Citizens navigation. Combat and construction controllers drive units through it. */
    public UnitNavigator navigator() { return navigator; }
    public PluginSettings settings() { return settings; }
    public NullEquipmentManager equipment() { return equipment; }

    public Optional<Army> army(UUID armyId) { return registry.army(armyId); }
    public Optional<Army> armyOfLeader(UUID leader) { return registry.armyOfLeader(leader); }
    public Collection<Army> armies() { return registry.armies(); }

    public void onBotRemoved(Consumer<Bot> hook) { botRemovedHooks.add(hook); }
    public void onArmyRemoved(Consumer<Army> hook) { armyRemovedHooks.add(hook); }
    public void onRegroup(Consumer<Army> hook) { regroupHooks.add(hook); }
    /** Fired once per unit after a whole spawn call succeeded; a failed call fires nothing. */
    public void onBotSpawned(Consumer<Bot> hook) { botSpawnedHooks.add(hook); }

    /** Citizens NPC bound to a bot, or null when the NPC no longer exists. */
    public NPC npc(Bot bot) {
        NPCRegistry npcs = CitizensAPI.getNPCRegistry();
        return npcs == null ? null : npcs.getById(bot.npcId());
    }

    /** The bot whose NPC is the given entity, if any. */
    public Optional<Bot> botOfEntity(Entity entity) {
        NPCRegistry npcs = CitizensAPI.getNPCRegistry();
        if (npcs == null || entity == null) {
            return Optional.empty();
        }
        NPC npc = npcs.getNPC(entity);
        return npc == null ? Optional.empty() : registry.botByNpcId(npc.getId());
    }

    /** Current location of a spawned NPC, or null. */
    public Location locationOf(Bot bot) {
        NPC npc = npc(bot);
        if (npc == null) {
            return null;
        }
        return npc.isSpawned() && npc.getEntity() != null ? npc.getEntity().getLocation() : npc.getStoredLocation();
    }

    /** Returns the leader's army, creating an empty one on first use. */
    public Army getOrCreateArmy(UUID leader) {
        return registry.armyForLeader(leader, parseMode(settings.defaultMode));
    }

    /**
     * Spawns NULL units of one rank next to the leader.
     *
     * @throws IllegalArgumentException for invalid counts, unsupported ranks or a full army
     */
    public List<Bot> spawn(Player leader, NullRank rank, int count) {
        if (rank == NullRank.APEX) {
            throw new IllegalArgumentException("APEX cannot be spawned; it is reached only by promotion.");
        }
        if (count < 1 || count > 20) {
            throw new IllegalArgumentException("Spawn count must be between 1 and 20.");
        }
        Army army = getOrCreateArmy(leader.getUniqueId());
        if (army.size() + count > settings.maxArmySize) {
            throw new IllegalArgumentException("Army limit reached: " + army.size() + "/" + settings.maxArmySize);
        }
        List<Bot> created = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                int index = army.size();
                Location spot = ringPosition(leader.getLocation(), index, count, settings.followDistance);
                String username = names.generateUnique(rank, registry.takenUsernames());
                boolean leaderProfile = settings.leaderProfileEnabled && index == 0;
                NPC npc = npcFactory.create(username, rank, leaderProfile, spot);
                Bot bot = registry.addBot(army, UUID.randomUUID(), npc.getId(), rank, username, parseMode(army.mode().name()));
                bot.setLeaderProfile(leaderProfile);
                created.add(bot);
            }
        } catch (RuntimeException ex) {
            // All-or-nothing: no NPC from a failed spawn call may remain orphaned in the world.
            for (Bot bot : created) {
                NPC npc = npc(bot);
                if (npc != null) {
                    npc.destroy();
                }
                registry.removeBot(bot);
            }
            throw ex;
        }
        created.forEach(bot -> botSpawnedHooks.forEach(h -> h.accept(bot)));
        return created;
    }

    /**
     * Changes the army-wide mode and applies it to every unit. Idle and regrouping units switch at once,
     * units in combat resume the new mode afterwards, and building units use it when construction ends.
     * PASSIVE units stop navigating immediately.
     */
    public void setMode(Army army, BotState mode) {
        if (mode != BotState.FOLLOW && mode != BotState.GUARD && mode != BotState.PASSIVE) {
            throw new IllegalArgumentException("Unsupported army mode: " + mode);
        }
        army.setMode(mode);
        if (mode == BotState.GUARD) {
            Player leader = Bukkit.getPlayer(army.leader());
            if (leader != null) {
                army.setGuardPoint(leader.getLocation());
            }
        }
        for (Bot bot : army.bots()) {
            // A mode change cancels any path the unit has, whatever its previous owner was.
            navigator.release(bot.id(), npc(bot));
            bot.setMode(mode);
        }
    }

    /** Releases targets and sends every living unit back to the leader. */
    public void regroup(Army army) {
        army.setTarget(null);
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.COMBAT) {
                bot.redirectAfterCombat(BotState.REGROUP);
            } else if (bot.state() != BotState.REGROUP && bot.state().isActive()) {
                bot.transitionTo(BotState.REGROUP);
            }
        }
        regroupHooks.forEach(h -> h.accept(army));
    }

    /**
     * Promotes one unit to the next rank. Validation, name generation and equipment
     * are performed before any field changes.
     */
    public String promote(Bot bot, NullRank target) {
        NPC npc = npc(bot);
        if (npc == null) {
            throw new IllegalStateException("The NPC of " + bot.username() + " no longer exists.");
        }
        return promotion.promote(bot, npc, target, bot.leaderProfile(), registry.takenUsernames());
    }

    /** Removes every NPC and record of the army, dropping no items. Returns the number of units removed. */
    public int destroyArmy(Army army) {
        List<Bot> bots = new ArrayList<>(army.bots());
        for (Bot bot : bots) {
            NPC npc = npc(bot);
            navigator.release(bot.id(), npc);
            if (npc != null) {
                npc.destroy();
            }
            bot.markDead();
            botRemovedHooks.forEach(h -> h.accept(bot));
        }
        registry.removeArmy(army);
        armyRemovedHooks.forEach(h -> h.accept(army));
        return bots.size();
    }

    /** Removes a single bot after its NPC died. */
    public void removeDeadBot(Bot bot) {
        navigator.release(bot.id(), npc(bot));
        bot.markDead();
        botRemovedHooks.forEach(h -> h.accept(bot));
        registry.removeBot(bot);
    }

    /**
     * Movement owner for FOLLOW, GUARD and REGROUP units. Called every {@link #MOVEMENT_TICK_INTERVAL} ticks.
     * COMBAT and BUILD navigation belongs to their own controllers and is not touched here. PASSIVE units and units
     * whose leader is offline hold position: their movement path is released.
     */
    public void tickMovement() {
        for (Army army : registry.armies()) {
            Player leader = Bukkit.getPlayer(army.leader());
            if (leader == null || !leader.isOnline()) {
                for (Bot bot : army.bots()) {
                    navigator.releaseOwnedBy(bot.id(), npc(bot), MovementPolicy.Owner.MOVEMENT);
                }
                continue;
            }
            int count = Math.max(1, army.size());
            for (Bot bot : army.bots()) {
                if (MovementPolicy.ownerOf(bot.state()) == MovementPolicy.Owner.MOVEMENT) {
                    moveBot(army, bot, leader, indexOf(army, bot), count);
                } else {
                    navigator.releaseOwnedBy(bot.id(), npc(bot), MovementPolicy.Owner.MOVEMENT);
                }
            }
        }
    }

    /**
     * One movement pass for a unit. The unit is driven toward its ring spot around the anchor. A REGROUP unit that
     * arrives returns to its configured mode. There is no teleport in this path.
     */
    private void moveBot(Army army, Bot bot, Player leader, int index, int count) {
        NPC npc = npc(bot);
        if (npc == null) {
            // The NPC was removed outside the plugin: drop the unit's movement state so nothing leaks.
            navigator.release(bot.id(), null);
            return;
        }
        boolean regroup = bot.state() == BotState.REGROUP;
        boolean guard = !regroup && bot.state() == BotState.GUARD;
        Location anchor;
        double radius;
        if (guard) {
            Location guardAnchor = usableGuardPoint(army);
            // An invalid or unloaded guard point falls back to the leader, so the units still follow a known position.
            anchor = guardAnchor != null ? guardAnchor : leader.getLocation();
            radius = Math.min(GUARD_SPACING, settings.guardRadius * 0.5);
        } else {
            anchor = leader.getLocation();
            radius = settings.followDistance;
        }
        double arrival = regroup ? REGROUP_ARRIVAL : FOLLOW_ARRIVAL;
        // A retry keeps the unit on its own ring slot and widens the ring. Moving onto a neighbour's slot would stack
        // two units on one spot once the neighbour arrived there.
        IntFunction<Location> goal = attempt -> ringPosition(anchor, index, count,
                PathSegments.retryRadius(radius, attempt));
        UnitNavigator.Outcome outcome = navigator.drive(bot, npc, MovementPolicy.Owner.MOVEMENT, goal, arrival,
                MOVEMENT_TICK_INTERVAL);
        if (regroup && outcome == UnitNavigator.Outcome.ARRIVED) {
            bot.transitionTo(bot.mode());
        }
    }

    /** The army's guard point when it is in a loaded world, otherwise null. */
    public Location usableGuardPoint(Army army) {
        Location guard = army.guardPoint();
        if (guard == null || guard.getWorld() == null) {
            return null;
        }
        return guard.getWorld().isChunkLoaded(guard.getBlockX() >> 4, guard.getBlockZ() >> 4) ? guard : null;
    }

    /** Releases every unit's navigation. Called on plugin shutdown before tasks are cancelled. */
    public void releaseAllNavigation() {
        for (Army army : registry.armies()) {
            for (Bot bot : army.bots()) {
                navigator.release(bot.id(), npc(bot));
            }
        }
    }

    private int indexOf(Army army, Bot bot) {
        int i = 0;
        for (Bot other : army.bots()) {
            if (other.id().equals(bot.id())) {
                return i;
            }
            i++;
        }
        return 0;
    }

    /** Evenly spaced ring positions around an anchor. */
    public static Location ringPosition(Location anchor, int index, int count, double radius) {
        double angle = 2 * Math.PI * index / Math.max(1, count);
        World world = anchor.getWorld();
        return new Location(world, anchor.getX() + Math.cos(angle) * radius, anchor.getY(),
                anchor.getZ() + Math.sin(angle) * radius, anchor.getYaw(), 0f);
    }

    /** True when the entity is a NULL unit, of any army. */
    public boolean isNullEntity(Entity entity) {
        return botOfEntity(entity).isPresent();
    }

    private static BotState parseMode(String raw) {
        return switch (raw.toUpperCase(java.util.Locale.ROOT)) {
            case "GUARD" -> BotState.GUARD;
            case "PASSIVE" -> BotState.PASSIVE;
            default -> BotState.FOLLOW;
        };
    }
}
