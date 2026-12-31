package io.github.totemofnull.npc;

import io.github.totemofnull.config.PluginSettings;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * A skin profile for one rank: a Citizens persistent skin name, a base64 texture value and a base64 signature.
 *
 * <p>Validation checks only the format: both values decode as base64, the texture decodes to a profile JSON with a
 * SKIN entry and a url, and the signature is present. It does not verify the signature cryptographically and never
 * creates or repairs values. A value that fails validation is rejected, and the rank falls back to armour only.
 */
public record SkinProfile(String name, String texture, String signature) {

    /**
     * The values one rank uses before validation: its own {@code skins.ranks} entry when it has one, otherwise the
     * default. A rank with an entry never falls back to the default, so a broken rank entry stays armour-only.
     */
    public record Choice(String source, String texture, String signature) {
    }

    public static Choice choose(NullRank rank, PluginSettings.SkinEntry entry, String defaultTexture,
                                String defaultSignature) {
        if (entry != null) {
            return new Choice("skins.ranks." + rank.name(), entry.texture(), entry.signature());
        }
        return new Choice("skins.texture", defaultTexture, defaultSignature);
    }

    /** Returns null when the values are well formed, otherwise the reason they are rejected. */
    public static String validate(String texture, String signature) {
        if (texture == null || texture.isBlank()) {
            return "no texture configured";
        }
        if (signature == null || signature.isBlank()) {
            return "texture is set but the signature is missing";
        }
        String decoded;
        try {
            decoded = new String(Base64.getDecoder().decode(texture), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return "texture is not valid base64";
        }
        if (!decoded.contains("\"SKIN\"") || !decoded.contains("\"url\"")) {
            return "texture does not contain a SKIN entry with a url";
        }
        try {
            Base64.getDecoder().decode(signature);
        } catch (IllegalArgumentException ex) {
            return "signature is not valid base64";
        }
        return null;
    }
}
