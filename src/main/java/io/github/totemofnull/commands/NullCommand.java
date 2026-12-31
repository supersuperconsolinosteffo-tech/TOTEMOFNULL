package io.github.totemofnull.commands;

import io.github.totemofnull.combat.CombatManager;
import io.github.totemofnull.config.PluginSettings;
import io.github.totemofnull.construction.BuildManager;
import io.github.totemofnull.construction.BuildPlan;
import io.github.totemofnull.construction.BuildSession;
import io.github.totemofnull.construction.SchematicLoader;
import io.github.totemofnull.construction.SchematicParser;
import io.github.totemofnull.core.Army;
import io.github.totemofnull.core.ArmyManager;
import io.github.totemofnull.core.CanonicalUuid;
import io.github.totemofnull.core.Bot;
import io.github.totemofnull.core.BotState;
import io.github.totemofnull.npc.NullRank;
import io.github.totemofnull.totem.NullTotemFactory;
import io.github.totemofnull.totem.TotemIdentity;
import io.github.totemofnull.totem.VoidLinkManager;
import io.github.totemofnull.totem.VoidLinkMode;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handler for {@code /null}. Every subcommand checks its permission, requires a
 * player where needed, and resolves the sender's own army before acting.
 * There is no attack command: combat is automatic.
 */
public final class NullCommand implements CommandExecutor {

    static final String PREFIX = "§8[NULL] §f";

    private final Plugin plugin;
    private final PluginSettings settings;
    private final ArmyManager armies;
    private final CombatManager combat;
    private final BuildManager builds;
    private final SchematicLoader schematics;
    private final NullTotemFactory totems;
    private final VoidLinkManager voidLink;
    private final TotemIdentity identity;
    private final Map<UUID, Boolean> pendingBuildLock = new ConcurrentHashMap<>();

    public NullCommand(Plugin plugin, PluginSettings settings, ArmyManager armies, CombatManager combat,
                       BuildManager builds, SchematicLoader schematics, NullTotemFactory totems,
                       VoidLinkManager voidLink, TotemIdentity identity) {
        this.plugin = plugin;
        this.settings = settings;
        this.armies = armies;
        this.combat = combat;
        this.builds = builds;
        this.schematics = schematics;
        this.totems = totems;
        this.voidLink = voidLink;
        this.identity = identity;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("totemofnull.use")) {
            return fail(sender, "You do not have permission to use NULL commands.");
        }
        if (args.length == 0) {
            return usage(sender);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        return switch (sub) {
            case "spawn" -> spawn(sender, args);
            case "follow" -> mode(sender, "totemofnull.follow", BotState.FOLLOW, "Army is now following you.");
            case "guard" -> mode(sender, "totemofnull.guard", BotState.GUARD, "Army is now guarding your position.");
            case "passive" -> mode(sender, "totemofnull.passive", BotState.PASSIVE, "Army is passive: autonomous attacks are disabled.");
            case "regroup" -> regroup(sender);
            case "build" -> build(sender, args);
            case "killall" -> killAll(sender);
            case "promote" -> promote(sender, args);
            case "give" -> give(sender, args);
            case "voidlink" -> voidLinkRecall(sender, args);
            default -> usage(sender);
        };
    }

    private boolean spawn(CommandSender sender, String[] args) {
        if (!sender.hasPermission("totemofnull.spawn")) {
            return fail(sender, "Missing permission totemofnull.spawn.");
        }
        if (!(sender instanceof Player player)) {
            return fail(sender, "Only players can spawn an army.");
        }
        if (args.length < 2) {
            return fail(sender, "Usage: /null spawn <number> [soldier|general]");
        }
        int count;
        try {
            count = Integer.parseInt(args[1]);
        } catch (NumberFormatException ex) {
            return fail(sender, "The count must be a whole number.");
        }
        NullRank rank = NullRank.SOLDIER;
        if (args.length >= 3) {
            switch (args[2].toLowerCase(Locale.ROOT)) {
                case "soldier" -> rank = NullRank.SOLDIER;
                case "general" -> rank = NullRank.GENERAL;
                default -> {
                    return fail(sender, "Spawnable ranks are soldier and general. Use /null promote for higher ranks.");
                }
            }
        }
        try {
            java.util.List<Bot> created = armies.spawn(player, rank, count);
            sender.sendMessage(PREFIX + "Spawned " + created.size() + " " + rank.name().toLowerCase(Locale.ROOT) + " unit(s).");
            return true;
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return fail(sender, ex.getMessage());
        }
    }

    private boolean mode(CommandSender sender, String permission, BotState mode, String message) {
        if (!sender.hasPermission(permission)) {
            return fail(sender, "Missing permission " + permission + ".");
        }
        Optional<Army> army = ownArmy(sender);
        if (army.isEmpty()) {
            return fail(sender, "You do not command an army. Use /null spawn first.");
        }
        combat.release(army.get());
        armies.setMode(army.get(), mode);
        sender.sendMessage(PREFIX + message);
        return true;
    }

