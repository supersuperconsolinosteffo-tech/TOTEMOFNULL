package io.github.totemofnull.sentinel;

import io.github.totemofnull.sentinel.SentinelCompatibility.Status;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.mcmonkey.sentinel.SentinelTrait;

import java.util.logging.Logger;

/**
 * Sentinel 2.9.4 integration for NULL units: detection, verification and autonomous-targeting control.
 *
 * <p>Architecture decision (documented in IMPLEMENTATION_REPORT.md): Sentinel is NOT allowed to steer or
 * strike NULL units. Its {@code SentinelTrait} runs its own targeting, path requests and attacks, which compete
 * with {@code UnitNavigator} (sole navigation owner) and {@code CombatManager} (sole combat controller).
 * Sentinel's damage handling also rewrites hits on NULL units: during live testing, a trait configured with the
 * pinned damage and armour fields still zeroed cross-army hits, so the trait cannot be constrained safely here.
 * The bridge therefore never leaves a {@code SentinelTrait} on a NULL NPC. Any trait found on one (for example
 * one left by an earlier build or by a manual command) is removed when the unit is created, restored or checked.
 */
public final class SentinelBridge {

    private final Logger log;
    private Status status = Status.ABSENT;
    private String detail = "";

    public SentinelBridge(Logger log) {
        this.log = log;
    }

    /** Checks the installed Sentinel once at enable. Logs the outcome; never enables autonomous targeting. */
    public Status initialise() {
        Plugin sentinel = Bukkit.getPluginManager().getPlugin("Sentinel");
        String version = sentinel == null ? null : sentinel.getDescription().getVersion();
        status = SentinelCompatibility.evaluate(sentinel != null, sentinel != null && sentinel.isEnabled(), version);
        detail = SentinelCompatibility.describe(status, version);
        switch (status) {
            case ACTIVE -> log.info(detail + " Autonomous Sentinel targeting is disabled for NULL units.");
            case INCOMPATIBLE -> log.severe(detail);
            case ABSENT -> log.info(detail);
        }
        return status;
    }

    public Status status() {
        return status;
    }

    public String detail() {
        return detail;
    }

    /**
     * Ensures a NULL NPC carries no Sentinel trait, so Sentinel cannot target, path or strike with it. Safe to call
     * repeatedly. Returns true when a trait was removed.
     */
    public boolean disableAutonomy(NPC npc) {
        if (npc == null || !npc.hasTrait(SentinelTrait.class)) {
            return false;
        }
        npc.removeTrait(SentinelTrait.class);
        return true;
    }

    public boolean hasSentinelTrait(NPC npc) {
        return npc != null && npc.hasTrait(SentinelTrait.class);
    }
}
