package io.github.totemofnull.combat;

import io.github.totemofnull.core.BotState;

/**
 * Pure combat policy shared by every entry point (leader attacks, leader attacked, unit attacked, and Sentinel
 * when it is integrated). Offensive engagement and defensive engagement are separate decisions.
 */
public final class EngagementRules {

    /** How a unit answers a direct attack on itself. */
    public enum Response { ASSIST_ARMY, DEFEND_SELF }

    /** Extra distance a guard may chase beyond its radius before it must give up the target. */
    public static final double GUARD_PURSUIT_MARGIN = 4.0;
    /** A self-defense engagement ends after this many ticks, whatever happens to the attacker (20 seconds). */
    public static final long DEFENSE_MAX_TICKS = 20L * 20;

    private EngagementRules() {
    }

    /** A directly attacked PASSIVE unit defends only itself; every other mode assists the army. */
    public static Response onUnitAttacked(BotState unitMode) {
        return unitMode == BotState.PASSIVE ? Response.DEFEND_SELF : Response.ASSIST_ARMY;
    }

    /**
     * Whether the army may begin an offensive engagement. PASSIVE never starts or joins one; GUARD only inside its area.
     */
    public static boolean mayEngageOffensively(BotState armyMode, boolean insideGuardArea) {
        return switch (armyMode) {
            case PASSIVE -> false;
            case GUARD -> insideGuardArea;
            default -> true;
        };
    }

    public static boolean insideGuardArea(double distanceFromGuard, double guardRadius) {
        return distanceFromGuard <= guardRadius;
    }

    /** A guard may keep pursuing only while the target stays near its area. Other modes are not limited here. */
    public static boolean pursuitAllowed(BotState armyMode, double distanceFromGuard, double guardRadius) {
        return armyMode != BotState.GUARD || distanceFromGuard <= guardRadius + GUARD_PURSUIT_MARGIN;
    }

    public static boolean defenseExpired(long startTick, long now, long maxTicks) {
        return now - startTick >= maxTicks;
    }
}
