package io.github.totemofnull.npc;

import io.github.totemofnull.config.PluginSettings;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.trait.SkinTrait;

/**
 * Applies the all-black skin from configuration. Texture and signature are taken
 * from config and never invented. Without them no skin is applied, and the caller
 * reports the missing skin instead of substituting a player skin.
 */
public final class NullSkinManager {

    private final String texture;
    private final String signature;

    public NullSkinManager(PluginSettings settings) {
        this.texture = settings.skinTexture == null ? "" : settings.skinTexture.trim();
        this.signature = settings.skinSignature == null ? "" : settings.skinSignature.trim();
    }

    public boolean isConfigured() {
        return !texture.isEmpty() && !signature.isEmpty();
    }

    /** @return true when the black skin was applied */
    public boolean applyBlackSkin(NPC npc) {
        if (!isConfigured()) {
            return false;
        }
        npc.getOrAddTrait(SkinTrait.class).setSkinPersistent("null", signature, texture);
        return true;
    }
}