    private boolean regroup(CommandSender sender) {
        if (!sender.hasPermission("totemofnull.regroup")) {
            return fail(sender, "Missing permission totemofnull.regroup.");
        }
        Optional<Army> army = ownArmy(sender);
        if (army.isEmpty()) {
            return fail(sender, "You do not command an army.");
        }
        combat.release(army.get());
        armies.regroup(army.get());
        builds.pause(army.get());
        sender.sendMessage(PREFIX + "Regrouping. Construction is paused and can be resumed with /null build resume.");
        return true;
    }

    private static final String BUILD_USAGE =
            "Usage: /null build <schematic> [0|90|180|270] | pause | resume | cancel | status";

    private boolean build(CommandSender sender, String[] args) {
        if (!sender.hasPermission("totemofnull.build")) {
            return fail(sender, "Missing permission totemofnull.build.");
        }
        if (!(sender instanceof Player player)) {
            return fail(sender, "Only players can start a build.");
        }
        Optional<Army> army = ownArmy(sender);
        if (army.isEmpty()) {
            return fail(sender, "You do not command an army.");
        }
        if (args.length < 2) {
            return fail(sender, BUILD_USAGE);
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "resume" -> {
                return builds.resume(army.get())
                        ? msg(sender, "Construction resumed from the remaining tasks.")
                        : fail(sender, "No paused build for your army.");
            }
            case "pause" -> {
                return builds.pause(army.get())
                        ? msg(sender, "Construction paused. Builders stop and keep their remaining tasks; use '/null build resume'.")
                        : fail(sender, "No running build to pause for your army.");
            }
            case "cancel" -> {
                return builds.cancel(army.get())
                        ? msg(sender, "Construction cancelled. Placed blocks were kept; unfinished work was discarded.")
                        : fail(sender, "No build is active for your army.");
            }
            case "status" -> {
                Optional<BuildSession> s = builds.session(army.get().id());
                return s.isEmpty() ? msg(sender, "No active build.") : msg(sender, builds.describe(s.get()));
            }
            default -> {
                int rotation = 0;
                if (args.length >= 3) {
                    try {
                        rotation = Integer.parseInt(args[2]);
                    } catch (NumberFormatException ex) {
                        return fail(sender, BUILD_USAGE);
                    }
                    if (rotation != 0 && rotation != 90 && rotation != 180 && rotation != 270) {
                        return fail(sender, "Rotation must be 0, 90, 180 or 270.");
                    }
                } else if (args.length > 3) {
                    return fail(sender, BUILD_USAGE);
                }
                return startBuild(player, army.get(), args[1], rotation);
            }
        }
    }

