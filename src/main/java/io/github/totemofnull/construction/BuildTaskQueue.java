package io.github.totemofnull.construction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Thread-safe shared work queue for construction tasks. Claims are atomic:
 * a task has at most one owner at a time. Tasks whose owner dies return to
 * PENDING. Pure Java, with no Bukkit dependency, so it is directly testable.
 */
public final class BuildTaskQueue {

    public enum Status { PENDING, CLAIMED, IN_PROGRESS, COMPLETED, FAILED }

    /** A single block placement. Coordinates are absolute world-space ints. */
    public static final class Task {
        private int index;
        private final int x;
        private final int y;
        private final int z;
        private final String blockData;
        private Status status = Status.PENDING;
        private UUID owner;
        private int retries;

        Task(int index, int x, int y, int z, String blockData) {
            this.index = index;
            this.x = x;
            this.y = y;
            this.z = z;
            this.blockData = blockData;
        }

        public int index() { return index; }
        public int x() { return x; }
        public int y() { return y; }
        public int z() { return z; }
        public String blockData() { return blockData; }
        public synchronized Status status() { return status; }
        public synchronized UUID owner() { return owner; }
        public synchronized int retries() { return retries; }
    }

    private final List<Task> tasks = new ArrayList<>();
    private final int retryLimit;

    /**
     * @param retryLimit how many times a failed task may be re-queued before becoming FAILED
     */
    public BuildTaskQueue(int retryLimit) {
        if (retryLimit < 0) {
            throw new IllegalArgumentException("retryLimit must be >= 0");
        }
        this.retryLimit = retryLimit;
    }

    /** Adds a task. Tasks are ordered by Y ascending, then X, then Z for deterministic output. */
    public synchronized void add(int x, int y, int z, String blockData) {
        tasks.add(new Task(tasks.size(), x, y, z, blockData));
    }

    /** Sorts tasks by Y ascending, then X, then Z, and reindexes them. Call once after all adds. */
    public synchronized void sortDeterministically() {
        tasks.sort(Comparator.comparingInt((Task t) -> t.y).thenComparingInt(t -> t.x).thenComparingInt(t -> t.z));
        for (int i = 0; i < tasks.size(); i++) {
            tasks.get(i).index = i;
        }
    }

    /** Atomically claims the next pending task for the bot, if any. */
    public synchronized Optional<Task> claimNext(UUID bot) {
        for (Task t : tasks) {
            if (t.status == Status.PENDING) {
                t.status = Status.CLAIMED;
                t.owner = bot;
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }

    /** Marks a claimed task as in progress. Returns false if the bot does not own it. */
    public synchronized boolean markInProgress(Task task, UUID bot) {
        if (task.status != Status.CLAIMED || !bot.equals(task.owner)) {
            return false;
        }
        task.status = Status.IN_PROGRESS;
        return true;
    }

    /** Marks a task completed. Returns false if the bot does not own it. */
    public synchronized boolean complete(Task task, UUID bot) {
        if ((task.status != Status.IN_PROGRESS && task.status != Status.CLAIMED) || !bot.equals(task.owner)) {
            return false;
        }
        task.status = Status.COMPLETED;
        task.owner = null;
        return true;
    }

    /**
     * Records a failed attempt. Re-queues the task while retries remain,
     * otherwise marks it FAILED permanently.
     */
    public synchronized boolean fail(Task task, UUID bot) {
        if (!bot.equals(task.owner)) {
            return false;
        }
        task.owner = null;
        task.retries++;
        task.status = task.retries > retryLimit ? Status.FAILED : Status.PENDING;
        return true;
    }

    /** Releases every incomplete task owned by the bot back to PENDING, e.g. on bot death. */
    public synchronized int releaseOwner(UUID bot) {
        int released = 0;
        for (Task t : tasks) {
            if (bot.equals(t.owner) && (t.status == Status.CLAIMED || t.status == Status.IN_PROGRESS)) {
                t.status = Status.PENDING;
                t.owner = null;
                released++;
            }
        }
        return released;
    }

    /** Releases all claims. Used when combat pauses the session. Completed work is untouched. */
    public synchronized int releaseAllClaims() {
        int released = 0;
        for (Task t : tasks) {
            if (t.status == Status.CLAIMED || t.status == Status.IN_PROGRESS) {
                t.status = Status.PENDING;
                t.owner = null;
                released++;
            }
        }
        return released;
    }

    /** Durable progress only: COMPLETED and FAILED tasks by index. Claims are never persisted. */
    public synchronized Map<Integer, Status> snapshotProgress() {
        Map<Integer, Status> progress = new TreeMap<>();
        for (Task t : tasks) {
            if (t.status == Status.COMPLETED || t.status == Status.FAILED) {
                progress.put(t.index, t.status);
            }
        }
        return progress;
    }

    /** Restores durable progress recorded by {@link #snapshotProgress()}. Must be called before any claim. */
    public synchronized void restoreProgress(Map<Integer, Status> progress) {
        for (Task t : tasks) {
            Status s = progress.get(t.index);
            if (s == Status.COMPLETED || s == Status.FAILED) {
                t.status = s;
                t.owner = null;
            }
        }
    }

    public synchronized int count(Status status) {
        int n = 0;
        for (Task t : tasks) {
            if (t.status == status) {
                n++;
            }
        }
        return n;
    }

    public synchronized int size() {
        return tasks.size();
    }

    public synchronized boolean isFinished() {
        for (Task t : tasks) {
            if (t.status == Status.PENDING || t.status == Status.CLAIMED || t.status == Status.IN_PROGRESS) {
                return false;
            }
        }
        return true;
    }
}
