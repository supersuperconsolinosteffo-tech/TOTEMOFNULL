package io.github.totemofnull.core;

import java.util.EnumSet;
import java.util.Set;

/**
 * Individual bot states with validated transitions. FOLLOW, GUARD and PASSIVE are the configured
 * modes; COMBAT, BUILD, BUILD_PAUSED and REGROUP are temporary activities; DEAD is terminal.
 * Combat always takes priority over construction and regrouping, and construction is never active
 * at the same time as combat for the same bot.
 */
public enum BotState {
    FOLLOW,
    GUARD,
    PASSIVE,
    COMBAT,
    BUILD,
    BUILD_PAUSED,
    REGROUP,
    DEAD;

    private static final Set<BotState> ACTIVE_STATES =
            EnumSet.of(FOLLOW, GUARD, PASSIVE, COMBAT, BUILD, BUILD_PAUSED, REGROUP);

    public boolean isActive() {
        return ACTIVE_STATES.contains(this);
    }

    /** Returns true when a transition from this state to {@code target} is allowed. */
    public boolean canTransitionTo(BotState target) {
        if (this == target) {
            return false;
        }
        if (this == DEAD) {
            return false;
        }
        if (target == DEAD) {
            return true;
        }
        return switch (this) {
            case FOLLOW -> target == COMBAT || target == GUARD || target == PASSIVE
                    || target == BUILD || target == REGROUP;
            case GUARD -> target == COMBAT || target == FOLLOW || target == PASSIVE
                    || target == REGROUP || target == BUILD;
            case PASSIVE -> target == FOLLOW || target == GUARD || target == REGROUP || target == BUILD
                    || target == COMBAT;
            case COMBAT -> target == FOLLOW || target == GUARD || target == BUILD
                    || target == REGROUP || target == PASSIVE;
            case BUILD -> target == BUILD_PAUSED || target == COMBAT || target == REGROUP
                    || target == FOLLOW || target == GUARD || target == PASSIVE;
            case BUILD_PAUSED -> target == BUILD || target == COMBAT || target == REGROUP
                    || target == FOLLOW || target == GUARD || target == PASSIVE;
            case REGROUP -> target == FOLLOW || target == GUARD || target == PASSIVE || target == COMBAT;
            case DEAD -> false;
        };
    }
}
