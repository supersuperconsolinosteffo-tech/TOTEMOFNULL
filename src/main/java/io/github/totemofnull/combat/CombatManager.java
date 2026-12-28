package io.github.totemofnull.combat;

import io.github.totemofnull.combat.TargetValidator.Candidate;
import io.github.totemofnull.combat.TargetValidator.Verdict;
import io.github.totemofnull.config.PluginSettings;
import io.github.totemofnull.construction.BuildManager;
import io.github.totemofnull.core.Army;
import io.github.totemofnull.core.ArmyManager;
import io.github.totemofnull.core.Bot;
import io.github.totemofnull.core.BotState;
import io.github.totemofnull.core.MovementPolicy.Owner;
import io.github.totemofnull.core.UnitNavigator.Outcome;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.logging.Level;

/**
 * Automatic army combat. There is no attack command: targets are assigned when the leader attacks, when the leader
 * is attacked, or when a unit is attacked. Offensive engagement brings the whole army in; a directly attacked PASSIVE
 * unit defends only itself. All combat navigation goes through {@link io.github.totemofnull.core.UnitNavigator}
 * under the COMBAT owner.
 *
 * Damage model: a Netherite sword (base 8) with Sharpness V (+3.0, i.e. 0.5 * 5 + 0.5),
 * giving 11.0 per hit with a 1-second attack cooldown. Attacks are applied through
 * the Bukkit damage API with the NPC as the source, so friendly-fire listeners see them.
 */
public final class CombatManager {

    public static final double DAMAGE = 11.0;
    public static final double REACH = 2.8;
    public static final long ATTACK_COOLDOWN_TICKS = 20L;
    /** Ticks between combat passes (the combat task interval). */
    static final int COMBAT_TICK_INTERVAL = 5;
    private static final long PROJECTILE_MAX_AGE_TICKS = 20L * 60;

    private enum Strike { CONTINUE, DISENGAGE }

    private final Plugin plugin;
    private final PluginSettings settings;
    private final ArmyManager armies;
    private final BuildManager build;
    public final ProjectileTracker projectiles = new ProjectileTracker();

    public CombatManager(Plugin plugin, PluginSettings settings, ArmyManager armies, BuildManager build) {
        this.plugin = plugin;
        this.settings = settings;
        this.armies = armies;
        this.build = build;
    }

    /**
     * Offensive engagement: the army attacks {@code attacker} when the leader attacks it or is attacked by it.
     *
     * @return true when the army is (now) engaged with the attacker
     */
    public boolean engage(Army army, Entity attacker, String reason) {
        if (!settings.combatEnabled) {
            return false;
        }
        Player leader = Bukkit.getPlayer(army.leader());
        if (leader == null || !(attacker instanceof LivingEntity living)
                || attacker.getUniqueId().equals(leader.getUniqueId())
                || living.getWorld() != leader.getWorld()) {
            return false;
        }
        double distance = living.getLocation().distance(leader.getLocation());
        if (distance > settings.aggroRange) {
            return false;
        }
        Verdict verdict = TargetValidator.validate(candidate(army, living, leader, false), settings.disengageRange);
        if (verdict != Verdict.VALID) {
            return false;
        }
        if (!EngagementRules.mayEngageOffensively(army.mode(), insideGuardArea(army, living))) {
            return false;
        }
        if (living.getUniqueId().equals(army.target())) {
            return true;
        }
        army.setTarget(living.getUniqueId());
        if (settings.pauseOnCombat) {
            build.pauseForCombat(army);
        }
        long now = Bukkit.getCurrentTick();
        for (Bot bot : army.bots()) {
            if (bot.transitionTo(BotState.COMBAT)) {
                bot.setCombatTarget(living.getUniqueId());
                bot.setDefending(false);
                bot.setCombatStartTick(now);
                armies.navigator().release(bot.id(), armies.npc(bot));
            }
        }
        plugin.getLogger().log(Level.FINE, "Army {0} engaged {1}: {2}", new Object[]{army.id(), attacker.getName(), reason});
        return true;
    }

    /**
     * A unit was attacked. The policy depends on the unit's configured mode: a PASSIVE unit defends only itself,
     * every other mode brings the army in through {@link #engage}.
     */
    public boolean onUnitAttacked(Army army, Bot bot, Entity attacker, String reason) {
        if (EngagementRules.onUnitAttacked(bot.mode()) == EngagementRules.Response.ASSIST_ARMY) {
            return engage(army, attacker, reason);
        }
        return defendSelf(army, bot, attacker, reason);
    }