    /**
     * Parses the schematic off the main thread, then starts the session back on the main thread. The origin is three
     * blocks in front of the leader on the leader's level, so the leader is never inside the structure.
     */
    private boolean startBuild(Player player, Army army, String name, int rotation) {
        if (pendingBuildLock.putIfAbsent(player.getUniqueId(), Boolean.TRUE) != null) {
            return fail(player, "A schematic is already being loaded for you.");
        }
        Path file;
        try {
            file = schematics.resolve(name, settings.maxSchematicBytes);
        } catch (IOException | IllegalArgumentException ex) {
            pendingBuildLock.remove(player.getUniqueId());
            return fail(player, ex.getMessage());
        }
        org.bukkit.block.BlockFace facing = player.getFacing();
        Location origin = player.getLocation().getBlock().getLocation()
                .add(facing.getModX() * 3, 0, facing.getModZ() * 3);
        String schematicName = name.endsWith(SchematicLoader.EXTENSION)
                ? name.substring(0, name.length() - SchematicLoader.EXTENSION.length()) : name;
        player.sendMessage(PREFIX + "Loading schematic '" + schematicName + "' ...");
        boolean skipAir = settings.skipAir;
        SchematicParser.Limits limits = new SchematicParser.Limits(settings.maxSchematicDimension, settings.maxSchematicBlocks);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            BuildPlan plan;
            try {
                plan = SchematicParser.parse(file, schematicName, skipAir, rotation, limits);
            } catch (IOException | RuntimeException ex) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    pendingBuildLock.remove(player.getUniqueId());
                    fail(player, "Could not read schematic: " + ex.getMessage());
                });
                return;
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                pendingBuildLock.remove(player.getUniqueId());
                if (!player.isOnline()) {
                    return;
                }
                try {
                    BuildSession session = builds.start(army, schematicName, plan, origin);
                    player.sendMessage(PREFIX + "Building '" + schematicName + "' (rotation " + rotation + "): "
                            + session.totalPlanned() + " blocks, " + plan.skippedAir() + " air skipped. Use '/null build status'.");
                } catch (IllegalStateException | IllegalArgumentException ex) {
                    fail(player, ex.getMessage());
                }
            });
        });
        return true;
    }

    private boolean killAll(CommandSender sender) {
        if (!sender.hasPermission("totemofnull.killall")) {
            return fail(sender, "Missing permission totemofnull.killall.");
        }
        Optional<Army> army = ownArmy(sender);
        if (army.isEmpty()) {
            return fail(sender, "You do not command an army.");
        }
        int removed = armies.destroyArmy(army.get());
        sender.sendMessage(PREFIX + "Removed " + removed + " unit(s). No items were dropped.");
        return true;
    }

    private boolean promote(CommandSender sender, String[] args) {
        if (!sender.hasPermission("totemofnull.promote")) {
            return fail(sender, "Missing permission totemofnull.promote.");
        }
        if (args.length < 3) {
            return fail(sender, "Usage: /null promote <unit-username> <general|commander|apex>");
        }
        Optional<Army> army = ownArmy(sender);
        if (army.isEmpty()) {
            return fail(sender, "You do not command an army.");
        }
        Optional<Bot> bot = army.get().bots().stream().filter(b -> b.username().equals(args[1])).findFirst();
        if (bot.isEmpty()) {
            return fail(sender, "No unit named '" + args[1] + "' in your army.");
        }
        NullRank target;
        try {
            target = NullRank.valueOf(args[2].toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fail(sender, "Unknown rank. Use general, commander or apex.");
        }
        if (target == NullRank.SOLDIER) {
            return fail(sender, "Units cannot be demoted to soldier.");
        }
        try {
            String newName = armies.promote(bot.get(), target);
            sender.sendMessage(PREFIX + "Promoted to " + target + ". New identity: " + newName);
            return true;
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return fail(sender, ex.getMessage());
        }
    }

    private boolean give(CommandSender sender, String[] args) {
        if (!sender.hasPermission("totemofnull.admin")) {
            return fail(sender, "Missing permission totemofnull.admin.");
        }
        if (args.length < 2) {
            return fail(sender, "Usage: /null give <player>");
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            return fail(sender, "Player '" + args[1] + "' is not online.");
        }
        return giveTotem(sender, target);
    }

    /**
     * Gives one Totem of Null bound to the target's army. A target that already holds an identified Totem of Null
     * (in any inventory slot, including the off-hand) is refused, so a give never duplicates a custom Totem.
     */
    public boolean giveTotem(CommandSender sender, Player target) {
        if (holdsNullTotem(target)) {
            return fail(sender, target.getName() + " already holds a Totem of Null; no second one was given.");
        }
        Army army = armies.getOrCreateArmy(target.getUniqueId());
        ItemStack totem = totems.create(army.id(), target.getUniqueId());
        Map<Integer, ItemStack> leftover = target.getInventory().addItem(totem);
        leftover.values().forEach(item -> target.getWorld().dropItemNaturally(target.getLocation(), item));
        target.sendMessage(PREFIX + "You received a Totem of Null bound to your army.");
        sender.sendMessage(PREFIX + "Gave a Totem of Null to " + target.getName() + ".");
        return true;
    }

    /** True when any slot of the player's inventory holds an identified Totem of Null. */
    public boolean holdsNullTotem(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (identity.isTotemOfNull(item)) {
                return true;
            }
        }
        return identity.isTotemOfNull(player.getInventory().getItemInOffHand());
    }

    /**
     * ADMIN_RECALL: {@code /null voidlink <leader-uuid>}. The army is selected only by the leader's canonical UUID.
     * Names, partial UUIDs and non-canonical spellings are rejected, so an identifier can never resolve to a different
     * army. The console may run it. Cleanup is the same {@link VoidLinkManager#trigger} path as a Totem activation.
     */
    private boolean voidLinkRecall(CommandSender sender, String[] args) {
        if (!sender.hasPermission("totemofnull.admin")) {
            return fail(sender, "Missing permission totemofnull.admin.");
        }
        if (settings.voidLinkMode != VoidLinkMode.ADMIN_RECALL) {
            return fail(sender, "The Void Link mode is not ADMIN_RECALL in the configuration.");
        }
        if (args.length != 2) {
            return fail(sender, "Usage: /null voidlink <leader-uuid>");
        }
        UUID leader = CanonicalUuid.parse(args[1]).orElse(null);
        if (leader == null) {
            return fail(sender, "'" + args[1] + "' is not a canonical leader UUID; no army was recalled.");
        }
        Optional<Army> army = armies.armyOfLeader(leader);
        if (army.isEmpty()) {
            return fail(sender, "No army is led by " + leader + "; nothing was recalled.");
        }
        int removed = voidLink.trigger(army.get(), "administrative recall by " + sender.getName());
        sender.sendMessage(PREFIX + "Void Link executed for leader " + leader + ". " + removed + " unit(s) severed.");
        return true;
    }

    private Optional<Army> ownArmy(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            return Optional.empty();
        }
        return armies.armyOfLeader(player.getUniqueId());
    }

    private boolean usage(CommandSender sender) {
        sender.sendMessage(PREFIX + "Usage: /null <spawn|follow|guard|passive|regroup|build|killall|promote|give|voidlink>");
        return true;
    }

    private boolean msg(CommandSender sender, String text) {
        sender.sendMessage(PREFIX + text);
        return true;
    }

    private boolean fail(CommandSender sender, String text) {
        sender.sendMessage("§c" + text);
        return false;
    }
}
