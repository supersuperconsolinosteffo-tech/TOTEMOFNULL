package io.github.totemofnull.construction;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SchematicSafetyAndQueueTest {

    @TempDir
    Path dir;

    @Test
    void listsOnlySafeSchematicNames() throws Exception {
        Files.writeString(dir.resolve("castle.schem"), "x");
        Files.writeString(dir.resolve("bad name.schem"), "x");
        Files.writeString(dir.resolve("notes.txt"), "x");
        assertEquals(java.util.List.of("castle"), new SchematicLoader(dir).list());
    }

    @Test
    void rejectsPathTraversalAndUnexpectedNames() throws Exception {
        Files.writeString(dir.resolve("castle.schem"), "x");
        SchematicLoader loader = new SchematicLoader(dir);
        assertThrows(IllegalArgumentException.class, () -> loader.resolve("../secret", 1000));
        assertThrows(IllegalArgumentException.class, () -> loader.resolve("sub/castle", 1000));
        assertThrows(IllegalArgumentException.class, () -> loader.resolve("castle.schem.exe", 1000));
        assertThrows(IllegalArgumentException.class, () -> loader.resolve("", 1000));
        assertThrows(IllegalArgumentException.class, () -> loader.resolve("missing", 1000));
    }

    @Test
    void enforcesSizeLimit() throws Exception {
        Files.writeString(dir.resolve("big.schem"), "0123456789");
        assertThrows(IllegalArgumentException.class, () -> new SchematicLoader(dir).resolve("big", 4));
    }

    @Test
    void resolvesValidNameWithOrWithoutExtension() throws Exception {
        Files.writeString(dir.resolve("tower.schem"), "x");
        SchematicLoader loader = new SchematicLoader(dir);
        assertEquals(dir.toAbsolutePath().normalize().resolve("tower.schem"), loader.resolve("tower", 100));
        assertEquals(dir.toAbsolutePath().normalize().resolve("tower.schem"), loader.resolve("tower.schem", 100));
    }

    @Test
    void combatInterruptionKeepsCompletedWorkAndReleasesClaims() {
        BuildTaskQueue q = new BuildTaskQueue(3);
        for (int i = 0; i < 10; i++) {
            q.add(i, 0, 0, "minecraft:stone");
        }
        q.sortDeterministically();
        UUID bot = UUID.randomUUID();
        for (int i = 0; i < 4; i++) {
            BuildTaskQueue.Task t = q.claimNext(bot).orElseThrow();
            q.markInProgress(t, bot);
            q.complete(t, bot);
        }
        BuildTaskQueue.Task inFlight = q.claimNext(bot).orElseThrow();
        q.markInProgress(inFlight, bot);

        // Combat begins: claims are released, completed blocks are kept.
        assertEquals(1, q.releaseAllClaims());
        assertEquals(4, q.count(BuildTaskQueue.Status.COMPLETED));
        assertEquals(6, q.count(BuildTaskQueue.Status.PENDING));

        // Repeated interruptions must not duplicate or lose work.
        for (int round = 0; round < 3; round++) {
            q.releaseAllClaims();
        }
        assertEquals(4, q.count(BuildTaskQueue.Status.COMPLETED));
        assertEquals(6, q.count(BuildTaskQueue.Status.PENDING));
    }

    @Test
    void progressSnapshotRestoresExactlyTheRemainingWork() {
        BuildTaskQueue original = new BuildTaskQueue(2);
        for (int i = 0; i < 5; i++) {
            original.add(i, 0, 0, "minecraft:stone");
        }
        original.sortDeterministically();
        UUID bot = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            BuildTaskQueue.Task t = original.claimNext(bot).orElseThrow();
            original.complete(t, bot);
        }
        Map<Integer, BuildTaskQueue.Status> saved = original.snapshotProgress();

        BuildTaskQueue restored = new BuildTaskQueue(2);
        for (int i = 0; i < 5; i++) {
            restored.add(i, 0, 0, "minecraft:stone");
        }
        restored.sortDeterministically();
        restored.restoreProgress(saved);
        assertEquals(3, restored.count(BuildTaskQueue.Status.COMPLETED));
        assertEquals(2, restored.count(BuildTaskQueue.Status.PENDING));
        assertEquals(saved, restored.snapshotProgress());
    }
}
