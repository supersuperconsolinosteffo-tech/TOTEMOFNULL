package io.github.totemofnull.npc;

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
