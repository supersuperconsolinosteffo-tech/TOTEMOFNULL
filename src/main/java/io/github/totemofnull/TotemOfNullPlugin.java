package io.github.totemofnull;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

/**
 * Plugin entry point. Currently performs dependency detection only.
 * Army spawning, the Totem, combat and construction are not yet wired in;
 * see IMPLEMENTATION_REPORT.md for the exact status.
 */
public final class TotemOfNullPlugin extends JavaPlugin {

    @Override
    public void onEnable() {
        saveDefaultConfig();
        List<String> missing = new ArrayList<>();
        for (String dependency : new String[] {"Citizens", "Sentinel", "FastAsyncWorldEdit", "WorldEdit"}) {
            if (!Bukkit.getPluginManager().isPluginEnabled(dependency)) {
                missing.add(dependency);
            }
        }
        if (!missing.isEmpty()) {
            getLogger().severe("Missing or disabled dependencies: " + String.join(", ", missing)
                    + ". Features that depend on them are NOT active.");
        }
        getLogger().warning("TotemOfNull 0.1.0 is an in-progress build. Army, Totem, combat and construction"
                + " systems are not yet active in this build.");
    }

    @Override
    public void onDisable() {
        getLogger().info("TotemOfNull disabled.");
    }
}
