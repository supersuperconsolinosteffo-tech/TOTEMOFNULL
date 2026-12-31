package io.github.totemofnull.commands;

import io.github.totemofnull.construction.SchematicLoader;
import io.github.totemofnull.core.ArmyManager;
import io.github.totemofnull.npc.NullRank;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Tab completion for {@code /null}. Only offers options the sender is allowed to use. */
public final class NullCommandTabCompleter implements TabCompleter {

    /** Permission needed for each subcommand. Options the sender may not use are never offered. */
    private static final Map<String, String> PERMISSIONS = new LinkedHashMap<>();

    static {
        PERMISSIONS.put("spawn", "totemofnull.spawn");
        PERMISSIONS.put("follow", "totemofnull.follow");
        PERMISSIONS.put("guard", "totemofnull.guard");
        PERMISSIONS.put("passive", "totemofnull.passive");
        PERMISSIONS.put("regroup", "totemofnull.regroup");
        PERMISSIONS.put("build", "totemofnull.build");
        PERMISSIONS.put("killall", "totemofnull.killall");
        PERMISSIONS.put("promote", "totemofnull.promote");
        PERMISSIONS.put("give", "totemofnull.admin");
        PERMISSIONS.put("voidlink", "totemofnull.admin");
    }

    private final ArmyManager armies;
    private final SchematicLoader schematics;

    public NullCommandTabCompleter(ArmyManager armies, SchematicLoader schematics) {
        this.armies = armies;
        this.schematics = schematics;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("totemofnull.use")) {
            return List.of();
        }
        if (args.length == 1) {
            List<String> allowed = new ArrayList<>();
            for (Map.Entry<String, String> entry : PERMISSIONS.entrySet()) {
                if (sender.hasPermission(entry.getValue())) {
                    allowed.add(entry.getKey());
                }
            }
            return filter(allowed, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String needed = PERMISSIONS.get(sub);
        if (needed == null || !sender.hasPermission(needed)) {
            return List.of();
        }
        switch (sub) {
            case "spawn" -> {
                if (args.length == 2) {
                    return List.of("1", "5", "10");
                }
                if (args.length == 3) {
                    return filter(List.of("soldier", "general"), args[2]);
                }
            }
            case "build" -> {
                if (args.length == 2) {
                    List<String> options = new ArrayList<>(List.of("pause", "resume", "cancel", "status"));
                    options.addAll(schematicNames());
                    return filter(options, args[1]);
                }
                if (args.length == 3 && schematicNames().contains(args[1])) {
                    return filter(List.of("0", "90", "180", "270"), args[2]);
                }
            }
            case "promote" -> {
                if (args.length == 2 && sender instanceof Player player) {
                    List<String> names = new ArrayList<>();
                    armies.armyOfLeader(player.getUniqueId())
                            .ifPresent(a -> a.bots().forEach(b -> names.add(b.username())));
                    return filter(names, args[1]);
                }
                if (args.length == 3) {
                    return filter(List.of("general", "commander", "apex"), args[2]);
                }
            }
            case "give" -> {
                if (args.length == 2) {
                    List<String> names = new ArrayList<>();
                    Bukkit.getOnlinePlayers().forEach(p -> names.add(p.getName()));
                    return filter(names, args[1]);
                }
            }
            default -> {
            }
        }
        return List.of();
    }

    private List<String> schematicNames() {
        try {
            return schematics.list();
        } catch (IOException ex) {
            return List.of();
        }
    }

    private static List<String> filter(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
    }

}
