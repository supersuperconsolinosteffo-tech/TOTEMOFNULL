package io.github.totemofnull.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BotStateTest {

    @Test
    void combatPreemptsBuild() {
        assertTrue(BotState.BUILD.canTransitionTo(BotState.BUILD_PAUSED));
        assertTrue(BotState.BUILD.canTransitionTo(BotState.COMBAT));
        assertTrue(BotState.BUILD_PAUSED.canTransitionTo(BotState.COMBAT));
    }

    @Test
    void combatReturnsToActivity() {
        assertTrue(BotState.COMBAT.canTransitionTo(BotState.FOLLOW));
        assertTrue(BotState.COMBAT.canTransitionTo(BotState.GUARD));
        assertTrue(BotState.COMBAT.canTransitionTo(BotState.BUILD));
    }

    @Test
    void anyActiveStateCanDie() {
        for (BotState s : BotState.values()) {
            if (s != BotState.DEAD) {
                assertTrue(s.canTransitionTo(BotState.DEAD), s.name());
            }
        }
        assertFalse(BotState.DEAD.canTransitionTo(BotState.FOLLOW));
    }

    @Test
    void selfTransitionsAreRejected() {
        assertFalse(BotState.FOLLOW.canTransitionTo(BotState.FOLLOW));
    }

    @Test
    void deadIsNotActive() {
        assertFalse(BotState.DEAD.isActive());
        assertTrue(BotState.COMBAT.isActive());
    }
}
