package io.github.totemofnull;

import io.github.totemofnull.combat.CombatManager;
import io.github.totemofnull.commands.NullCommand;
import io.github.totemofnull.commands.NullCommandTabCompleter;
import io.github.totemofnull.config.PluginSettings;
import io.github.totemofnull.construction.BuildManager;
import io.github.totemofnull.construction.BuildPlan;
import io.github.totemofnull.construction.BuildSession;
import io.github.totemofnull.construction.BuildTaskQueue;
import io.github.totemofnull.construction.SchematicLoader;
import io.github.totemofnull.construction.SchematicParser;
import io.github.totemofnull.core.Army;
import io.github.totemofnull.core.ArmyManager;
import io.github.totemofnull.core.Bot;
import io.github.totemofnull.core.BotState;
import io.github.totemofnull.core.ChunkTicketManager;
import io.github.totemofnull.sentinel.SentinelBridge;
import io.github.totemofnull.listeners.BotDamageListener;
import io.github.totemofnull.listeners.BotDeathListener;
import io.github.totemofnull.listeners.PlayerCombatListener;
import io.github.totemofnull.listeners.PlayerQuitListener;
import io.github.totemofnull.listeners.ProjectileListener;
import io.github.totemofnull.npc.NullEquipmentManager;
import io.github.totemofnull.npc.NullNPCFactory;
import io.github.totemofnull.npc.NullRank;
import io.github.totemofnull.npc.NullSkinManager;
import io.github.totemofnull.persistence.DataManager;
import io.github.totemofnull.totem.NullTotemFactory;
import io.github.totemofnull.totem.NullTotemListener;
import io.github.totemofnull.totem.TotemIdentity;
import io.github.totemofnull.totem.VoidLinkManager;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * TotemOfNull entry point. Validates dependencies and configuration, wires the
 * services, registers listeners and commands, and restores persisted armies once
 * Citizens is available. Dependencies that are missing disable the plugin with an
 * explicit message rather than silently degrading.
 */
public final class TotemOfNullPlugin extends JavaPlugin {

    private DataManager dataManager;
    private ArmyManager armies;
    private SentinelBridge sentinel;
    private BuildManager builds;
    private CombatManager combat;
    private SchematicLoader schematics;
    private static final int RESTORE_ATTEMPTS = 40;
    private static final long RESTORE_RETRY_TICKS = 10L;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private boolean restored;
    private VoidLinkManager voidLink;
    private ChunkTicketManager tickets;
    private NullCommand commandExecutor;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        PluginSettings settings = PluginSettings.from(getConfig());
        settings.errors().forEach(e -> getLogger().warning("Configuration: " + e));

        if (!checkDependencies()) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        TotemIdentity identity = new TotemIdentity(this);
        NullSkinManager skins = new NullSkinManager(settings);
        if (!skins.isConfigured()) {
            getLogger().warning("No valid skin profile is configured. NULL units use the armour-only fallback (see the skin report).");
        }
        NullEquipmentManager equipment = new NullEquipmentManager(settings);
        sentinel = new SentinelBridge(getLogger());
        sentinel.initialise();
        NullNPCFactory npcFactory = new NullNPCFactory(equipment, skins, sentinel, getLogger());
        armies = new ArmyManager(settings, npcFactory, equipment, skins, getLogger());
        skins.report().forEach(getLogger()::info);
        builds = new BuildManager(this, settings, armies);
        combat = new CombatManager(this, settings, armies, builds);
        voidLink = new VoidLinkManager(this, settings, armies);
        NullTotemFactory totemFactory = new NullTotemFactory(identity, settings.curseOfVanishing);
        schematics = new SchematicLoader(getDataFolder().toPath().resolve("schematics"));
        dataManager = new DataManager(getDataFolder().toPath().resolve("data").resolve("armies.yml").toFile());

        tickets = new ChunkTicketManager(this, getLogger());
        armies.onBotRemoved(bot -> tickets.release(bot.id()));
        armies.onBotSpawned(bot -> {
            NPC npc = armies.npc(bot);
            if (npc != null) {
                tickets.acquire(bot.id(), currentLocation(npc));
            }
        });
        armies.onBotRemoved(builds::onBotRemoved);
        armies.onArmyRemoved(builds::onArmyRemoved);
        armies.onRegroup(army -> combat.release(army));