    /** Self-defense: only this unit fights its attacker, and only until the attacker or the engagement ends. */
    private boolean defendSelf(Army army, Bot bot, Entity attacker, String reason) {
        if (!settings.combatEnabled || bot.state() == BotState.DEAD) {
            return false;
        }
        if (!(attacker instanceof LivingEntity living)) {
            return false;
        }
        Player leader = Bukkit.getPlayer(army.leader());
        if (leader == null || living.getWorld() != leader.getWorld()
                || living.getUniqueId().equals(leader.getUniqueId())) {
            return false;
        }
        Verdict verdict = TargetValidator.validate(selfCandidate(army, bot, living, leader), settings.disengageRange);
        if (verdict != Verdict.VALID) {
            return false;
        }
        if (bot.state() == BotState.COMBAT) {
            return true;
        }
        if (!bot.transitionTo(BotState.COMBAT)) {
            return false;
        }
        bot.setDefending(true);
        bot.setCombatTarget(living.getUniqueId());
        bot.setCombatStartTick(Bukkit.getCurrentTick());
        plugin.getLogger().log(Level.FINE, "Unit {0} defends itself against {1}: {2}",
                new Object[]{bot.username(), attacker.getName(), reason});
        return true;
    }

    /** Called every few ticks: validates targets, drives attacks, and releases stale combat. */
    public void tick() {
        long now = Bukkit.getCurrentTick();
        for (Army army : armies.armies()) {
            Player leader = Bukkit.getPlayer(army.leader());
            if (leader == null) {
                release(army);
                continue;
            }
            if (army.target() != null) {
                Entity raw = Bukkit.getEntity(army.target());
                if (!(raw instanceof LivingEntity target)) {
                    release(army);
                } else {
                    Verdict verdict = TargetValidator.validate(candidate(army, target, leader, false), settings.disengageRange);
                    if (verdict != Verdict.VALID || army.mode() == BotState.PASSIVE || !pursuitAllowed(army, target)) {
                        release(army);
                    } else {
                        attackRound(army, target, now);
                    }
                }
            } else {
                releaseStaleCombatants(army);
            }
            defenseRound(army, leader, now);
        }
        projectiles.prune(now, PROJECTILE_MAX_AGE_TICKS);
    }

