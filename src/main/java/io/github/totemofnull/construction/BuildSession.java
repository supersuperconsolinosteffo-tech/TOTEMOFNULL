package io.github.totemofnull.construction;

import org.bukkit.Location;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Mutable state of one army's construction job: the shared task queue, the origin,
 * per-builder navigation bookkeeping, and counters for the final report.
 * Main-thread only.
 */
public final class BuildSession {

    private final UUID armyId;
    private final String schematic;
    private final Location origin;
    private final BuildTaskQueue queue;
    private final int totalPlanned;
    private final int skippedAir;
    private final long startedMillis;
    private boolean paused;
    private PauseReason pauseReason = PauseReason.NONE;
    private int placed;
    private int skipped;
    private int failed;
    private final Map<UUID, BuildTaskQueue.Task> current = new HashMap<>();
    private final Map<UUID, Double> lastDistance = new HashMap<>();
    private final Map<UUID, Integer> stuckTicks = new HashMap<>();
    private final Map<UUID, Integer> repaths = new HashMap<>();
    private final Map<UUID, Integer> builtBy = new HashMap<>();

    public BuildSession(UUID armyId, String schematic, Location origin, BuildTaskQueue queue,
                        int totalPlanned, int skippedAir, long startedMillis) {
        this.armyId = armyId;
        this.schematic = schematic;
        this.origin = origin;
        this.queue = queue;
        this.totalPlanned = totalPlanned;
        this.skippedAir = skippedAir;
        this.startedMillis = startedMillis;
    }

    public UUID armyId() { return armyId; }
    public String schematic() { return schematic; }
    public Location origin() { return origin; }
    public BuildTaskQueue queue() { return queue; }
    public int totalPlanned() { return totalPlanned; }
    public int skippedAir() { return skippedAir; }
    public long startedMillis() { return startedMillis; }
    public boolean paused() { return paused; }
    public PauseReason pauseReason() { return pauseReason; }

    /** Why construction is paused. Combat pauses resume automatically; manual pauses wait for a command. */
    public enum PauseReason { NONE, COMBAT, MANUAL }

    public void pause(PauseReason reason) {
        this.paused = true;
        this.pauseReason = reason;
    }

    public void resume() {
        this.paused = false;
        this.pauseReason = PauseReason.NONE;
    }
    public int placed() { return placed; }
    public int skipped() { return skipped; }
    public int failed() { return failed; }
    public Map<UUID, Integer> builtBy() { return builtBy; }

    public void recordPlaced(UUID bot) {
        placed++;
        builtBy.merge(bot, 1, Integer::sum);
    }
    public void recordSkipped() { skipped++; }
    public void recordFailed() { failed++; }

    public BuildTaskQueue.Task currentTask(UUID bot) { return current.get(bot); }
    public void setCurrentTask(UUID bot, BuildTaskQueue.Task task) {
        if (task == null) {
            current.remove(bot);
            lastDistance.remove(bot);
            stuckTicks.remove(bot);
            repaths.remove(bot);
        } else {
            current.put(bot, task);
        }
    }

    /** Progress tracking for stuck detection. Returns the number of consecutive ticks without progress. */
    public int updateProgress(UUID bot, double distance) {
        Double previous = lastDistance.get(bot);
        if (previous == null || distance < previous - 0.05) {
            lastDistance.put(bot, distance);
            stuckTicks.put(bot, 0);
            return 0;
        }
        int ticks = stuckTicks.getOrDefault(bot, 0) + 1;
        stuckTicks.put(bot, ticks);
        return ticks;
    }

    public void resetProgress(UUID bot) {
        lastDistance.remove(bot);
        stuckTicks.remove(bot);
    }

    /** Increments and returns the number of repath attempts for this bot's current task. */
    public int incrementRepaths(UUID bot) {
        return repaths.merge(bot, 1, Integer::sum);
    }

    /** Drops every in-flight claim of a removed or paused builder. Completed work is kept. */
    public void releaseBot(UUID bot) {
        BuildTaskQueue.Task task = current.remove(bot);
        if (task != null) {
            queue.releaseOwner(bot);
        }
        lastDistance.remove(bot);
        stuckTicks.remove(bot);
        repaths.remove(bot);
    }

    /** Releases every claim (combat pause). Completed blocks are preserved. */
    public void releaseAll() {
        current.clear();
        lastDistance.clear();
        stuckTicks.clear();
        repaths.clear();
        queue.releaseAllClaims();
    }
}
