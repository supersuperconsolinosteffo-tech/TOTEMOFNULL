package io.github.totemofnull.core;

import io.github.totemofnull.npc.NullRank;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Transitions of the separated configured mode, activity and combat target. No Bukkit types. */
class BotModelTest {

    private static Bot bot(BotState mode) {
        return new Bot(UUID.randomUUID(), UUID.randomUUID(), 1, NullRank.SOLDIER, "abcdefghijkl", mode);
    }

    @Test
    void idleUnitSwitchesModeAtOnce() {
        Bot bot = bot(BotState.FOLLOW);
        assertTrue(bot.setMode(BotState.GUARD));
        assertEquals(BotState.GUARD, bot.mode());
        assertEquals(BotState.GUARD, bot.state());
    }

    @Test
    void combatDoesNotOverwriteConfiguredMode() {
        Bot bot = bot(BotState.GUARD);
        assertTrue(bot.transitionTo(BotState.COMBAT));
        assertEquals(BotState.GUARD, bot.mode(), "entering combat keeps the configured mode");
        assertTrue(bot.returnFromCombat());
        assertEquals(BotState.GUARD, bot.state(), "combat ends in the configured mode");
    }

    @Test
    void modeChangeDuringCombatAppliesAfterCombat() {
        Bot bot = bot(BotState.FOLLOW);
        assertTrue(bot.transitionTo(BotState.COMBAT));
        assertTrue(bot.setMode(BotState.PASSIVE));
        assertEquals(BotState.COMBAT, bot.state(), "the active fight is not interrupted by a mode change");
        assertTrue(bot.returnFromCombat());
        assertEquals(BotState.PASSIVE, bot.state());
    }

    @Test
    void regroupResumesAfterCombat() {
        Bot bot = bot(BotState.FOLLOW);
        assertTrue(bot.transitionTo(BotState.REGROUP));
        assertTrue(bot.transitionTo(BotState.COMBAT), "a regrouping unit may fight");
        assertTrue(bot.returnFromCombat());
        assertEquals(BotState.REGROUP, bot.state(), "combat does not cancel the regroup");
    }

    @Test
    void regroupEndsInTheConfiguredModeNotAlwaysFollow() {
        Bot bot = bot(BotState.GUARD);
        assertTrue(bot.transitionTo(BotState.REGROUP));
        assertTrue(bot.transitionTo(bot.mode()));
        assertEquals(BotState.GUARD, bot.state());
    }

    @Test
    void modeChangeCancelsRegroup() {
        Bot bot = bot(BotState.FOLLOW);
        assertTrue(bot.transitionTo(BotState.REGROUP));
        assertTrue(bot.setMode(BotState.GUARD));
        assertEquals(BotState.GUARD, bot.state());
    }

    @Test
    void regroupDuringCombatIsRestoredAfterCombat() {
        Bot bot = bot(BotState.FOLLOW);
        assertTrue(bot.transitionTo(BotState.COMBAT));
        assertTrue(bot.redirectAfterCombat(BotState.REGROUP));
        assertTrue(bot.returnFromCombat());
        assertEquals(BotState.REGROUP, bot.state());
    }

    @Test
    void buildingUnitKeepsConstructionThroughModeChange() {
        Bot bot = bot(BotState.FOLLOW);
        assertTrue(bot.transitionTo(BotState.BUILD));
        assertTrue(bot.setMode(BotState.PASSIVE));
        assertEquals(BotState.BUILD, bot.state());
        assertEquals(BotState.PASSIVE, bot.mode());
        assertTrue(bot.transitionTo(BotState.COMBAT));
        assertFalse(bot.redirectAfterCombat(BotState.REGROUP), "a stored build cannot be replaced");
        assertTrue(bot.returnFromCombat());
        assertEquals(BotState.BUILD, bot.state());
    }

    @Test
    void modeTransitionMustMatchConfiguredMode() {
        Bot bot = bot(BotState.FOLLOW);
        assertFalse(bot.transitionTo(BotState.GUARD), "mode changes go through setMode");
        assertEquals(BotState.FOLLOW, bot.state());
    }

    @Test
    void invalidModeIsRejected() {
        Bot bot = bot(BotState.FOLLOW);
        assertFalse(bot.setMode(BotState.COMBAT));
        assertFalse(bot.setMode(BotState.REGROUP));
        assertEquals(BotState.FOLLOW, bot.mode());
        assertThrows(IllegalArgumentException.class,
                () -> new Bot(UUID.randomUUID(), UUID.randomUUID(), 1, NullRank.SOLDIER, "abcdefghijkl", BotState.COMBAT, BotState.COMBAT));
    }

    @Test
    void deadUnitsIgnoreModeAndCombatTargetIsCleared() {
        Bot bot = bot(BotState.FOLLOW);
        bot.setCombatTarget(UUID.randomUUID());
        assertTrue(bot.transitionTo(BotState.COMBAT));
        bot.markDead();
        assertNull(bot.combatTarget());
        assertFalse(bot.setMode(BotState.GUARD));
        assertEquals(BotState.DEAD, bot.state());
    }

    @Test
    void passiveUnitMayDefendItselfButKeepsItsMode() {
        Bot bot = bot(BotState.PASSIVE);
        assertTrue(bot.transitionTo(BotState.COMBAT), "self-defense is allowed in PASSIVE");
        assertEquals(BotState.PASSIVE, bot.mode());
    }

    @Test
    void returnFromCombatWithoutStoredActivityUsesMode() {
        Bot bot = bot(BotState.PASSIVE);
        assertTrue(bot.transitionTo(BotState.COMBAT));
        assertTrue(bot.returnFromCombat());
        assertEquals(BotState.PASSIVE, bot.state());
    }

    @Test
    void defenseFlagEndsWithCombat() {
        Bot bot = bot(BotState.PASSIVE);
        assertTrue(bot.transitionTo(BotState.COMBAT));
        bot.setDefending(true);
        assertTrue(bot.returnFromCombat());
        assertFalse(bot.isDefending(), "a finished self-defense must not leave a defender flag behind");
        assertEquals(BotState.PASSIVE, bot.state());
    }
}
