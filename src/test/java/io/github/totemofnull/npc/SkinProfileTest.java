package io.github.totemofnull.npc;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Format validation only. The fixtures below are synthetic: they have the shape of a profile texture, but they are not
 * real signed Mojang textures and no test claims that the server accepts them.
 */
class SkinProfileTest {

    private static final String WELL_FORMED_TEXTURE = Base64.getEncoder().encodeToString(
            "{\"textures\":{\"SKIN\":{\"url\":\"https://textures.minecraft.net/texture/format-fixture\"}}}"
                    .getBytes(StandardCharsets.UTF_8));
    private static final String SIGNATURE = Base64.getEncoder().encodeToString("format-fixture".getBytes(StandardCharsets.UTF_8));

    @Test
    void wellFormedValuesAreAccepted() {
        assertNull(SkinProfile.validate(WELL_FORMED_TEXTURE, SIGNATURE));
    }

    @Test
    void missingValuesAreReportedWithoutThrowing() {
        assertEquals("no texture configured", SkinProfile.validate("", SIGNATURE));
        assertEquals("no texture configured", SkinProfile.validate(null, SIGNATURE));
        assertEquals("texture is set but the signature is missing", SkinProfile.validate(WELL_FORMED_TEXTURE, " "));
    }

    @Test
    void nonBase64TextureIsRejected() {
        assertEquals("texture is not valid base64", SkinProfile.validate("not base64 !!", SIGNATURE));
    }

    @Test
    void textureWithoutSkinEntryIsRejected() {
        String noSkin = Base64.getEncoder().encodeToString("{\"textures\":{}}".getBytes(StandardCharsets.UTF_8));
        assertEquals("texture does not contain a SKIN entry with a url", SkinProfile.validate(noSkin, SIGNATURE));
    }

    @Test
    void nonBase64SignatureIsRejected() {
        assertEquals("signature is not valid base64", SkinProfile.validate(WELL_FORMED_TEXTURE, "@@@"));
    }

    @Test
    void rankEntryWinsOverTheDefault() {
        SkinProfile.Choice c = SkinProfile.choose(NullRank.GENERAL,
                new io.github.totemofnull.config.PluginSettings.SkinEntry("rank-texture", "rank-signature"),
                "default-texture", "default-signature");
        assertEquals("skins.ranks.GENERAL", c.source());
        assertEquals("rank-texture", c.texture());
        assertEquals("rank-signature", c.signature());
    }

    @Test
    void rankWithoutEntryUsesTheDefault() {
        SkinProfile.Choice c = SkinProfile.choose(NullRank.SOLDIER, null, "default-texture", "default-signature");
        assertEquals("skins.texture", c.source());
        assertEquals("default-texture", c.texture());
    }

    @Test
    void brokenRankEntryDoesNotSilentlyUseTheDefault() {
        SkinProfile.Choice c = SkinProfile.choose(NullRank.APEX,
                new io.github.totemofnull.config.PluginSettings.SkinEntry("", ""), "default-texture",
                "default-signature");
        assertEquals("no texture configured", SkinProfile.validate(c.texture(), c.signature()));
    }
}
