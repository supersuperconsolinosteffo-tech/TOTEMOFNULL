package io.github.totemofnull.construction;

import org.bukkit.Location;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Mutable state of one army's construction job: the shared task queue, the origin, per-builder navigation
 * bookkeeping, standing-site reservations, the placement log and counters for the report. Main-thread only.
 */
public final class BuildSession {

    /** Why construction is paused. Combat pauses resume automatically; manual pauses wait for a command. */
    public enum PauseReason { NONE, COMBAT, MANUAL }

    /**
     * One block placed by an NPC, after the world was checked.
     *
     * @param distance the distance from the builder's feet to the block centre at placement time
     */
    public record Placement(int taskIndex, UUID bot, int x, int y, int z, long tick, double distance) {
    }

    private final UUID armyId;
    private final String schematic;
    private final int rotationDegrees;
    private String fingerprint = "";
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
    private int verifiedExisting;
    private final Map<UUID, BuildTaskQueue.Task> current = new HashMap<>();
    private final Map<UUID, int[]> sites = new HashMap<>();
    private final Map<UUID, Double> lastDistance = new HashMap<>();
    private final Map<UUID, Integer> stuckTicks = new HashMap<>();
    private final Map<UUID, Integer> repaths = new HashMap<>();
    private final Map<UUID, Integer> idleChecks = new HashMap<>();
    private String lastFault = "none";
    private String lastFailure = "none";
    private final Map<UUID, String> steps = new HashMap<>();
    private final Map<UUID, java.util.Set<String>> rejectedSites = new HashMap<>();
    private final Map<UUID, Integer> builtBy = new HashMap<>();
    private final List<Placement> placements = new ArrayList<>();

    public BuildSession(UUID armyId, String schematic, int rotationDegrees, Location origin, BuildTaskQueue queue,
                        int totalPlanned, int skippedAir, long startedMillis) {
        this.armyId = armyId;
        this.schematic = schematic;
        this.rotationDegrees = rotationDegrees;
        this.origin = origin;
        this.queue = queue;
        this.totalPlanned = totalPlanned;
        this.skippedAir = skippedAir;
        this.startedMillis = startedMillis;
    }

    public UUID armyId() { return armyId; }
    public String schematic() { return schematic; }
    public int rotationDegrees() { return rotationDegrees; }
    /** The fingerprint of the plan this session was started from. Persisted to detect a changed schematic. */
    public String fingerprint() { return fingerprint; }
    public void setFingerprint(String fingerprint) { this.fingerprint = fingerprint; }
    public Location origin() { return origin; }
    public BuildTaskQueue queue() { return queue; }
    public int totalPlanned() { return totalPlanned; }
    public int skippedAir() { return skippedAir; }
    public long startedMillis() { return startedMillis; }
    public boolean paused() { return paused; }
    public PauseReason pauseReason() { return pauseReason; }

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
    public int verifiedExisting() { return verifiedExisting; }
    public Map<UUID, Integer> builtBy() { return builtBy; }
    public List<Placement> placements() { return List.copyOf(placements); }

    /** Number of builders that currently hold a task. */
    public int activeBuilders() { return current.size(); }

    /** Records a block placed by an NPC after the world check succeeded. */
    public void recordPlacement(BuildTaskQueue.Task task, UUID bot, long tick, double distance) {
        placed++;
        builtBy.merge(bot, 1, Integer::sum);
        placements.add(new Placement(task.index(), bot, task.x(), task.y(), task.z(), tick, distance));
    }

    /** Records a target that already held the exact planned state (restored work). Not counted as placed. */
    public void recordVerifiedExisting() { verifiedExisting++; }

    public void recordSkipped() { skipped++; }
    public void recordFailed() { failed++; }

    public BuildTaskQueue.Task currentTask(UUID bot) { return current.get(bot); }

    public void setCurrentTask(UUID bot, BuildTaskQueue.Task task) {
        if (task == null) {
            current.remove(bot);
            sites.remove(bot);
            lastDistance.remove(bot);
            stuckTicks.remove(bot);
            repaths.remove(bot);
            idleChecks.remove(bot);
            rejectedSites.remove(bot);
        } else {
            current.put(bot, task);
        }
    }

    /** The standing position chosen for the bot's current task, as {x, feetY, z} block coordinates, or null. */
    public int[] site(UUID bot) { return sites.get(bot); }

    /** Stores the bot's standing site. A null site releases the reservation instead of storing a null entry. */
    /** Remembers a standing site that failed for this bot's current task, so the next search picks another. */
    public void rejectSite(UUID bot, int[] site) {
        if (site != null) {
            rejectedSites.computeIfAbsent(bot, k -> new java.util.HashSet<>())
                    .add(site[0] + "," + site[1] + "," + site[2]);
        }
    }

    public boolean siteRejected(UUID bot, int x, int y, int z) {
        java.util.Set<String> set = rejectedSites.get(bot);
        return set != null && set.contains(x + "," + y + "," + z);
    }

    public void setSite(UUID bot, int[] site) {
        if (site == null) {
            sites.remove(bot);
        } else {
            sites.put(bot, site);
        }
    }

    /** True when another builder has reserved this standing position. */
    public boolean siteTakenByOther(int x, int y, int z, UUID bot) {
        for (Map.Entry<UUID, int[]> e : sites.entrySet()) {
            int[] s = e.getValue();
            if (s != null && !e.getKey().equals(bot) && s[0] == x && s[1] == y && s[2] == z) {
                return true;
            }
        }
        return false;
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

    /** Drops the claim and reservations of a removed, dead or paused builder. Completed work is kept. */
    public void releaseBot(UUID bot) {
        BuildTaskQueue.Task task = current.remove(bot);
        if (task != null) {
            queue.releaseOwner(bot);
        }
        sites.remove(bot);
        lastDistance.remove(bot);
        stuckTicks.remove(bot);
        repaths.remove(bot);
        idleChecks.remove(bot);
    }

    /** Records the most recent unexpected builder error, for the status and the diagnostics. */
    public void recordFault(String fault) { lastFault = fault; }

    public String lastFault() { return lastFault; }

    /** Records the reason of the most recent failed attempt, with the block and the world state. */
    public void recordFailure(String reason) { lastFailure = reason; }

    public String lastFailure() { return lastFailure; }

    /** Records the last decision a builder took in its check, so a stall shows which path held it. */
    public void noteStep(UUID bot, String step) { steps.put(bot, step); }

    public String lastStep(UUID bot) { return steps.getOrDefault(bot, "none"); }

    /** Counts one builder check for the bot's current task without a placement. Returns the new count. */
    public int touchIdle(UUID bot) {
        return idleChecks.merge(bot, 1, Integer::sum);
    }

    public void clearIdle(UUID bot) {
        idleChecks.remove(bot);
    }

    /** Releases every claim (combat or manual pause). Completed blocks are preserved. */
    public void releaseAll() {
        idleChecks.clear();
        current.clear();
        sites.clear();
        lastDistance.clear();
        stuckTicks.clear();
        repaths.clear();
        queue.releaseAllClaims();
    }
}
