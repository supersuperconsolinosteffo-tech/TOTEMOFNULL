package io.github.totemofnull.core;

/**
 * Decides which controller owns the navigation of a unit, from its current activity. Exactly one owner
 * exists per activity, so two controllers can never drive the same NPC at the same time.
 */
public final class MovementPolicy {

    /** The controller that may issue navigation commands for a unit. NONE means the unit holds position. */
    public enum Owner { NONE, MOVEMENT, COMBAT, BUILD }

    private MovementPolicy() {
    }

    /** FOLLOW, GUARD and REGROUP belong to movement; COMBAT and BUILD belong to their own controllers; PASSIVE holds. */
    public static Owner ownerOf(BotState state) {
        return switch (state) {
            case FOLLOW, GUARD, REGROUP -> Owner.MOVEMENT;
            case COMBAT -> Owner.COMBAT;
            case BUILD, BUILD_PAUSED -> Owner.BUILD;
            case PASSIVE, DEAD -> Owner.NONE;
        };
    }

    /** True when {@code requester} is the owner of the unit's current activity. */
    public static boolean accepts(Owner requester, BotState state) {
        return requester != Owner.NONE && ownerOf(state) == requester;
    }
}
