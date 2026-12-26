package io.github.totemofnull.combat;

/**
 * Friendly-fire rules. Any damage whose effective attacker and victim are both
 * NULL-side (the leader or a NULL unit of any army) is blocked. This covers melee,
 * projectiles, explosions attributed to a NULL source, and indirect damage.
 * Pure logic: callers resolve roles from registries and projectile ownership.
 */
public final class FriendlyFireProtection {

    /** Side of an entity in the NULL organization. */
    public enum Role { NONE, LEADER, UNIT }

    private FriendlyFireProtection() {
    }

    /** Melee or resolved-projectile damage between NULL-side entities. */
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
