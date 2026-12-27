package io.github.totemofnull.combat;

import io.github.totemofnull.combat.TargetValidator.Candidate;
import io.github.totemofnull.combat.TargetValidator.Verdict;
import io.github.totemofnull.config.PluginSettings;
import io.github.totemofnull.construction.BuildManager;
import io.github.totemofnull.core.Army;
import io.github.totemofnull.core.ArmyManager;
import io.github.totemofnull.core.Bot;
import io.github.totemofnull.core.BotState;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.logging.Level;

/**
 * Automatic army combat. There is no attack command: targets are assigned when the
 * leader attacks, when the leader is attacked, or when a unit is attacked. All units
 * of an army attack the same target together. Construction pauses while combat is active.
 *
 * Damage model: a Netherite sword (base 8) with Sharpness V (+3.0, i.e. 0.5 * 5 + 0.5),
 * giving 11.0 per hit with a 1-second attack cooldown. Attacks are applied through
 * the Bukkit damage API with the NPC as the source, so friendly-fire listeners see them.
 */
public final class CombatManager {

    public static final double DAMAGE = 11.0;
    public static final double REACH = 2.8;
    public static final long ATTACK_COOLDOWN_TICKS = 20L;
    private static final long PROJECTILE_MAX_AGE_TICKS = 20L * 60;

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
     * Assigns {@code attacker} as the army's target if it is valid.
     *
     * @return true when the army is (now) engaged with the attacker
     */
    public boolean engage(Army army, Entity attacker, String reason) {
        if (!settings.combatEnabled || army.mode() == BotState.PASSIVE) {
            return false;
        }
        Player leader = Bukkit.getPlayer(army.leader());
        if (leader == null || !(attacker instanceof LivingEntity living) || attacker.getUniqueId().equals(leader.getUniqueId())) {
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
        if (living.getUniqueId().equals(army.target())) {
            return true;
        }
        army.setTarget(living.getUniqueId());
        if (settings.pauseOnCombat) {
            build.pauseForCombat(army);
        }
        for (Bot bot : army.bots()) {
            if (bot.transitionTo(BotState.COMBAT)) {
                bot.setCombatTarget(living.getUniqueId());
                NPC npc = armies.npc(bot);
                if (npc != null && npc.isSpawned()) {
                    npc.getNavigator().cancelNavigation();
                }
            }
        }
        plugin.getLogger().log(Level.FINE, "Army {0} engaged {1}: {2}", new Object[]{army.id(), attacker.getName(), reason});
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
                    if (verdict != Verdict.VALID || army.mode() == BotState.PASSIVE) {
                        release(army);
                    } else {
                        attackRound(army, target, now);
                    }
                }
            } else {
                releaseStaleCombatants(army);
            }
        }
        projectiles.prune(now, PROJECTILE_MAX_AGE_TICKS);
    }

    /** Clears the target and returns every combatant to its previous activity. */
    public void release(Army army) {
        boolean wasEngaged = army.target() != null;
        army.setTarget(null);
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.COMBAT) {
                NPC npc = armies.npc(bot);
                if (npc != null && npc.isSpawned()) {
                    npc.getNavigator().cancelNavigation();
                }
                bot.returnFromCombat();
            }
        }
        if (wasEngaged) {
            build.resumeAfterCombat(army);
        }
    }

    private void releaseStaleCombatants(Army army) {
        for (Bot bot : army.bots()) {
            if (bot.state() == BotState.COMBAT) {
                bot.returnFromCombat();
            }
        }
    }

    private void attackRound(Army army, LivingEntity target, long now) {
        for (Bot bot : army.bots()) {
            if (bot.state() != BotState.COMBAT) {
                continue;
            }
            NPC npc = armies.npc(bot);
            if (npc == null || !npc.isSpawned() || npc.getEntity() == null) {
                continue;
            }
            Entity self = npc.getEntity();
            if (self.getWorld() != target.getWorld()) {
                continue;
            }
            if (self.getLocation().distance(target.getLocation()) > REACH) {
                if (!npc.getNavigator().isNavigating()) {
                    npc.getNavigator().setTarget(target, false);
                }
                continue;
            }
            npc.getNavigator().cancelNavigation();
            if (now - bot.lastAttackTick() >= ATTACK_COOLDOWN_TICKS) {
                if (self instanceof LivingEntity living) {
                    living.swingMainHand();
                }
                target.damage(DAMAGE, self);
                bot.setLastAttackTick(now);
            }
        }
    }

    /**
     * Validation input for a target. A NULL unit of the same army, or of any army when inter-army hostility is off,
     * is treated as a protected NULL target. Units of other armies are valid targets when hostility is on.
     */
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
