package io.github.totemofnull.core;

import io.github.totemofnull.npc.NullRank;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ArmyRegistryTest {

    @Test
    void oneArmyPerLeader() {
        ArmyRegistry registry = new ArmyRegistry();
        UUID leader = UUID.randomUUID();
        Army first = registry.armyForLeader(leader, BotState.FOLLOW);
        Army again = registry.armyForLeader(leader, BotState.FOLLOW);
        assertSame(first, again, "the same leader must always resolve to the same army");
        assertThrows(IllegalStateException.class,
                () -> registry.register(new Army(UUID.randomUUID(), leader, BotState.FOLLOW)));
    }

    @Test
    void armiesDoNotShareBots() {
        ArmyRegistry registry = new ArmyRegistry();
        Army a = registry.armyForLeader(UUID.randomUUID(), BotState.FOLLOW);
        Army b = registry.armyForLeader(UUID.randomUUID(), BotState.FOLLOW);
        Bot bot = registry.addBot(a, UUID.randomUUID(), 7, NullRank.SOLDIER, "abcdefghijkl", BotState.FOLLOW);
        assertEquals(a.id(), registry.armyOfBot(bot).orElseThrow().id());
        assertFalse(b.bots().contains(bot));
        assertEquals(bot.id(), registry.botByNpcId(7).orElseThrow().id());
    }

    @Test
    void npcCannotBelongToTwoBots() {
        ArmyRegistry registry = new ArmyRegistry();
        Army a = registry.armyForLeader(UUID.randomUUID(), BotState.FOLLOW);
        registry.addBot(a, UUID.randomUUID(), 3, NullRank.SOLDIER, "abcdefghijkl", BotState.FOLLOW);
        assertThrows(IllegalStateException.class,
                () -> registry.addBot(a, UUID.randomUUID(), 3, NullRank.SOLDIER, "mnopqrstuvwx", BotState.FOLLOW));
    }

    @Test
    void removingArmyCleansEveryIndex() {
        ArmyRegistry registry = new ArmyRegistry();
        UUID leader = UUID.randomUUID();
        Army army = registry.armyForLeader(leader, BotState.FOLLOW);
        Bot bot = registry.addBot(army, UUID.randomUUID(), 11, NullRank.GENERAL, "_1_88_____x", BotState.FOLLOW);
        List<Bot> removed = registry.removeArmy(army);
        assertEquals(List.of(bot), removed);
        assertTrue(registry.armyOfLeader(leader).isEmpty());
        assertTrue(registry.botByNpcId(11).isEmpty());
        assertEquals(0, registry.botCount());
    }

    @Test
    void botTransitionsRestoreActivityAfterCombat() {
        Bot bot = new Bot(UUID.randomUUID(), UUID.randomUUID(), 1, NullRank.SOLDIER, "abcdefghijkl", BotState.BUILD);
        assertTrue(bot.transitionTo(BotState.COMBAT));
        assertTrue(bot.returnFromCombat());
        assertEquals(BotState.BUILD, bot.state(), "construction must resume after combat");
        assertFalse(bot.transitionTo(BotState.GUARD), "a building unit returns only to its own configured mode");
        assertTrue(bot.transitionTo(BotState.FOLLOW), "a building unit may return to its own mode");
        assertEquals(BotState.FOLLOW, bot.state());
    }

    @Test
    void deadBotsCannotLeaveDeath() {
        Bot bot = new Bot(UUID.randomUUID(), UUID.randomUUID(), 1, NullRank.SOLDIER, "abcdefghijkl", BotState.FOLLOW);
        bot.markDead();
        assertFalse(bot.transitionTo(BotState.FOLLOW));
        assertEquals(BotState.DEAD, bot.state());
    }
}
