package io.github.totemofnull.combat;

import java.util.UUID;

/**
 * Friendly-fire rules. Any damage whose effective attacker and victim are both
 * NULL-side (the leader or a NULL unit of any army) is blocked. This covers melee,
 * projectiles, explosions attributed to a NULL source, and indirect damage.
 * Pure logic: callers resolve roles from registries and projectile ownership.
 */
public final class FriendlyFireProtection {

    /** Side of an entity in the NULL organization. */
    public enum Role { NONE, LEADER, UNIT }

    /**
     * Ownership of an entity inside the NULL organization: the army it belongs to and whether it is that army's
     * leader. A {@code null} Side means the entity is not part of any NULL army.
     */
    public record Side(UUID armyId, boolean leader) {
    }

    private FriendlyFireProtection() {
    }

    /**
     * Ownership-aware rule. Ordinary entities (null side) are never friendly to NULL units. Members of the same
     * army, including their leader, never damage each other. Members of different armies damage each other only when
     * inter-army hostility is enabled.
     */
    public static boolean blocksDamage(Side attacker, Side victim, boolean interArmyHostile) {
        if (attacker == null || victim == null) {
            return false;
        }
        if (attacker.armyId().equals(victim.armyId())) {
            return true;
        }
        return !interArmyHostile;
    }

    /** Explosions follow the same ownership rule as direct damage. */
    public static boolean blocksExplosion(Side source, Side victim, boolean interArmyHostile) {
        return blocksDamage(source, victim, interArmyHostile);
    }

    /**
     * Role-only rule: assumes both entities belong to the same army. Use the {@link Side} overloads when armies may
     * differ.
     */
    public static boolean blocksDamage(Role attacker, Role victim) {
        return attacker != Role.NONE && victim != Role.NONE;
    }

    /**
     * Explosion damage: blocked when the explosion was caused by a NULL-side source
     * and the victim is NULL-side as well.
     */
    public static boolean blocksExplosion(Role explosionSource, Role victim) {
        return blocksDamage(explosionSource, victim);
    }
}
