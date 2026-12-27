package io.github.totemofnull.sentinel;

import io.github.totemofnull.combat.CombatManager;
import io.github.totemofnull.sentinel.SentinelCompatibility.Status;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.HashSet;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Integration point with Sentinel 2.9.4 for NULL units.
 *
 * <p>Sentinel is not allowed to steer NULL units. Its own navigation (path requests, chase targets and the
 * return-to-path-point teleport) and its attacks would compete with {@code UnitNavigator} and {@code CombatManager},
 * which are the only controllers. The bridge therefore:
 * <ul>
 *   <li>attaches a {@code SentinelTrait} to every managed NPC with teleporting disabled, damage pinned to
 *       {@code CombatManager.DAMAGE} and Sentinel's armour recalculation disabled;</li>
 *   <li>vetoes, through {@link SentinelVetoListener}, every Sentinel attack, path request and chase-target
 *       change for a managed NPC, so Sentinel decides but never moves or strikes.</li>
 * </ul>
 * Combat for NULL units stays with {@code CombatManager}. The veto only applies to NPCs the bridge manages.
 */
public final class SentinelBridge {

    private final Plugin owner;
    private final Logger log;
    private final Set<Integer> managedNpcIds = new HashSet<>();
    private Status status = Status.ABSENT;
    private String detail = "";

    public SentinelBridge(Plugin owner, Logger log) {
        this.owner = owner;
        this.log = log;
    }

    /** Checks the installed Sentinel once at enable and registers the veto listener only when compatible. */
    public Status initialise() {
        Plugin sentinel = Bukkit.getPluginManager().getPlugin("Sentinel");
        String version = sentinel == null ? null : sentinel.getDescription().getVersion();
        status = SentinelCompatibility.evaluate(sentinel != null, sentinel != null && sentinel.isEnabled(), version);
        detail = SentinelCompatibility.describe(status, version);
        switch (status) {
            case ACTIVE -> {
                Bukkit.getPluginManager().registerEvents(new SentinelVetoListener(this), owner);
                log.info(detail);
            }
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
     * Configures a NULL NPC's Sentinel trait. Safe to call again (for example after a restart); returns false when
     * Sentinel is not active so the caller knows the NPC runs on TotemOfNull combat only.
     */
    public boolean attach(NPC npc) {
        if (status != Status.ACTIVE || npc == null) {
            return false;
        }
        var trait = npc.getOrAddTrait(org.mcmonkey.sentinel.SentinelTrait.class);
        trait.disableTeleporting = true;
        // Sentinel rewrites damage on both sides of a hit unless these fields are pinned (verified in Sentinel 2.9.4
        // SentinelTrait.whenAttacksAreHappeningFromMe / whenAttacksAreHappeningToMe): outgoing melee is replaced by a
        // weapon table value (1 when unarmed), and incoming hits recalculate an armour reduction that zeroes damage on
        // fully armoured NULL units. CombatManager owns damage, so the damage is pinned to its constant and Sentinel's
        // armour recalculation is disabled so vanilla armour applies once.
        trait.damage = CombatManager.DAMAGE;
        trait.armor = 0;
        managedNpcIds.add(npc.getId());
        return true;
    }

    /** Stops managing an NPC. Called when a unit is removed, dies, or its army is destroyed. */
    public void detach(int npcId) {
        managedNpcIds.remove(npcId);
    }

    /** True when Sentinel's autonomous actions for this NPC must be vetoed. */
    public boolean isManaged(NPC npc) {
        return npc != null && managedNpcIds.contains(npc.getId());
    }

    public int managedCount() {
        return managedNpcIds.size();
    }
}
