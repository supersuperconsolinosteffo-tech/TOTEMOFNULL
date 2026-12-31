package io.github.totemofnull.npc;

import io.github.totemofnull.config.PluginSettings;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.trait.SkinTrait;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves and applies the skin profile of each rank. A rank uses its own entry from {@code skins.ranks}, otherwise
 * the default {@code skins.texture}/{@code skins.signature}. Values are validated once at startup; a rank without a
 * valid profile keeps the armour-only fallback and is reported, never given a substitute skin.
 *
 * <p>A skin is requested only when a unit is created or promoted. Restored units keep the skin that Citizens
 * persisted with them, so restarts do not request or apply skins again.
 */
public final class NullSkinManager {

    private final Map<NullRank, SkinProfile> profiles = new EnumMap<>(NullRank.class);
    private final List<String> report = new ArrayList<>();

    public NullSkinManager(PluginSettings settings) {
        String defaultTexture = trimmed(settings.skinTexture);
        String defaultSignature = trimmed(settings.skinSignature);
        for (NullRank rank : NullRank.values()) {
            PluginSettings.SkinEntry entry = settings.rankSkins.get(rank);
            String source;
            String texture;
            String signature;
            if (entry != null) {
                source = "skins.ranks." + rank.name();
                texture = entry.texture();
                signature = entry.signature();
            } else {
                source = "skins.texture";
                texture = defaultTexture;
                signature = defaultSignature;
            }
            String problem = SkinProfile.validate(texture, signature);
            String label = rank.name().toLowerCase(java.util.Locale.ROOT);
            if (problem == null) {
                profiles.put(rank, new SkinProfile("null-" + label, texture, signature));
                report.add("skin " + label + ": applied from " + source);
            } else if (problem.equals("no texture configured")) {
                report.add("skin " + label + ": not configured, armour-only fallback");
            } else {
                report.add("skin " + label + ": rejected (" + problem + "), armour-only fallback");
            }
        }
    }

    /** Startup report, one line per rank. */
    public List<String> report() {
        return List.copyOf(report);
    }

    /** True when at least one rank has a valid skin profile. */
    public boolean isConfigured() {
        return !profiles.isEmpty();
    }

    /** True when the rank has a valid skin profile. */
    public boolean hasProfile(NullRank rank) {
        return profiles.containsKey(rank);
    }

    /** Applies the rank's persistent skin to the NPC. Returns false, and changes nothing, when the rank has no valid profile. */
    public boolean applyFor(NPC npc, NullRank rank) {
        SkinProfile profile = profiles.get(rank);
        if (profile == null) {
            return false;
        }
        npc.getOrAddTrait(SkinTrait.class).setSkinPersistent(profile.name(), profile.signature(), profile.texture());
        return true;
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }
}
