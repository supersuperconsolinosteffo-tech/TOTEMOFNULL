package io.github.totemofnull.config;

import io.github.totemofnull.npc.NullRank;
import io.github.totemofnull.totem.VoidLinkMode;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Immutable, validated view of config.yml. Invalid values are replaced by the
 * default and reported through {@link #errors()}. Hard lore rules are not
 * configurable: Thorns is always prohibited, the trim pattern is always FLOW,
 * Commander names are always nine characters, and APEX names are underscores only.
 */
public final class PluginSettings {

    private static final Set<String> TRIM_MATERIALS = Set.of("NETHERITE", "REDSTONE", "QUARTZ", "EMERALD", "AMETHYST");

    /** One rank-specific skin: a signed texture and its signature. Both are validated by the skin manager. */
    public record SkinEntry(String texture, String signature) {
    }

    public final boolean debug;
    public final int maxArmySize;
    public final boolean strictDependencyCheck;

    public final boolean combatEnabled;
    public final double aggroRange;
    public final double disengageRange;
    public final boolean friendlyFire;
    public final boolean protectLeader;
    public final boolean protectAllies;

    public final String defaultMode;
    public final double followDistance;
    public final double guardRadius;

    public final String skinTexture;
    public final String skinSignature;
    /** Rank-specific skins from skins.ranks.<RANK>. A rank without an entry uses the default skin. */
    public final Map<NullRank, SkinEntry> rankSkins;

    public final String formationType;
    public final double formationSpacing;
    /** Citizens stop margin and settle radius of a formation unit (see UnitNavigator.FORMATION_STOP_MARGIN). */
    public final double formationStopMargin;
    /** Speed of a formation final approach, as a fraction of the NPC's base speed (0.1-1.0). */
    public final double formationFinalSpeed;
    public final int formationRowWidth;
    public final int formationUpdateTicks;

    public final boolean apexEnabled;
    public final int apexLength;

    public final String generalChestplateTrim;
    public final String commanderChestplateTrim;
    public final String apexChestplateTrim;
    public final boolean leaderProfileEnabled;
    public final String leaderProfileTrim;
    public final boolean prohibitThorns;
    public final boolean maxLegitimateEnchantments;

    public final boolean buildingEnabled;
    public final double maxBlocksPerSecondPerBot;
    public final double minBlocksPerSecondPerBot;
    public final int maxGlobalPlacementsPerTick;
    public final boolean pauseOnCombat;
    /** When true, NULL armies that are not the same army may damage each other. Same-army damage is always blocked. */
    public final boolean interArmyHostility;
    public final boolean skipAir;
    public final int retryLimit;
    public final boolean tacticalTeleportEnabled;
    public final double tacticalTeleportRange;
    public final long maxSchematicBytes;
    /** Largest accepted schematic size on any axis. */
    public final int maxSchematicDimension;
    /** Largest accepted number of non-air blocks in one schematic. */
    public final int maxSchematicBlocks;
    /** Most NPCs that build at once for one army. */
    public final int maxConcurrentBuilders;
    /** Most navigation requests (new paths or pass starts) across all builds in one build pass. */
    public final int maxNavigationRequestsPerTick;

    public final boolean curseOfVanishing;
    public final VoidLinkMode voidLinkMode;
    public final boolean uniquePerWorld;

    public final boolean voidLinkParticles;
    public final boolean voidLinkSounds;
    public final boolean buildingParticles;
    public final boolean tacticalTeleportParticles;

    public final boolean persistenceEnabled;
    public final int autosaveSeconds;

    private final List<String> errors;

    private PluginSettings(FileConfiguration c, List<String> errors) {
        this.errors = errors;
        this.debug = c.getBoolean("general.debug", false);
        this.maxArmySize = clampInt(c, "general.max-army-size", 20, 1, 64, errors);
        this.strictDependencyCheck = c.getBoolean("compatibility.strict-dependency-check", true);

        this.combatEnabled = c.getBoolean("combat.enabled", true);
        this.aggroRange = clampDouble(c, "combat.aggro-range", 35.0, 1.0, 128.0, errors);
        this.disengageRange = clampDouble(c, "combat.disengage-range", 35.0, 1.0, 128.0, errors);
        this.friendlyFire = false;
        if (c.getBoolean("combat.friendly-fire", false)) {
            errors.add("combat.friendly-fire is forced to false; NULL units never damage their own army.");
        }
        this.protectLeader = true;
        this.protectAllies = true;

        String mode = c.getString("army.default-mode", "FOLLOW").toUpperCase(Locale.ROOT);
        if (!Set.of("FOLLOW", "GUARD", "PASSIVE").contains(mode)) {
            errors.add("army.default-mode must be FOLLOW, GUARD or PASSIVE; using FOLLOW.");
            mode = "FOLLOW";
        }
        this.defaultMode = mode;
        this.followDistance = clampDouble(c, "army.follow-distance", 3.0, 1.0, 16.0, errors);
        this.guardRadius = clampDouble(c, "army.guard-radius", 12.0, 2.0, 64.0, errors);

        this.skinTexture = c.getString("skins.texture", "");
        this.skinSignature = c.getString("skins.signature", "");
        Map<NullRank, SkinEntry> ranks = new EnumMap<>(NullRank.class);
        for (NullRank rank : NullRank.values()) {
            String base = "skins.ranks." + rank.name();
            String texture = c.getString(base + ".texture", "").trim();
            String signature = c.getString(base + ".signature", "").trim();
            if (!texture.isEmpty() || !signature.isEmpty()) {
                ranks.put(rank, new SkinEntry(texture, signature));
            }
        }
        this.rankSkins = Map.copyOf(ranks);

        String formation = c.getString("formation.type", "ROWS").toUpperCase(Locale.ROOT);
        if (!Set.of("ROWS", "RING").contains(formation)) {
            errors.add("formation.type must be ROWS or RING; using ROWS.");
            formation = "ROWS";
        }
        this.formationType = formation;
        this.formationSpacing = clampDouble(c, "formation.spacing", 2.5, 1.0, 4.0, errors);
        this.formationStopMargin = clampDouble(c, "formation.stop-margin", 0.10, 0.05, 0.5, errors);
        this.formationFinalSpeed = clampDouble(c, "formation.final-speed", 1.0, 0.1, 1.0, errors);
        this.formationRowWidth = clampInt(c, "formation.row-width", 5, 1, 10, errors);
        this.formationUpdateTicks = clampInt(c, "formation.update-interval-ticks", 10, 5, 40, errors);

        this.apexEnabled = c.getBoolean("naming.apex.enabled", true);
        int len = c.getInt("naming.apex.length", 9);
        if (len != 8 && len != 9 && len != 10) {
            errors.add("naming.apex.length must be 8, 9 or 10; using 9.");
            len = 9;
        }
        this.apexLength = len;

        this.generalChestplateTrim = trim(c, "armor.general-chestplate-trim", "REDSTONE", errors);
        this.commanderChestplateTrim = trim(c, "armor.commander-chestplate-trim", "AMETHYST", errors);
        this.apexChestplateTrim = trim(c, "armor.apex-chestplate-trim", "QUARTZ", errors);
        this.leaderProfileEnabled = c.getBoolean("armor.leader-profile.enabled", false);
        this.leaderProfileTrim = trim(c, "armor.leader-profile.trim-material", "EMERALD", errors);
        this.prohibitThorns = true;
        if (!c.getBoolean("armor.prohibit-thorns", true)) {
            errors.add("armor.prohibit-thorns is forced to true; Thorns is never allowed on NULL armor.");
        }
        this.maxLegitimateEnchantments = c.getBoolean("equipment.max-legitimate-enchantments", true);

        this.buildingEnabled = c.getBoolean("building.enabled", true);
        this.maxBlocksPerSecondPerBot = clampDouble(c, "building.max-blocks-per-second-per-bot", 4.0, 0.5, 20.0, errors);
        this.minBlocksPerSecondPerBot = clampDouble(c, "building.min-blocks-per-second-per-bot", 2.0, 0.5, 20.0, errors);
        if (minBlocksPerSecondPerBot > maxBlocksPerSecondPerBot) {
            errors.add("building min rate must not exceed max rate; using max rate for both.");
        }
        this.maxGlobalPlacementsPerTick = clampInt(c, "building.max-global-placements-per-tick", 20, 1, 500, errors);
        this.pauseOnCombat = c.getBoolean("building.pause-on-combat", true);
        this.interArmyHostility = c.getBoolean("combat.inter-army-hostility", true);
        this.skipAir = c.getBoolean("building.skip-air", true);
        this.retryLimit = clampInt(c, "building.retry-limit", 3, 0, 20, errors);
        this.tacticalTeleportEnabled = c.getBoolean("building.tactical-teleport-enabled", true);
        this.tacticalTeleportRange = clampDouble(c, "building.tactical-teleport-range", 6.0, 1.0, 16.0, errors);
        this.maxSchematicBytes = Math.max(1, c.getLong("building.max-schematic-bytes", 16L * 1024 * 1024));
        this.maxSchematicDimension = clampInt(c, "building.max-schematic-dimension", 64, 1, 256, errors);
        this.maxSchematicBlocks = clampInt(c, "building.max-schematic-blocks", 4096, 1, 100000, errors);
        this.maxConcurrentBuilders = clampInt(c, "building.max-concurrent-builders", 4, 1, 16, errors);
        this.maxNavigationRequestsPerTick = clampInt(c, "building.max-navigation-requests-per-tick", 4, 1, 64, errors);

        this.curseOfVanishing = c.getBoolean("totem.curse-of-vanishing", true);
        VoidLinkMode.Resolution modeChoice = VoidLinkMode.resolve(c.getString(VoidLinkMode.CONFIG_PATH, null));
        this.voidLinkMode = modeChoice.mode();
        if (!modeChoice.valid()) {
            errors.add(modeChoice.error());
        }
        this.uniquePerWorld = c.getBoolean("totem.unique-per-world", false);

        this.voidLinkParticles = c.getBoolean("effects.void-link-particles", true);
        this.voidLinkSounds = c.getBoolean("effects.void-link-sounds", true);
        this.buildingParticles = c.getBoolean("effects.building-particles", true);
        this.tacticalTeleportParticles = c.getBoolean("effects.tactical-teleport-particles", true);

        this.persistenceEnabled = c.getBoolean("persistence.enabled", true);
        this.autosaveSeconds = clampInt(c, "persistence.autosave-interval-seconds", 60, 10, 3600, errors);
    }

    /** Parses and validates settings from the plugin configuration. */
    public static PluginSettings from(FileConfiguration config) {
        return new PluginSettings(config, new ArrayList<>());
    }

    /** Validation problems found while loading. Empty when the configuration is fully valid. */
    public List<String> errors() {
        return List.copyOf(errors);
    }

    private static int clampInt(FileConfiguration c, String path, int def, int min, int max, List<String> errors) {
        int v = c.getInt(path, def);
        if (v < min || v > max) {
            errors.add(path + " must be between " + min + " and " + max + "; using " + def + ".");
            return def;
        }
        return v;
    }

    private static double clampDouble(FileConfiguration c, String path, double def, double min, double max, List<String> errors) {
        double v = c.getDouble(path, def);
        if (Double.isNaN(v) || v < min || v > max) {
            errors.add(path + " must be between " + min + " and " + max + "; using " + def + ".");
            return def;
        }
        return v;
    }

    private static String trim(FileConfiguration c, String path, String def, List<String> errors) {
        String v = c.getString(path, def).toUpperCase(Locale.ROOT);
        if (!TRIM_MATERIALS.contains(v)) {
            errors.add(path + " must be one of " + TRIM_MATERIALS + "; using " + def + ".");
            return def;
        }
        return v;
    }
}
