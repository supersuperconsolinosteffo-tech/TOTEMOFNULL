package io.github.totemofnull.construction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Shared work queue for construction tasks. Claims are atomic: a task has at most one owner at a time, and
 * a task is claimed at most once per attempt. Pure Java, with no Bukkit dependency, so it is directly testable.
 *
 * <p>Dependencies: a task whose block lies directly above another task of the same plan is ready only after that
 * task is COMPLETED. This places foundations before the blocks they support and keeps gravity blocks from being
 * placed in mid-air. Tasks above a FAILED support stay PENDING and are reported as blocked, never placed.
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
        private Task support;
        private Status status = Status.PENDING;
        private UUID owner;
        private int retries;
        private int claims;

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
        /** How many times this task was handed to a builder. A task completed once has exactly one claim. */
        public synchronized int claims() { return claims; }
        /** The task directly below this one in the same plan, or null when the block rests on the world. */
        public Task support() { return support; }
    }

    private final List<Task> tasks = new ArrayList<>();
    private final Map<Long, Task> byPosition = new HashMap<>();
    private final int retryLimit;
    /** Every task before this index is COMPLETED or FAILED, so claims start scanning here. */
    private int cursor;

    /**
     * @param retryLimit how many times a failed task may be re-queued before becoming FAILED
     */
    public BuildTaskQueue(int retryLimit) {
        if (retryLimit < 0) {
            throw new IllegalArgumentException("retryLimit must be >= 0");
        }
        this.retryLimit = retryLimit;
    }

    static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
    }

    /** Adds a task. Call {@link #sortDeterministically()} once after all adds. */
    public synchronized void add(int x, int y, int z, String blockData) {
        Task t = new Task(tasks.size(), x, y, z, blockData);
        tasks.add(t);
        byPosition.put(key(x, y, z), t);
    }

    /** Sorts tasks by Y ascending, then X, then Z, reindexes them and links each task to its support. */
    public synchronized void sortDeterministically() {
        tasks.sort(Comparator.comparingInt((Task t) -> t.y).thenComparingInt(t -> t.x).thenComparingInt(t -> t.z));
        for (int i = 0; i < tasks.size(); i++) {
            tasks.get(i).index = i;
        }
        for (Task t : tasks) {
            t.support = byPosition.get(key(t.x, t.y - 1, t.z));
        }
        cursor = 0;
    }

    /** The task planned at the position, if any. */
    public synchronized Optional<Task> taskAt(int x, int y, int z) {
        return Optional.ofNullable(byPosition.get(key(x, y, z)));
    }

    /** A copy of the task list in index order. */
    public synchronized List<Task> tasks() {
        return List.copyOf(tasks);
    }

    /** Ready means the task has no planned support, or its support is COMPLETED. */
    private static boolean ready(Task t) {
        return t.support == null || t.support.status == Status.COMPLETED;
    }

    /** Atomically claims the next pending task whose support is complete, if any. */
    public synchronized Optional<Task> claimNext(UUID bot) {
        while (cursor < tasks.size()) {
            Status s = tasks.get(cursor).status;
            if (s != Status.COMPLETED && s != Status.FAILED) {
                break;
            }
            cursor++;
        }
        for (int i = cursor; i < tasks.size(); i++) {
            Task t = tasks.get(i);
            if (t.status == Status.PENDING && ready(t)) {
                t.status = Status.CLAIMED;
                t.owner = bot;
                t.claims++;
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

    /** Marks a task completed. Returns false if the bot does not own it. Only call after a verified placement. */
    public synchronized boolean complete(Task task, UUID bot) {
        if ((task.status != Status.IN_PROGRESS && task.status != Status.CLAIMED) || !bot.equals(task.owner)) {
            return false;
        }
        task.status = Status.COMPLETED;
        task.owner = null;
        return true;
    }

    /**
     * Records a failed attempt. Re-queues the task while retries remain, otherwise marks it FAILED permanently.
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

    /** Releases all claims. Used when combat or a pause stops the session. Completed work is untouched. */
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

    /**
     * Turns a COMPLETED task back into PENDING. Used on restore when the world no longer matches the recorded result.
     */
    public synchronized boolean requeue(Task task) {
        if (task.status != Status.COMPLETED) {
            return false;
        }
        task.status = Status.PENDING;
        task.owner = null;
        return true;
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

    /** PENDING tasks whose support is not complete. They wait; they are never attempted. */
    public synchronized int blockedCount() {
        int n = 0;
        for (Task t : tasks) {
            if (t.status == Status.PENDING && !ready(t)) {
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

    /**
     * True when no task is in flight and no pending task can ever become ready. Pending work remains, so the
     * session cannot finish, and it is reported as stalled instead of spinning forever.
     */
    public synchronized boolean isStalled() {
        boolean pending = false;
        for (Task t : tasks) {
            if (t.status == Status.CLAIMED || t.status == Status.IN_PROGRESS) {
                return false;
            }
            if (t.status == Status.PENDING) {
                if (ready(t)) {
                    return false;
                }
                pending = true;
            }
        }
        return pending;
    }
}
