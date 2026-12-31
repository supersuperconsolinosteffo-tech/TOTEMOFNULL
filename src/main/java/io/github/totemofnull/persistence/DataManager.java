package io.github.totemofnull.persistence;

import io.github.totemofnull.construction.BuildSession;
import io.github.totemofnull.construction.BuildTaskQueue;
import io.github.totemofnull.core.Army;
import io.github.totemofnull.core.ArmyManager;
import io.github.totemofnull.core.Bot;
import io.github.totemofnull.core.BotState;
import io.github.totemofnull.npc.NullRank;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persists armies, bots, ownership, and construction progress to YAML.
 * Live Bukkit entities are never serialized: NPCs are referenced by their Citizens id
 * and their location is stored as plain coordinates. Writes are atomic: a temporary
 * file is written and then moved over the target.
 */
public final class DataManager {

    private static final int FORMAT_VERSION = 1;

    public record StoredLocation(String world, double x, double y, double z, float yaw) {
        public static StoredLocation of(Location l) {
            return new StoredLocation(l.getWorld() == null ? "" : l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw());
        }

        public Location toLocation() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x, y, z, yaw, 0f);
        }
    }

    public record BotRecord(UUID id, int npcId, NullRank rank, String username, boolean leaderProfile,
                            BotState state, StoredLocation location) {
    }

    public record ArmyRecord(UUID id, UUID leader, BotState mode, StoredLocation guard, List<BotRecord> bots) {
    }

    /**
     * A construction job. {@code rotation} and {@code fingerprint} identify the exact plan, so a restore can detect a
     * schematic changed on disk and refuse to map old progress onto a different plan.
     */
    public record BuildRecord(UUID armyId, String schematic, StoredLocation origin, int total,
                              Map<Integer, BuildTaskQueue.Status> progress, boolean paused, int rotation,
                              String fingerprint) {
    }

    public record Snapshot(List<ArmyRecord> armies, List<BuildRecord> builds) {
        public static Snapshot empty() {
            return new Snapshot(List.of(), List.of());
        }
    }

    private final File file;

    public DataManager(File file) {
        this.file = file;
    }

    /** Captures the live state as immutable records. Must run on the main thread. */
    public static Snapshot capture(ArmyManager armies, Collection<BuildSession> sessions) {
        List<ArmyRecord> armyRecords = new ArrayList<>();
        for (Army army : armies.armies()) {
            List<BotRecord> bots = new ArrayList<>();
            for (Bot bot : army.bots()) {
                if (bot.state() == BotState.DEAD) {
                    continue;
                }
                Location loc = armies.locationOf(bot);
                bots.add(new BotRecord(bot.id(), bot.npcId(), bot.rank(), bot.username(), bot.leaderProfile(),
                        durableState(bot.mode()), loc == null ? null : StoredLocation.of(loc)));
            }
            armyRecords.add(new ArmyRecord(army.id(), army.leader(), army.mode(),
                    army.guardPoint() == null ? null : StoredLocation.of(army.guardPoint()), bots));
        }
        List<BuildRecord> builds = new ArrayList<>();
        for (BuildSession s : sessions) {
            builds.add(new BuildRecord(s.armyId(), s.schematic(), StoredLocation.of(s.origin()), s.totalPlanned(),
                    s.queue().snapshotProgress(), s.paused(), s.rotationDegrees(), s.fingerprint()));
        }
        return new Snapshot(armyRecords, builds);
    }

    /** Only the configured mode is persisted. Activities (combat, building, regrouping) are never stored. */
    static BotState durableState(BotState state) {
        return switch (state) {
            case GUARD -> BotState.GUARD;
            case PASSIVE -> BotState.PASSIVE;
            default -> BotState.FOLLOW;
        };
    }

    public Snapshot load() throws IOException {
        if (!file.exists()) {
            return Snapshot.empty();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(Files.readString(file.toPath(), StandardCharsets.UTF_8));
        } catch (org.bukkit.configuration.InvalidConfigurationException ex) {
            throw new IOException("Corrupt persistence file " + file.getName() + ": " + ex.getMessage(), ex);
        }
        return fromYaml(yaml);
    }

    /** Atomic write: temporary file, then move. Safe to call from an async task with an immutable snapshot. */
    public synchronized void save(Snapshot snapshot) throws IOException {
        String text = toYaml(snapshot).saveToString();
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Cannot create directory " + parent);
        }
        Path target = file.toPath();
        Path temp = target.resolveSibling(file.getName() + ".tmp");
        Files.writeString(temp, text, StandardCharsets.UTF_8);
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static YamlConfiguration toYaml(Snapshot snapshot) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("format-version", FORMAT_VERSION);
        for (ArmyRecord a : snapshot.armies()) {
            String base = "armies." + a.id();
            y.set(base + ".leader", a.leader().toString());
            y.set(base + ".mode", a.mode().name());
            if (a.guard() != null) {
                writeLocation(y, base + ".guard", a.guard());
            }
            for (BotRecord b : a.bots()) {
                String bb = base + ".bots." + b.id();
                y.set(bb + ".npc-id", b.npcId());
                y.set(bb + ".rank", b.rank().name());
                y.set(bb + ".username", b.username());
                y.set(bb + ".leader-profile", b.leaderProfile());
                y.set(bb + ".state", b.state().name());
                if (b.location() != null) {
                    writeLocation(y, bb + ".location", b.location());
                }
            }
        }
        for (BuildRecord r : snapshot.builds()) {
            String base = "builds." + r.armyId();
            y.set(base + ".schematic", r.schematic());
            y.set(base + ".total", r.total());
            y.set(base + ".paused", r.paused());
            y.set(base + ".rotation", r.rotation());
            y.set(base + ".fingerprint", r.fingerprint());
            writeLocation(y, base + ".origin", r.origin());
            List<String> progress = new ArrayList<>();
            for (Map.Entry<Integer, BuildTaskQueue.Status> e : r.progress().entrySet()) {
                progress.add(e.getKey() + ":" + e.getValue().name());
            }
            y.set(base + ".progress", progress);
        }
        return y;
    }

    static Snapshot fromYaml(YamlConfiguration y) throws IOException {
        List<ArmyRecord> armies = new ArrayList<>();
        ConfigurationSection armySection = y.getConfigurationSection("armies");
        if (armySection != null) {
            for (String armyKey : armySection.getKeys(false)) {
                ConfigurationSection a = armySection.getConfigurationSection(armyKey);
                List<BotRecord> bots = new ArrayList<>();
                ConfigurationSection botSection = a.getConfigurationSection("bots");
                if (botSection != null) {
                    for (String botKey : botSection.getKeys(false)) {
                        ConfigurationSection b = botSection.getConfigurationSection(botKey);
                        bots.add(new BotRecord(UUID.fromString(botKey), b.getInt("npc-id"),
                                NullRank.valueOf(b.getString("rank")), b.getString("username"),
                                b.getBoolean("leader-profile"), BotState.valueOf(b.getString("state")),
                                readLocation(b, "location")));
                    }
                }
                armies.add(new ArmyRecord(UUID.fromString(armyKey), UUID.fromString(a.getString("leader")),
                        BotState.valueOf(a.getString("mode")), readLocation(a, "guard"), bots));
            }
        }
        List<BuildRecord> builds = new ArrayList<>();
        ConfigurationSection buildSection = y.getConfigurationSection("builds");
        if (buildSection != null) {
            for (String armyKey : buildSection.getKeys(false)) {
                ConfigurationSection b = buildSection.getConfigurationSection(armyKey);
                Map<Integer, BuildTaskQueue.Status> progress = new LinkedHashMap<>();
                for (String entry : b.getStringList("progress")) {
                    String[] parts = entry.split(":", 2);
                    progress.put(Integer.parseInt(parts[0]), BuildTaskQueue.Status.valueOf(parts[1]));
                }
                builds.add(new BuildRecord(UUID.fromString(armyKey), b.getString("schematic"),
                        readLocation(b, "origin"), b.getInt("total"), progress, b.getBoolean("paused"),
                        b.getInt("rotation", 0), b.getString("fingerprint", "")));
            }
        }
        return new Snapshot(armies, builds);
    }

    private static void writeLocation(YamlConfiguration y, String path, StoredLocation l) {
        y.set(path + ".world", l.world());
        y.set(path + ".x", l.x());
        y.set(path + ".y", l.y());
        y.set(path + ".z", l.z());
        y.set(path + ".yaw", l.yaw());
    }

    private static StoredLocation readLocation(ConfigurationSection parent, String key) {
        ConfigurationSection s = parent.getConfigurationSection(key);
        if (s == null) {
            return null;
        }
        return new StoredLocation(s.getString("world"), s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
                (float) s.getDouble("yaw"));
    }
}
