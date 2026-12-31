package io.github.totemofnull.persistence;

import io.github.totemofnull.construction.BuildTaskQueue;
import io.github.totemofnull.core.BotState;
import io.github.totemofnull.npc.NullRank;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DataManagerTest {

    @Test
    void snapshotRoundTripsThroughYaml() throws Exception {
        UUID army = UUID.randomUUID();
        UUID bot = UUID.randomUUID();
        DataManager.StoredLocation loc = new DataManager.StoredLocation("world", 1.5, 64, -3.25, 90f);
        DataManager.BotRecord botRecord = new DataManager.BotRecord(bot, 42, NullRank.COMMANDER, "____A____",
                false, BotState.FOLLOW, loc);
        DataManager.ArmyRecord armyRecord = new DataManager.ArmyRecord(army, UUID.randomUUID(), BotState.GUARD,
                loc, List.of(botRecord));
        DataManager.BuildRecord build = new DataManager.BuildRecord(army, "castle", loc, 12,
                Map.of(0, BuildTaskQueue.Status.COMPLETED, 3, BuildTaskQueue.Status.FAILED), true, 90,
                "0123456789abcdef");
        DataManager.Snapshot original = new DataManager.Snapshot(List.of(armyRecord), List.of(build));

        String text = DataManager.toYaml(original).saveToString();
        YamlConfiguration reloaded = new YamlConfiguration();
        reloaded.loadFromString(text);
        DataManager.Snapshot restored = DataManager.fromYaml(reloaded);

        assertEquals(original.armies(), restored.armies());
        assertEquals(original.builds(), restored.builds());
    }

    @Test
    void transientStatesAreStoredAsDurableActivity() {
        assertEquals(BotState.FOLLOW, DataManager.durableState(BotState.BUILD));
        assertEquals(BotState.FOLLOW, DataManager.durableState(BotState.COMBAT));
        assertEquals(BotState.GUARD, DataManager.durableState(BotState.GUARD));
        assertEquals(BotState.PASSIVE, DataManager.durableState(BotState.PASSIVE));
    }

    @Test
    void usernamesArePersistedVerbatim() throws Exception {
        DataManager.BotRecord bot = new DataManager.BotRecord(UUID.randomUUID(), 1, NullRank.APEX, "__________",
                true, BotState.FOLLOW, null);
        DataManager.Snapshot snap = new DataManager.Snapshot(List.of(
                new DataManager.ArmyRecord(UUID.randomUUID(), UUID.randomUUID(), BotState.FOLLOW, null, List.of(bot))),
                List.of());
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString(DataManager.toYaml(snap).saveToString());
        assertEquals("__________", DataManager.fromYaml(y).armies().get(0).bots().get(0).username());
    }
}
