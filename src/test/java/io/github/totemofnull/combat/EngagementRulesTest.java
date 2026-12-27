package io.github.totemofnull.combat;

import io.github.totemofnull.core.BotState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Offensive versus defensive engagement policy, shared by every combat entry point. */
class EngagementRulesTest {

    @Test
    void directlyAttackedPassiveUnitDefendsOnlyItself() {
        assertEquals(EngagementRules.Response.DEFEND_SELF, EngagementRules.onUnitAttacked(BotState.PASSIVE));
        assertEquals(EngagementRules.Response.ASSIST_ARMY, EngagementRules.onUnitAttacked(BotState.FOLLOW));
        assertEquals(EngagementRules.Response.ASSIST_ARMY, EngagementRules.onUnitAttacked(BotState.GUARD));
        assertEquals(EngagementRules.Response.ASSIST_ARMY, EngagementRules.onUnitAttacked(BotState.REGROUP));
    }

    @Test
    void passiveArmyNeverStartsAnOffensiveEngagement() {
        assertFalse(EngagementRules.mayEngageOffensively(BotState.PASSIVE, true), "no assist for the leader's attack");
        assertFalse(EngagementRules.mayEngageOffensively(BotState.PASSIVE, false));
    }

    @Test
    void guardEngagesOnlyInsideItsArea() {
        assertTrue(EngagementRules.mayEngageOffensively(BotState.GUARD, true));
        assertFalse(EngagementRules.mayEngageOffensively(BotState.GUARD, false));
    }

    @Test
    void followAndRegroupEngageAnywhereWithinAggroRange() {
        assertTrue(EngagementRules.mayEngageOffensively(BotState.FOLLOW, false));
        assertTrue(EngagementRules.mayEngageOffensively(BotState.REGROUP, false));
    }

    @Test
    void guardRadiusBoundaryIsInclusive() {
        assertTrue(EngagementRules.insideGuardArea(12.0, 12.0));
        assertFalse(EngagementRules.insideGuardArea(12.01, 12.0));
    }

    @Test
    void guardPursuitStopsBeyondRadiusPlusMargin() {
        double radius = 12.0;
        assertTrue(EngagementRules.pursuitAllowed(BotState.GUARD, radius + EngagementRules.GUARD_PURSUIT_MARGIN, radius));
        assertFalse(EngagementRules.pursuitAllowed(BotState.GUARD, radius + EngagementRules.GUARD_PURSUIT_MARGIN + 0.1, radius),
                "a guard does not pursue indefinitely outside its area");
        assertTrue(EngagementRules.pursuitAllowed(BotState.FOLLOW, 500.0, radius), "the limit applies to guards only");
    }

    @Test
    void defenseEndsAfterTheConfiguredTicks() {
        long start = 1000L;
        assertFalse(EngagementRules.defenseExpired(start, start + EngagementRules.DEFENSE_MAX_TICKS - 1,
                EngagementRules.DEFENSE_MAX_TICKS));
        assertTrue(EngagementRules.defenseExpired(start, start + EngagementRules.DEFENSE_MAX_TICKS,
                EngagementRules.DEFENSE_MAX_TICKS));
    }
}
