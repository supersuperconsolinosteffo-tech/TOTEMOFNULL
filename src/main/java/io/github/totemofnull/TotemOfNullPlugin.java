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
    private BuildManager builds;
    private CombatManager combat;
    private SchematicLoader schematics;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private boolean restored;
    private VoidLinkManager voidLink;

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
            getLogger().warning("skins.texture and skins.signature are not set. NULL units will not receive the black skin.");
        }
        NullEquipmentManager equipment = new NullEquipmentManager(settings);
        NullNPCFactory npcFactory = new NullNPCFactory(equipment, skins, getLogger());
        armies = new ArmyManager(settings, npcFactory, equipment, getLogger());
        builds = new BuildManager(this, settings, armies, equipment);
        combat = new CombatManager(this, settings, armies, builds);
        voidLink = new VoidLinkManager(this, settings, armies);
        NullTotemFactory totemFactory = new NullTotemFactory(identity, settings.curseOfVanishing);
        schematics = new SchematicLoader(getDataFolder().toPath().resolve("schematics"));
        dataManager = new DataManager(getDataFolder().toPath().resolve("data").resolve("armies.yml").toFile());

        armies.onBotRemoved(builds::onBotRemoved);
        armies.onArmyRemoved(builds::onArmyRemoved);
        armies.onRegroup(army -> combat.release(army));

        getServer().getPluginManager().registerEvents(new BotDamageListener(armies), this);
        getServer().getPluginManager().registerEvents(new PlayerCombatListener(armies, combat), this);
        getServer().getPluginManager().registerEvents(new BotDeathListener(this, armies), this);
        getServer().getPluginManager().registerEvents(new ProjectileListener(armies, combat), this);
        getServer().getPluginManager().registerEvents(new PlayerQuitListener(armies, combat, builds), this);
        getServer().getPluginManager().registerEvents(new NullTotemListener(this, settings, identity, armies, voidLink), this);

        NullCommand executor = new NullCommand(this, settings, armies, combat, builds, schematics, totemFactory, voidLink);
        var command = getCommand("null");
        if (command == null) {
            getLogger().severe("Command 'null' is missing from plugin.yml; disabling.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        command.setExecutor(executor);
        command.setTabCompleter(new NullCommandTabCompleter(armies, schematics));

        // Movement and combat run on separate short intervals; construction runs more frequently.
        tasks.add(Bukkit.getScheduler().runTaskTimer(this, armies::tickMovement, 10L, 10L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(this, combat::tick, 5L, 5L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(this, builds::tick, 2L, 2L));
        if (settings.persistenceEnabled) {
            long period = settings.autosaveSeconds * 20L;
            tasks.add(Bukkit.getScheduler().runTaskTimer(this, this::autosave, period, period));
        }

        // Citizens loads before this plugin (hard dependency), but its registry is only populated after
        // the server's first tick, so restoration is deferred by one tick.
        Bukkit.getScheduler().runTask(this, this::restoreState);
        getLogger().info("TotemOfNull enabled. Dependencies verified; configuration errors: " + settings.errors().size() + ".");
    }

    @Override
    public void onDisable() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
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
        // WorldEdit/FAWE is a soft dependency: without it only /null build is refused, everything else runs.
        if (!isEnabledPlugin("WorldEdit") && !isEnabledPlugin("FastAsyncWorldEdit")) {
            getLogger().warning("WorldEdit or FastAsyncWorldEdit is not enabled; /null build is unavailable.");
        }
        if (!isEnabledPlugin("Sentinel")) {
            getLogger().info("Sentinel is not installed. TotemOfNull uses its own built-in combat (documented fallback).");
        }
        return ok;
    }

    private boolean isEnabledPlugin(String name) {
        return getServer().getPluginManager().isPluginEnabled(name);
    }

    /** Captures live state on the main thread, then writes the immutable snapshot asynchronously. */
    private void autosave() {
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

    /** Rebuilds armies, bots and construction sessions from persisted data. Stale references are removed. */
    private void restoreState() {
        NPCRegistry npcs = CitizensAPI.getNPCRegistry();
        if (npcs == null) {
            getLogger().severe("Citizens registry is unavailable; persisted armies were not restored.");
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
                restoreBot(army, botRecord, npcs);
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
        if (!npc.isSpawned()) {
            Location location = record.location() == null ? null : record.location().toLocation();
            if (location == null || !npc.spawn(location)) {
                getLogger().warning("Could not respawn NULL unit " + record.username() + "; it will stay despawned.");
            }
        }
        if (!npc.getName().equals(record.username())) {
            npc.setName(record.username());
        }
        Bot bot = armies.registry().addBot(army, record.id(), record.npcId(), record.rank(), record.username(), record.state());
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
                BuildPlan plan = SchematicParser.parse(file, record.schematic(), settings().skipAir);
                Bukkit.getScheduler().runTask(this, () -> applyRestoredBuild(army, record, plan, origin));
            } catch (IOException | RuntimeException ex) {
                getLogger().warning("Cannot restore build '" + record.schematic() + "': " + ex.getMessage());
            }
        });
    }

    private void applyRestoredBuild(Army army, DataManager.BuildRecord record, BuildPlan plan, Location origin) {
        if (plan.entries().size() != record.total()) {
            getLogger().warning("Build '" + record.schematic() + "' changed on disk (" + plan.entries().size()
                    + " entries, expected " + record.total() + "); the session was cancelled. Placed blocks remain.");
            return;
        }
        try {
            builds.start(army, record.schematic(), plan, origin, record.progress());
            if (record.paused()) {
                builds.pause(army);
            }
            getLogger().info("Restored build '" + record.schematic() + "' with " + record.progress().size() + " recorded task result(s).");
        } catch (IllegalStateException | IllegalArgumentException ex) {
            getLogger().warning("Cannot restore build '" + record.schematic() + "': " + ex.getMessage());
        }
    }

    private PluginSettings settings() {
        return armies.settings();
    }

    /** Live army service. Null until the plugin has enabled. Intended for integration tests and admin tooling. */
    public ArmyManager armies() {
        return armies;
    }

    /** Void Link service. Null until the plugin has enabled. */
    public VoidLinkManager voidLink() {
        return voidLink;
    }
}