    /** Clears the army target and returns every combatant, army-wide or defensive, to its resume activity. */
    public void release(Army army) {
        boolean wasEngaged = army.target() != null;
        army.setTarget(null);
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.COMBAT) {
                disengage(bot);
            }
        }
        if (wasEngaged) {
            build.resumeAfterCombat(army);
        }
    }

    private void releaseStaleCombatants(Army army) {
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.COMBAT && !bot.isDefending()) {
                disengage(bot);
            }
        }
    }

    /** Ends one unit's combat: its path is cancelled and its resume activity is restored. */
    private void disengage(Bot bot) {
        armies.navigator().release(bot.id(), armies.npc(bot));
        bot.setDefending(false);
        bot.returnFromCombat();
    }

    private void attackRound(Army army, LivingEntity target, long now) {
        for (Bot bot : army.bots()) {
            if (bot.state() != BotState.COMBAT || bot.isDefending()) {
                continue;
            }
            if (strike(bot, target, now) == Strike.DISENGAGE) {
                disengage(bot);
            }
        }
    }

    /** Self-defense passes: a defender ends when its attacker is gone, out of range, or the engagement is too long. */
    private void defenseRound(Army army, Player leader, long now) {
        for (Bot bot : army.bots()) {
            if (bot.state() != BotState.COMBAT || !bot.isDefending()) {
                continue;
            }
            Entity raw = bot.combatTarget() == null ? null : Bukkit.getEntity(bot.combatTarget());
            if (!(raw instanceof LivingEntity target)) {
                disengage(bot);
                continue;
            }
            if (EngagementRules.defenseExpired(bot.combatStartTick(), now, EngagementRules.DEFENSE_MAX_TICKS)) {
                disengage(bot);
                continue;
            }
            Verdict verdict = TargetValidator.validate(selfCandidate(army, bot, target, leader), settings.disengageRange);
            if (verdict != Verdict.VALID) {
                disengage(bot);
                continue;
            }
            if (strike(bot, target, now) == Strike.DISENGAGE) {
                disengage(bot);
            }
        }
    }

    /**
     * One combat pass for a unit: close in through the navigator, and swing when in reach and off cooldown.
     * DISENGAGE means the unit cannot reach the target, or has no NPC left to fight with.
     */
    private Strike strike(Bot bot, LivingEntity target, long now) {
        NPC npc = armies.npc(bot);
        if (npc == null || !npc.isSpawned() || npc.getEntity() == null) {
            return Strike.DISENGAGE;
        }
        Entity self = npc.getEntity();
        if (self.getWorld() != target.getWorld()) {
            return Strike.DISENGAGE;
        }
        Outcome outcome = armies.navigator().driveEntity(bot, npc, Owner.COMBAT, target, REACH, COMBAT_TICK_INTERVAL);
        if (outcome == Outcome.FAILED) {
            return Strike.DISENGAGE;
        }
        if (outcome != Outcome.ARRIVED) {
            return Strike.CONTINUE;
        }
        if (now - bot.lastAttackTick() >= ATTACK_COOLDOWN_TICKS) {
            if (self instanceof LivingEntity living) {
                living.swingMainHand();
            }
            target.damage(DAMAGE, self);
            bot.setLastAttackTick(now);
        }
        return Strike.CONTINUE;
    }

    /** A guard may only pursue a target that stays near its area. Other modes are not limited here. */
    private boolean pursuitAllowed(Army army, LivingEntity target) {
        if (army.mode() != BotState.GUARD) {
            return true;
        }
        Location anchor = guardAnchor(army);
        if (anchor == null || anchor.getWorld() != target.getWorld()) {
            return false;
        }
        return EngagementRules.pursuitAllowed(BotState.GUARD, target.getLocation().distance(anchor), settings.guardRadius);
    }

    /** True when the target is inside the guard area, or when the army is not guarding. */
    private boolean insideGuardArea(Army army, Entity target) {
        if (army.mode() != BotState.GUARD) {
            return true;
        }
        Location anchor = guardAnchor(army);
        if (anchor == null || anchor.getWorld() != target.getWorld()) {
            return false;
        }
        return EngagementRules.insideGuardArea(target.getLocation().distance(anchor), settings.guardRadius);
    }

    /** The guard point, or the leader's position when the guard point is missing or unloaded. */
    private Location guardAnchor(Army army) {
        Location guard = armies.usableGuardPoint(army);
        if (guard != null) {
            return guard;
        }
        Player leader = Bukkit.getPlayer(army.leader());
        return leader == null ? null : leader.getLocation();
    }

    /**
     * Validation input for a target. A NULL unit of the same army, or of any army when inter-army hostility is off,
     * is treated as a protected NULL target. Units of other armies are valid targets when hostility is on.
     */
    /**
     * Candidate for self-defense. The range rule is measured from the defending unit, not from the leader: a PASSIVE
     * unit that is attacked defends itself wherever it stands, while army engagement stays leashed to the leader.
     * A unit without a usable position is never a valid self-defense candidate.
     */
    private Candidate selfCandidate(Army army, Bot bot, LivingEntity target, Player leader) {
        Location at = armies.locationOf(bot);
        boolean sameWorld = at != null && target.getWorld() == at.getWorld();
        return new Candidate(
                target.isValid() && !target.isDead(),
                sameWorld,
                target.getUniqueId().equals(leader.getUniqueId()),
                isProtectedNullTarget(army, target),
                false,
                sameWorld ? target.getLocation().distance(at) : Double.MAX_VALUE);
    }

    private Candidate candidate(Army army, LivingEntity target, Player leader, boolean self) {
        return new Candidate(
                target.isValid() && !target.isDead(),
                target.getWorld() == leader.getWorld(),
                target.getUniqueId().equals(leader.getUniqueId()),
                isProtectedNullTarget(army, target),
                self,
                target.getWorld() == leader.getWorld() ? target.getLocation().distance(leader.getLocation()) : Double.MAX_VALUE);
    }

    /**
     * True when this army must not attack the entity. Its own units and its own leader are always protected. Units
     * and leaders of other armies are protected only when inter-army hostility is disabled.
     */
    private boolean isProtectedNullTarget(Army army, Entity target) {
        var unit = armies.botOfEntity(target);
        if (unit.isPresent()) {
            return unit.get().armyId().equals(army.id()) || !settings.interArmyHostility;
        }
        var leaderArmy = armies.armyOfLeader(target.getUniqueId());
        if (leaderArmy.isPresent()) {
            return leaderArmy.get().id().equals(army.id()) || !settings.interArmyHostility;
        }
        return false;
    }
}
