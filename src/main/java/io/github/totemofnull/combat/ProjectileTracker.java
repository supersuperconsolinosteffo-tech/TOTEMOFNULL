package io.github.totemofnull.combat;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Tracks which NULL unit fired each projectile, keyed by projectile UUID.
 * Entries are removed on hit or pruned by age, so the map cannot leak.
 * Not thread-safe; used only on the main thread.
 */
public final class ProjectileTracker {

    private record Entry(UUID shooterUnit, long launchTick) {
    }

    private final Map<UUID, Entry> projectiles = new HashMap<>();

    public void track(UUID projectile, UUID shooterUnit, long tick) {
        projectiles.put(projectile, new Entry(shooterUnit, tick));
    }

    public Optional<UUID> shooterOf(UUID projectile) {
        Entry e = projectiles.get(projectile);
        return e == null ? Optional.empty() : Optional.of(e.shooterUnit());
    }

    public void untrack(UUID projectile) {
        projectiles.remove(projectile);
    }

    /** Removes entries older than {@code maxAgeTicks}. Returns the number removed. */
    public int prune(long nowTick, long maxAgeTicks) {
        int removed = 0;
        Iterator<Map.Entry<UUID, Entry>> it = projectiles.entrySet().iterator();
        while (it.hasNext()) {
            if (nowTick - it.next().getValue().launchTick() > maxAgeTicks) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    public int size() {
        return projectiles.size();
    }
}