        getServer().getPluginManager().registerEvents(new BotDamageListener(armies), this);
        getServer().getPluginManager().registerEvents(new PlayerCombatListener(armies, combat), this);
        getServer().getPluginManager().registerEvents(new BotDeathListener(this, armies), this);
        getServer().getPluginManager().registerEvents(new ProjectileListener(armies, combat), this);
        getServer().getPluginManager().registerEvents(new PlayerQuitListener(armies, combat, builds), this);
        getServer().getPluginManager().registerEvents(new NullTotemListener(this, settings, identity, armies, voidLink), this);

        NullCommand executor = new NullCommand(this, settings, armies, combat, builds, schematics, totemFactory, voidLink,
                identity);
        commandExecutor = executor;
        var command = getCommand("null");
        if (command == null) {
            getLogger().severe("Command 'null' is missing from plugin.yml; disabling.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        command.setExecutor(executor);
        command.setTabCompleter(new NullCommandTabCompleter(armies, schematics));

        // Movement and combat run on separate short intervals; construction runs more frequently.
        tasks.add(Bukkit.getScheduler().runTaskTimer(this, armies::tickMovement, settings.formationUpdateTicks,
                settings.formationUpdateTicks));
        tasks.add(Bukkit.getScheduler().runTaskTimer(this, combat::tick, 5L, 5L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(this, this::refreshChunkTickets, 5L, 5L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(this, builds::tick, 2L, 2L));
        if (settings.persistenceEnabled) {
            long period = settings.autosaveSeconds * 20L;
            tasks.add(Bukkit.getScheduler().runTaskTimer(this, this::autosave, period, period));
        }

        // Citizens loads its saved NPCs after this plugin enables, so restoration waits until every persisted
        // NPC exists in the Citizens registry (bounded retries). Restoring earlier would drop the units.
        Bukkit.getScheduler().runTaskLater(this, () -> restoreState(0), 1L);
        getLogger().info("TotemOfNull enabled. Dependencies verified; configuration errors: " + settings.errors().size() + ".");
    }

    @Override
    public void onDisable() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        if (armies != null) {
            armies.releaseAllNavigation();
        }
        if (tickets != null) {
            tickets.releaseAll();
        }
        if (builds != null) {
            builds.shutdown();
        }
        if (armies != null && dataManager != null && restored) {
            try {
                dataManager.save(DataManager.capture(armies, builds.sessions()));
            } catch (IOException ex) {
                getLogger().severe("Failed to save NULL army data on shutdown: " + ex.getMessage());
            }
        }
        getLogger().info("TotemOfNull disabled.");
    }

    private boolean checkDependencies() {
        boolean ok = true;
        if (!isEnabledPlugin("Citizens")) {
            getLogger().severe("Citizens is required but is missing or disabled. Install Citizens (citizens-main).");
            ok = false;
        }
        return ok;
    }

    private boolean isEnabledPlugin(String name) {
        return getServer().getPluginManager().isPluginEnabled(name);
    }

    /** Captures live state on the main thread, then writes the immutable snapshot asynchronously. */
    private void autosave() {
        // Never write before restoration has finished: an empty in-memory state would overwrite the persisted armies.
        if (!restored) {
            return;
        }
        Bukkit.getScheduler().runTask(this, () -> {
            DataManager.Snapshot snapshot = DataManager.capture(armies, builds.sessions());
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> writeSnapshot(snapshot));
        });
    }

    private void writeSnapshot(DataManager.Snapshot snapshot) {
        try {
            dataManager.save(snapshot);
        } catch (IOException ex) {
            getLogger().severe("Autosave failed: " + ex.getMessage());
        }
    }

    /**
     * Rebuilds armies, bots and construction sessions from persisted data. Retries (bounded) until every persisted
     * NPC is present in Citizens. After the last attempt, NPCs that are still missing are treated as stale.
     */
    private void restoreState(int attempt) {
        NPCRegistry npcs = CitizensAPI.getNPCRegistry();
        if (npcs == null) {
            retryRestore(attempt, "Citizens registry is unavailable");
            return;
        }
        DataManager.Snapshot snapshot;
        try {
            snapshot = dataManager.load();
        } catch (IOException ex) {
            getLogger().severe("Could not load persisted armies: " + ex.getMessage());
            restored = false;
            return;
        }
        if (!allNpcsPresent(snapshot, npcs)) {
            retryRestore(attempt, "persisted NPCs not yet loaded by Citizens");
            return;
        }
        applySnapshot(snapshot, npcs);
    }

    private void retryRestore(int attempt, String reason) {
        if (attempt < RESTORE_ATTEMPTS) {
            Bukkit.getScheduler().runTaskLater(this, () -> restoreState(attempt + 1), RESTORE_RETRY_TICKS);
            return;
        }
        getLogger().severe("Restore gave up after " + attempt + " attempts: " + reason
                + ". Missing units will be treated as stale.");
        restoreFallback();
    }

    private static boolean allNpcsPresent(DataManager.Snapshot snapshot, NPCRegistry npcs) {
        for (DataManager.ArmyRecord army : snapshot.armies()) {
            for (DataManager.BotRecord bot : army.bots()) {
                if (npcs.getById(bot.npcId()) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Used after the last retry: restores whatever is present and drops only the records that are still missing. */
    private void restoreFallback() {
        NPCRegistry npcs = CitizensAPI.getNPCRegistry();
        if (npcs == null) {
            getLogger().severe("Citizens registry is unavailable; persisted armies were not restored.");
            restored = false;
            return;
        }
        DataManager.Snapshot snapshot;
        try {
            snapshot = dataManager.load();
        } catch (IOException ex) {
            getLogger().severe("Could not load persisted armies: " + ex.getMessage());
            restored = false;
            return;
        }
        applySnapshot(snapshot, npcs);
    }

    private void applySnapshot(DataManager.Snapshot snapshot, NPCRegistry npcs) {
        Map<UUID, DataManager.BuildRecord> buildsById = new HashMap<>();
        snapshot.builds().forEach(b -> buildsById.put(b.armyId(), b));
        for (DataManager.ArmyRecord record : snapshot.armies()) {
            Army army = new Army(record.id(), record.leader(), record.mode());
            army.setGuardPoint(record.guard() == null ? null : record.guard().toLocation());
            try {
                armies.registry().register(army);
            } catch (IllegalStateException ex) {
                getLogger().warning("Skipping army " + record.id() + ": " + ex.getMessage());
                continue;
            }
            for (DataManager.BotRecord botRecord : record.bots()) {
                try {
                    restoreBot(army, botRecord, npcs);
                } catch (RuntimeException ex) {
                    // One bad unit must not abort the restoration of the whole army.
                    getLogger().log(java.util.logging.Level.SEVERE,
                            "Failed to restore NULL unit " + botRecord.username() + "; skipped.", ex);
                }
            }
            DataManager.BuildRecord build = buildsById.remove(record.id());
            if (build != null) {
                restoreBuild(army, build);
            }
        }
        if (!buildsById.isEmpty()) {
            getLogger().warning("Discarded " + buildsById.size() + " build record(s) without an army.");
        }
        restored = true;
        getLogger().info("Restored " + armies.armies().size() + " NULL army(ies), " + armies.registry().botCount() + " unit(s).");
    }

    private void restoreBot(Army army, DataManager.BotRecord record, NPCRegistry npcs) {
        NPC npc = npcs.getById(record.npcId());
        if (npc == null) {
            getLogger().warning("Stale NULL unit " + record.username() + " (NPC " + record.npcId() + " missing); removing record.");
            return;
        }
        // Citizens can hand back an NPC whose entity reference is stale (its chunk is not loaded). The chunk
        // is therefore loaded and held first, and the unit is respawned unless a valid entity is present.
        Location location = record.location() == null ? npc.getStoredLocation() : record.location().toLocation();
        if (location == null) {
            getLogger().warning("NULL unit " + record.username() + " has no location; it stays despawned.");
        } else {
            // The ticket is owned by the unit id; it is released when the unit is removed or the plugin shuts down.
            tickets.acquire(record.id(), location);
            boolean valid = npc.getEntity() != null && npc.getEntity().isValid();
            if (!valid) {
                if (npc.isSpawned()) {
                    npc.despawn();
                }
                if (!npc.spawn(location)) {
                    getLogger().warning("Could not respawn NULL unit " + record.username() + " at " + location
                            + "; it stays despawned.");
                }
            }
        }
        getLogger().info("Restored NULL unit " + record.username() + " (NPC " + record.npcId() + ", "
                + record.rank() + ") entity=" + (npc.getEntity() != null && npc.getEntity().isValid())
                + " location=" + location);
        if (!npc.getName().equals(record.username())) {
            npc.setName(record.username());
        }
        Bot bot = armies.registry().addBot(army, record.id(), record.npcId(), record.rank(), record.username(), record.state());
        // Citizens persists traits, so a Sentinel trait from an earlier build is removed on every restore.
        sentinel.disableAutonomy(npc);
        bot.setLeaderProfile(record.leaderProfile());
        armies.equipment().apply(npc, record.rank(), record.leaderProfile());
    }

    /** Restores the session at the parsed plan, keeping completed and failed tasks. Parsing happens async. */
    private void restoreBuild(Army army, DataManager.BuildRecord record) {
        Path file;
        try {
            file = schematics.resolve(record.schematic(), settings().maxSchematicBytes);
        } catch (IOException | IllegalArgumentException ex) {
            getLogger().warning("Cannot restore build of army " + army.id() + ": " + ex.getMessage());
            return;
        }
        Location origin = record.origin() == null ? null : record.origin().toLocation();
        if (origin == null) {
            getLogger().warning("Cannot restore build of army " + army.id() + ": origin world is not loaded.");
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                BuildPlan plan = SchematicParser.parse(file, record.schematic(), settings().skipAir,
                        record.rotation(), schematicLimits());
                Bukkit.getScheduler().runTask(this, () -> applyRestoredBuild(army, record, plan, origin));
            } catch (IOException | RuntimeException ex) {
                getLogger().warning("Cannot restore build '" + record.schematic() + "': " + ex.getMessage());
            }
        });
    }

    private void applyRestoredBuild(Army army, DataManager.BuildRecord record, BuildPlan plan, Location origin) {
        if (plan.entries().size() != record.total() || !plan.fingerprint().equals(record.fingerprint())) {
            getLogger().warning("Build '" + record.schematic() + "' changed on disk, or its rotation differs; the saved"
                    + " session was not restored. Placed blocks remain in the world.");
            return;
        }
        try {
            builds.start(army, record.schematic(), plan, origin, record.progress());
            if (record.paused()) {
                builds.pause(army);
            }
            getLogger().info("Restored build '" + record.schematic() + "' with " + record.progress().size()
                    + " recorded task result(s); completed blocks were checked against the world.");
        } catch (IllegalStateException | IllegalArgumentException ex) {
            getLogger().warning("Cannot restore build '" + record.schematic() + "': " + ex.getMessage());
        }
    }

    /** Construction limits from the configuration, read when the plugin starts. */
    public io.github.totemofnull.construction.SchematicParser.Limits schematicLimits() {
        return new io.github.totemofnull.construction.SchematicParser.Limits(settings().maxSchematicDimension,
                settings().maxSchematicBlocks);
    }

    private PluginSettings settings() {
        return armies.settings();
    }

    /** Live army service. Null until the plugin has enabled. Intended for integration tests and admin tooling. */
    public ArmyManager armies() {
        return armies;
    }

    /** Void Link service. Null until the plugin has enabled. */
    public SentinelBridge sentinel() {
        return sentinel;
    }

    public VoidLinkManager voidLink() {
        return voidLink;
    }

    /** The {@code /null} executor. Exposed for functional tests that exercise service entry points. */
    public NullCommand commandExecutor() {
        return commandExecutor;
    }

    public BuildManager builds() {
        return builds;
    }

    public ChunkTicketManager tickets() {
        return tickets;
    }

    /**
     * Keeps each unit's chunk ticket on the chunk it actually occupies. Runs on the main thread every 5 ticks.
     * Units without an NPC lose their ticket; the bookkeeping makes repeated calls for an unmoved unit free.
     */
    private void refreshChunkTickets() {
        if (tickets == null || armies == null) {
            return;
        }
        for (Army army : armies.armies()) {
            for (Bot bot : army.bots()) {
                NPC npc = armies.npc(bot);
                if (npc == null) {
                    tickets.release(bot.id());
                    continue;
                }
                Location at = currentLocation(npc);
                if (at == null) {
                    tickets.release(bot.id());
                } else {
                    tickets.acquire(bot.id(), at);
                }
            }
        }
    }

    /** Live entity position when the NPC is spawned and valid, otherwise its stored position. */
    private static Location currentLocation(NPC npc) {
        var entity = npc.getEntity();
        if (npc.isSpawned() && entity != null && entity.isValid()) {
            return entity.getLocation();
        }
        return npc.getStoredLocation();
    }
}
