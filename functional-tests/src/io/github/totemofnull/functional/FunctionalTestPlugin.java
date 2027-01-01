package io.github.totemofnull.functional;

import io.github.totemofnull.TotemOfNullPlugin;
import io.github.totemofnull.config.PluginSettings;
import io.github.totemofnull.core.Army;
import io.github.totemofnull.core.ArmyManager;
import io.github.totemofnull.core.Bot;
import io.github.totemofnull.core.BotState;
import io.github.totemofnull.npc.NullNPCFactory;
import io.github.totemofnull.npc.NullNameGenerator;
import io.github.totemofnull.npc.NullRank;
import io.github.totemofnull.npc.NullSkinManager;
import io.github.totemofnull.npc.ArmorTrimSpec;
import io.github.totemofnull.sentinel.SentinelBridge;
import io.github.totemofnull.sentinel.SentinelCompatibility;
import org.bukkit.event.HandlerList;
import org.mcmonkey.sentinel.events.SentinelAttackEvent;
import org.mcmonkey.sentinel.events.SentinelChaseNewTargetEvent;
import org.mcmonkey.sentinel.events.SentinelWantsToPathEvent;
import io.github.totemofnull.totem.NullTotemFactory;
import io.github.totemofnull.totem.TotemIdentity;
import io.github.totemofnull.totem.VoidLinkMode;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.ai.Navigator;
import net.citizensnpcs.api.ai.PathStrategy;
import net.citizensnpcs.api.ai.event.NavigationCancelEvent;
import net.citizensnpcs.api.ai.event.NavigationCompleteEvent;
import net.citizensnpcs.api.ai.event.NavigationStuckEvent;
import java.util.concurrent.ConcurrentHashMap;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import net.citizensnpcs.api.trait.trait.Equipment;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.scheduler.BukkitRunnable;
import io.github.totemofnull.core.ChunkTicketManager;
import io.github.totemofnull.core.FormationLayout;
import io.github.totemofnull.npc.NullEquipmentManager;
import io.github.totemofnull.npc.WeaponPolicy;
import java.util.Arrays;
import io.github.totemofnull.construction.BuildSession;
import io.github.totemofnull.construction.BuildTaskQueue;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.nio.file.StandardCopyOption;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import org.bukkit.command.CommandSender;
import org.bukkit.permissions.Permission;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Functional test harness for TotemOfNull on a real Paper server. It has no player
 * client, so it drives the plugin's real services directly and checks the outcome in
 * the world (Citizens registry, entity health, item metadata, persisted state).
 *
 * <p>The server is started once per phase by scripts/functional-test.sh. Phase 1 creates
 * an army and stops the server. Phase 2 checks restoration after restart, runs the Void
 * Link, and stops. Phase 3 checks that the Void Link result persisted.
 *
 * <p>Every check is logged as {@code FT|phase|name|PASS|FAIL|NOT_TESTED|detail}. The
 * script treats any FAIL, or a missing completion line, as a failed run.
 */
public final class FunctionalTestPlugin extends JavaPlugin {

    private static final UUID LEADER = UUID.fromString("00000000-0000-0000-0000-00000000f00d");
    private static final String STATE_FILE = "state.txt";
    private static final String PHASE_FILE = "phase";

    private static final UUID LEADER_B = UUID.fromString("00000000-0000-0000-0000-00000000b0b0");
    private static final UUID LEADER_C = UUID.fromString("00000000-0000-0000-0000-00000000c0c0");
    private static final UUID LEADER_D = UUID.fromString("00000000-0000-0000-0000-00000000d0d0");

    private int phase;
    private int failures;
    private int checks;
    private boolean finished;
    private List<Bot> phaseOneArmyBots = new ArrayList<>();
    private Location phaseBase;
    private TotemOfNullPlugin host;
    /** Last damage event seen at MONITOR priority (after TotemOfNull's listeners), for diagnostics. */
    private volatile String lastDamageEvent = "none";

    @Override
    public void onEnable() {
        // Natural hostile spawns made the behaviour scenarios non-deterministic: CI c5b9346 and 895b702 recorded
        // dozens of NATURAL SLIME spawns around the scenario, and a slime killed the unarmoured leader. The
        // harness spawns its own combat fixtures with a non-natural reason, so only NATURAL hostiles are cancelled.
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
            public void onSpawn(org.bukkit.event.entity.CreatureSpawnEvent event) {
                if (event.getEntity() instanceof org.bukkit.entity.Enemy
                        && event.getSpawnReason() == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.NATURAL) {
                    event.setCancelled(true);
                }
            }
        }, this);
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void onDamage(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
                lastDamageEvent = "damager=" + event.getDamager().getType() + " cause=" + event.getCause()
                        + " cancelled=" + event.isCancelled() + " victim=" + event.getEntity().getType();
            }
        }, this);
        getServer().getPluginManager().registerEvents(navEvents, this);
        Plugin plugin = getServer().getPluginManager().getPlugin("TotemOfNull");
        if (!(plugin instanceof TotemOfNullPlugin tn)) {
            getLogger().severe("FT|0|setup|FAIL|TotemOfNull is not loaded");
            return;
        }
        host = tn;
        phase = readPhase();
        // TotemOfNull restores persisted state one tick after enable and Citizens finishes its own load first.
        Bukkit.getScheduler().runTaskLater(this, this::runPhase, 100L);
    }

    private int readPhase() {
        try {
            Path file = getDataFolder().toPath().resolve(PHASE_FILE);
            return Integer.parseInt(Files.readString(file, StandardCharsets.UTF_8).trim());
        } catch (IOException | NumberFormatException ex) {
            return 0;
        }
    }

    private void runPhase() {
        try {
            switch (phase) {
                case 1 -> {
                    recordRuntimeArtifacts();
                    phaseCreate();
                    phaseCommands();
                    Army armyB = phaseIsolationPhaseOne();
                    phaseChunkMovement(armyB, this::finishSuite);
                    return;
                }
                case 2 -> phaseRestoredAndVoidLink();
                case 3 -> phaseVoidLinkPersisted();
                case 4 -> {
                    phaseHostilityOff();
                    finishSuite();
                    return;
                }
                case 5 -> {
                    phaseLive();
                    return;
                }
                case 6 -> {
                    phaseBehaviour();
                    return;
                }
                case 7 -> {
                    phaseBehaviourRestart();
                    return;
                }
                case 8 -> {
                    phaseThreeArmies();
                    return;
                }
                case 9 -> {
                    phaseTotemDestroyed();
                    return;
                }
                case 10 -> {
                    phaseAdminRecall();
                    return;
                }
                case 11 -> {
                    phaseConstruction();
                    return;
                }
                case 12 -> {
                    phaseCombatLifecycle();
                    return;
                }
                case 13 -> {
                    phaseReassignLifecycle();
                    return;
                }
                case 14 -> {
                    phaseRestartSave();
                    return;
                }
                case 15 -> {
                    phaseRestartRestore();
                    return;
                }
                case 16 -> {
                    phaseFormation();
                    return;
                }
                case 17, 18, 19, 20 -> {
                    phasePrecision();
                    return;
                }
                default -> check("phase.known", false, "unknown phase " + phase);
            }
        } catch (RuntimeException | IOException ex) {
            check("phase." + phase + ".unexpected-exception", false, ex.toString());
            getLogger().severe(ex.toString());
        }
        finishSuite();
    }

    /**
     * Records the Citizens and Sentinel jars the server actually loaded: plugin version, file name and SHA-256 of the
     * file. The values come from the running plugin's code source, so the check run shows which artifacts were tested.
     */
    private void recordRuntimeArtifacts() {
        recordArtifact("Citizens", "2.0.42");
        recordArtifact("Sentinel", "2.9.4");
    }

    private void recordArtifact(String pluginName, String pinnedVersionPrefix) {
        String name = "runtime." + pluginName.toLowerCase(java.util.Locale.ROOT) + ".loaded-jar";
        org.bukkit.plugin.Plugin plugin = Bukkit.getPluginManager().getPlugin(pluginName);
        if (plugin == null) {
            notTested(name, "plugin " + pluginName + " is not loaded");
            return;
        }
        String version = plugin.getDescription().getVersion();
        String file = "unknown";
        String sha = "unknown";
        try {
            Path jar = Path.of(plugin.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
            file = jar.getFileName().toString();
            byte[] bytes = Files.readAllBytes(jar);
            sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.net.URISyntaxException | IOException | java.security.NoSuchAlgorithmException ex) {
            sha = "unreadable: " + ex;
        }
        check(name, version.contains(pinnedVersionPrefix) && !sha.startsWith("unreadable") && !"unknown".equals(sha),
                "pinned=" + pinnedVersionPrefix + " version=" + version + " file=" + file + " sha256=" + sha);
    }

    /** Prints the completion line that the script checks, then stops the server. Runs once per phase. */
    private void finishSuite() {
        if (finished) {
            return;
        }
        finished = true;
        getLogger().info("FT_SUITE_COMPLETE phase=" + phase + " failures=" + failures + " checks=" + checks);
        Bukkit.getScheduler().runTaskLater(this, () -> Bukkit.getServer().shutdown(), 20L);
    }

    // ---------------------------------------------------------------- phase 1

    private void phaseCreate() throws IOException {
        ArmyManager armies = host.armies();
        PluginSettings settings = armies.settings();
        check("restore.start.empty", armies.armies().isEmpty(), "fresh data directory expected");

        Army army = armies.getOrCreateArmy(LEADER);
        NullNPCFactory factory = new NullNPCFactory(armies.equipment(), new NullSkinManager(settings), host.sentinel(), getLogger());
        NullNameGenerator names = new NullNameGenerator(new Random(7L), settings.apexLength);
        World world = Bukkit.getWorlds().get(0);
        Location base = world.getSpawnLocation().clone().add(0.5, 0, 0.5);
        phaseBase = base;

        NullRank[] ranks = {NullRank.SOLDIER, NullRank.GENERAL, NullRank.COMMANDER};
        List<Bot> bots = new ArrayList<>();
        for (int i = 0; i < ranks.length; i++) {
            NullRank rank = ranks[i];
            String name = names.generateUnique(rank, armies.registry().takenUsernames());
            Location spot = base.clone().add(i * 2.0, 0, 0);
            NPC npc = factory.create(name, rank, false, spot);
            bots.add(armies.registry().addBot(army, UUID.randomUUID(), npc.getId(), rank, name, BotState.FOLLOW));
        }

        NPCRegistry registry = CitizensAPI.getNPCRegistry();
        StringBuilder state = new StringBuilder();
        for (Bot bot : bots) {
            NPC npc = registry.getById(bot.npcId());
            String rankName = bot.rank().name();
            check("citizens.npc.spawned." + rankName, npc != null && npc.isSpawned() && npc.getEntity() != null,
                    "npcId=" + bot.npcId());
            check("username.valid." + rankName, NullNameGenerator.isValidUsername(bot.username(), bot.rank()),
                    bot.username());
            check("ownership.registered." + rankName, armies.botOfEntity(npc.getEntity()).isPresent()
                    && armies.armyOfLeader(LEADER).map(a -> a.id().equals(army.id())).orElse(false), "army " + army.id());
            checkChestTrim(npc, bot.rank(), "equipment");
            checkNoThorns(npc, rankName);
            checkWeapon(npc, bot.rank(), "equipment");
            state.append(bot.npcId()).append('|').append(bot.rank().name()).append('|')
                    .append(bot.username()).append('\n');
        }
        // Promotion on a dedicated SOLDIER unit: the NPC's equipment and name must change, and restart must keep it.
        Bot promotee = makeUnit(armies, army, NullRank.SOLDIER, base.clone().add(6, 0, 0));
        checkWeapon(registry.getById(promotee.npcId()), NullRank.SOLDIER, "equipment.promotee.before");
        String promotedName = armies.promote(promotee, NullRank.GENERAL);
        NPC promotedNpc = registry.getById(promotee.npcId());
        check("promotion.rank-and-name", promotee.rank() == NullRank.GENERAL && promotedName.equals(promotee.username())
                && promotedNpc.getName().equals(promotedName), "rank=" + promotee.rank() + " name=" + promotedName);
        checkWeapon(promotedNpc, NullRank.GENERAL, "equipment.promotee.after");
        checkChestTrim(promotedNpc, NullRank.GENERAL, "equipment.promotee.after");
        checkNoThorns(promotedNpc, "promotee");
        state.append(promotee.npcId()).append('|').append(promotee.rank().name()).append('|')
                .append(promotee.username()).append('\n');
        state.append("army|").append(army.id()).append('\n');
        Files.writeString(getDataFolder().toPath().resolve(STATE_FILE), state.toString(), StandardCharsets.UTF_8);

        phaseOneArmyBots = bots;
        phaseFriendlyFire(bots, base);
        phaseTotemIdentity(armies, army, settings);

        // Skin: no texture or signature is configured in the test server, so no skin can be applied.
        check("skin.failure.handled", !new NullSkinManager(settings).applyFor(
                registry.getById(bots.get(0).npcId()), NullRank.SOLDIER) && registry.getById(bots.get(0).npcId()).isSpawned(),
                "unconfigured skin reports false and keeps the NPC");
        notTested("skin.black.applied", "requires skins.texture and skins.signature; no valid signed texture is available offline");
        checkSentinel(registry, bots.get(0), base);
    }

    private void phaseFriendlyFire(List<Bot> bots, Location base) {
        Bot soldier = bots.get(0);
        Bot general = bots.get(1);
        NPCRegistry registry = CitizensAPI.getNPCRegistry();
        LivingEntity victim = (LivingEntity) registry.getById(soldier.npcId()).getEntity();
        LivingEntity attacker = (LivingEntity) registry.getById(general.npcId()).getEntity();

        double before = victim.getHealth();
        victim.damage(4.0, attacker);
        check("friendly-fire.melee.blocked", victim.getHealth() == before,
                "health " + before + " -> " + victim.getHealth());

        // Projectile shot by a NULL unit must be attributed to its shooter and blocked.
        Arrow arrow = base.getWorld().spawn(base.clone().add(0, 1.5, 3), Arrow.class);
        arrow.setShooter(attacker);
        arrow.setVelocity(new Vector(0, 0, -0.1));
        String shooter = arrow.getShooter() == null ? "null" : arrow.getShooter().getClass().getSimpleName()
                + " resolvesToBot=" + host.armies().botOfEntity((Entity) arrow.getShooter()).isPresent();
        double beforeArrow = victim.getHealth();
        // Direct entity = arrow, causing entity = shooter: the same shape Paper uses for real arrow hits.
        org.bukkit.damage.DamageSource arrowHit = org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.ARROW)
                .withDirectEntity(arrow).withCausingEntity(attacker).build();
        victim.damage(4.0, arrowHit);
        check("friendly-fire.projectile.blocked", victim.getHealth() == beforeArrow,
                "health " + beforeArrow + " -> " + victim.getHealth() + "; shooter=" + shooter
                        + "; event: " + lastDamageEvent);
        arrow.remove();

        // Control: a hostile mob must still damage a NULL unit. Uses a unit that took no hit above,
        // because a successful hit starts invulnerability frames.
        LivingEntity control = (LivingEntity) registry.getById(bots.get(2).npcId()).getEntity();
        Zombie zombie = base.getWorld().spawn(base.clone().add(0, 0, 4), Zombie.class);
        zombie.setAI(false);
        double beforeZombie = control.getHealth();
        control.damage(4.0, zombie);
        check("friendly-fire.control.hostile-damages-unit", control.getHealth() < beforeZombie,
                "health " + beforeZombie + " -> " + control.getHealth());
        zombie.remove();
    }

    private void phaseTotemIdentity(ArmyManager armies, Army army, PluginSettings settings) {
        TotemIdentity identity = new TotemIdentity(host);
        NullTotemFactory factory = new NullTotemFactory(identity, settings.curseOfVanishing);
        ItemStack custom = factory.create(army.id(), LEADER);
        check("totem.custom.identified", identity.armyId(custom).map(army.id()::equals).orElse(false),
                "PDC army id matches");
        check("totem.custom.owner", identity.ownerId(custom).map(LEADER::equals).orElse(false), "owner matches");
        check("totem.vanilla.rejected", identity.armyId(new ItemStack(Material.TOTEM_OF_UNDYING)).isEmpty(),
                "vanilla Totem of Undying has no army");
        ItemStack spoof = new ItemStack(Material.TOTEM_OF_UNDYING);
        var meta = spoof.getItemMeta();
        meta.setDisplayName(custom.getItemMeta().getDisplayName());
        spoof.setItemMeta(meta);
        check("totem.name-only-spoof.rejected", identity.armyId(spoof).isEmpty(),
                "matching display name without PDC is ignored");
        check("totem.custom.is-totem-of-null", identity.isTotemOfNull(custom), "PDC identity recognized");
        // Movement between slots does not invoke any activation path in this harness; the event path is NOT_TESTED.
        check("army.ids.consistent", armies.army(army.id()).isPresent(), "army registered by id");
    }

    // ---------------------------------------------------------------- phase 2

    private void phaseRestoredAndVoidLink() throws IOException {
        ArmyManager armies = host.armies();
        List<String[]> stored = readState();
        check("restart.army.restored", armies.armyOfLeader(LEADER).isPresent(), "leader army present after restart");
        Army army = armies.armyOfLeader(LEADER).orElse(null);
        if (army == null) {
            check("void-link.skipped", false, "no army to link");
            return;
        }
        check("restart.bot-count", army.size() == stored.size() - 1,
                "expected " + (stored.size() - 1) + " found " + army.size());
        NPCRegistry registry = CitizensAPI.getNPCRegistry();
        for (String[] row : stored) {
            if (row[0].equals("army")) {
                continue;
            }
            int npcId = Integer.parseInt(row[0]);
            Bot bot = armies.registry().botByNpcId(npcId).orElse(null);
            NPC npc = registry.getById(npcId);
            String tag = row[1] + ".npc" + row[0];
            check("restart.npc.restored." + tag, bot != null && npc != null && bot.rank().name().equals(row[1])
                    && bot.username().equals(row[2]), "npcId=" + npcId + " user=" + row[2]);
            long copies = countNpcsNamed(registry, row[2]);
            check("restart.npc.no-duplicate." + tag, copies == 1, "copies=" + copies);
            if (npc != null) {
                checkChestTrim(npc, NullRank.valueOf(row[1]), "restart.equipment." + tag);
                checkWeapon(npc, NullRank.valueOf(row[1]), "restart.equipment." + tag);
                // Citizens persists traits: a restored NULL NPC must still carry no Sentinel trait.
                check("restart.npc.no-sentinel-trait." + tag, !host.sentinel().hasSentinelTrait(npc),
                        "npcId=" + npcId + " hasSentinelTrait=" + host.sentinel().hasSentinelTrait(npc));
                check("restart.npc.spawned." + tag, npc.isSpawned(), "spawned after restart; entity="
                        + (npc.getEntity() == null ? "null" : npc.getEntity().getType() + " at "
                        + npc.getEntity().getLocation().getBlockX() + "," + npc.getEntity().getLocation().getBlockY()
                        + "," + npc.getEntity().getLocation().getBlockZ()) + "; stored=" + npc.getStoredLocation());
            }
        }

        // Void Link: every unit of the army is removed from Citizens and from the registry.
        List<Integer> npcIds = stored.stream().filter(r -> !r[0].equals("army"))
                .map(r -> Integer.parseInt(r[0])).collect(Collectors.toList());
        int removed = host.voidLink().trigger(army, "functional test");
        check("void-link.removed-all", !npcIds.isEmpty() && removed == npcIds.size(),
                "removed " + removed + " of " + npcIds.size() + " persisted units");
        boolean allGone = npcIds.stream().allMatch(id -> registry.getById(id) == null);
        check("void-link.citizens-npcs-destroyed", allGone, "no Citizens NPC left for army units");
        check("void-link.army-removed", armies.armyOfLeader(LEADER).isEmpty(), "army removed from registry");
        check("void-link.repeat-is-noop", host.voidLink().trigger(army, "repeat") == 0,
                "second activation of the same army removes nothing");
        // The other-leader isolation check is live in phase 8 (three real leaders), see finalCleanup.
    }

    // ---------------------------------------------------------------- phase 3

    private void phaseVoidLinkPersisted() throws IOException {
        ArmyManager armies = host.armies();
        check("void-link.persisted.no-army", armies.armyOfLeader(LEADER).isEmpty(),
                "army absent after restart");
        NPCRegistry registry = CitizensAPI.getNPCRegistry();
        long leftovers = 0;
        for (String[] row : readState()) {
            if (!row[0].equals("army") && registry.getById(Integer.parseInt(row[0])) != null) {
                leftovers++;
            }
        }
        check("void-link.persisted.no-orphan-npcs", leftovers == 0, "orphaned NPCs: " + leftovers);
    }

    // ---------------------------------------------------------------- commands (phase 1)

    private static final Set<String> ALL_PERMISSIONS = Set.of("totemofnull.use", "totemofnull.spawn",
            "totemofnull.follow", "totemofnull.guard", "totemofnull.passive", "totemofnull.regroup",
            "totemofnull.build", "totemofnull.killall", "totemofnull.promote", "totemofnull.admin");

    /**
     * Commands are dispatched through Bukkit's command map, so the real CommandExecutor and TabCompleter run. The
     * senders are non-player CommandSenders that record their messages and answer permission checks from a set.
     * Player-only paths need a connected Player and are reported as NOT_TESTED, not simulated.
     */
    private void phaseCommands() {
        ArmyManager armies = host.armies();
        Recorder none = new Recorder(Set.of());
        Recorder basic = new Recorder(Set.of("totemofnull.use"));
        Recorder followOnly = new Recorder(Set.of("totemofnull.use", "totemofnull.follow"));
        Recorder admin = new Recorder(ALL_PERMISSIONS);

        // Bukkit sends the permission denial as an Adventure Component, which the recorder does not capture, so the
        // denial is verified by its effect: no unit is created for a sender without totemofnull.use.
        int unitsBeforeDenied = armies.registry().takenUsernames().size();
        run(none.sender(), "null spawn 1");
        check("cmd.permission.use-denied", armies.registry().takenUsernames().size() == unitsBeforeDenied,
                "units before=" + unitsBeforeDenied + " after=" + armies.registry().takenUsernames().size());
        expectMessage("cmd.permission.spawn-denied", basic, "null spawn 1", "Missing permission totemofnull.spawn");
        expectMessage("cmd.permission.build-denied", basic, "null build x", "Missing permission totemofnull.build");
        expectMessage("cmd.permission.killall-denied", basic, "null killall", "Missing permission totemofnull.killall");
        expectMessage("cmd.permission.give-denied", basic, "null give Someone", "Missing permission totemofnull.admin");
        expectMessage("cmd.usage.no-arguments", admin, "null", "Usage:");
        expectMessage("cmd.usage.unknown-subcommand", admin, "null bogus", "Usage:");
        expectMessage("cmd.spawn.requires-player", admin, "null spawn 2", "Only players can spawn");
        expectMessage("cmd.follow.requires-army", admin, "null follow", "do not command an army");
        expectMessage("cmd.guard.requires-army", admin, "null guard", "do not command an army");
        expectMessage("cmd.passive.requires-army", admin, "null passive", "do not command an army");
        expectMessage("cmd.regroup.requires-army", admin, "null regroup", "do not command an army");
        expectMessage("cmd.killall.requires-army", admin, "null killall", "do not command an army");
        expectMessage("cmd.build.requires-player", admin, "null build test", "Only players can start a build");
        expectMessage("cmd.promote.usage", admin, "null promote", "Usage: /null promote");
        expectMessage("cmd.promote.requires-army", admin, "null promote Nobody general", "do not command an army");
        expectMessage("cmd.give.usage", admin, "null give", "Usage: /null give");
        expectMessage("cmd.give.offline-target", admin, "null give NoSuchPlayerHere", "is not online");
        expectMessage("cmd.voidlink.wrong-mode", admin, "null voidlink", "not ADMIN_RECALL");

        // Real console sender: a spawn request from the console must have no effect on the world.
        int before = armies.registry().takenUsernames().size();
        run(Bukkit.getConsoleSender(), "null spawn 2");
        int after = armies.registry().takenUsernames().size();
        check("cmd.console.spawn-has-no-effect", before == after, "units before=" + before + " after=" + after);

        // Tab completion through the registered command, filtered by the sender's permissions.
        List<String> all = completions(admin, "");
        check("tab.subcommands.admin-sees-all", all.size() == 10, "offered " + all);
        List<String> follow = completions(followOnly, "");
        check("tab.subcommands.hides-unauthorized", follow.equals(List.of("follow")), "offered " + follow);
        check("tab.subcommands.basic-sees-none", completions(basic, "").isEmpty(), "offered " + completions(basic, ""));
        check("tab.give.hidden-without-admin", completions(followOnly, "give ").isEmpty(),
                "offered " + completions(followOnly, "give "));
        check("tab.promote.no-army-names-for-console", completions(admin, "promote ").isEmpty(),
                "offered " + completions(admin, "promote "));

        // Service entry point for /null give on a real Player object (a Citizens NPC is a Player instance).
        Bot unit = phaseOneArmyBots.get(0);
        Entity unitEntity = living(unit);
        if (!(unitEntity instanceof Player target)) {
            check("cmd.give.service.player-object", false, "unit entity is " + unitEntity.getType());
            return;
        }
        check("cmd.give.service.first-grant", host.commandExecutor().giveTotem(admin.sender(), target)
                && host.commandExecutor().holdsNullTotem(target), "first give to a Player object");
        int held = countNullTotems(target);
        boolean second = host.commandExecutor().giveTotem(admin.sender(), target);
        check("cmd.give.service.no-duplicate", !second && countNullTotems(target) == held && held == 1,
                "second give accepted=" + second + " totems=" + countNullTotems(target));
        // The give created an army for the NPC's UUID. It is removed again so the persisted state stays unchanged.
        armies.armyOfLeader(target.getUniqueId()).ifPresent(armies::destroyArmy);
        target.getInventory().clear();
    }

    private int countNullTotems(Player player) {
        int count = 0;
        TotemIdentity identity = new TotemIdentity(host);
        for (ItemStack item : player.getInventory().getContents()) {
            if (identity.isTotemOfNull(item)) {
                count++;
            }
        }
        return count;
    }

    private void expectMessage(String id, Recorder sender, String line, String expected) {
        sender.clear();
        run(sender.sender(), line);
        String text = sender.text();
        check(id, text.contains(expected), "line '" + line + "' -> " + (text.isEmpty() ? "no message" : text));
    }

    /**
     * Runs the registered /null PluginCommand directly. Bukkit.dispatchCommand would wrap a non-vanilla sender in a
     * vanilla command listener and reject it, so the executor is invoked on the same PluginCommand that the server
     * registered; permission checks and the TabCompleter are still the plugin's own code.
     */
    private boolean run(CommandSender sender, String line) {
        org.bukkit.command.PluginCommand command = Bukkit.getPluginCommand("null");
        if (command == null) {
            return false;
        }
        List<String> parts = List.of(line.trim().split(" "));
        String[] args = parts.subList(1, parts.size()).toArray(new String[0]);
        return command.execute(sender, "null", args);
    }

    private List<String> completions(Recorder sender, String line) {
        org.bukkit.command.PluginCommand command = Bukkit.getPluginCommand("null");
        String[] args = line.isEmpty() ? new String[]{""} : line.split(" ", -1);
        List<String> result = command == null ? List.of() : command.tabComplete(sender.sender(), "null", args);
        return result == null ? List.of() : result;
    }

    /** Non-player CommandSender that records messages and answers permission checks from a fixed set. */
    private static final class Recorder implements InvocationHandler {
        private final Set<String> permissions;
        private final List<String> messages = new ArrayList<>();
        private final CommandSender proxy;

        Recorder(Set<String> permissions) {
            this.permissions = permissions;
            this.proxy = (CommandSender) Proxy.newProxyInstance(CommandSender.class.getClassLoader(),
                    new Class<?>[]{CommandSender.class}, this);
        }

        CommandSender sender() {
            return proxy;
        }

        String text() {
            return String.join("\n", messages);
        }

        /** Forgets earlier messages so each assertion sees only the output of its own command. */
        void clear() {
            messages.clear();
        }

        @Override
        public Object invoke(Object self, Method method, Object[] args) {
            switch (method.getName()) {
                case "sendMessage" -> {
                    for (Object arg : args) {
                        if (arg instanceof String s) {
                            messages.add(s);
                        } else if (arg instanceof String[] lines) {
                            messages.addAll(List.of(lines));
                        }
                    }
                    return null;
                }
                case "hasPermission" -> {
                    Object node = args[0];
                    String name = node instanceof String s ? s : ((Permission) node).getName();
                    return permissions.contains(name);
                }
                case "getName" -> {
                    return "FunctionalTestSender";
                }
                case "isOp" -> {
                    return false;
                }
                case "getServer" -> {
                    return Bukkit.getServer();
                }
                case "equals" -> {
                    return self == args[0];
                }
                case "hashCode" -> {
                    return System.identityHashCode(self);
                }
                case "toString" -> {
                    return "FunctionalTestSender";
                }
                default -> {
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) {
                        return false;
                    }
                    if (type == int.class) {
                        return 0;
                    }
                    return null;
                }
            }
        }
    }

    // ---------------------------------------------------------------- isolation (phases 1 and 4)

    /** Phase 1 (hostility enabled): a second army with its own leader, checked against army A. */
    private Army phaseIsolationPhaseOne() {
        ArmyManager armies = host.armies();
        Army armyB = armies.getOrCreateArmy(LEADER_B);
        Location base = phaseBase;
        List<Bot> bUnits = List.of(
                makeUnit(armies, armyB, NullRank.SOLDIER, base.clone().add(0, 0, -6)),
                makeUnit(armies, armyB, NullRank.GENERAL, base.clone().add(2, 0, -6)));
        phaseIsolation(true, phaseOneArmyBots, bUnits, base);
        check("isolation.army-b.separate-army", !armyB.id().equals(armies.armyOfLeader(LEADER).orElseThrow().id()),
                "army B id " + armyB.id());
        return armyB;
    }

    /** Phase 4 (hostility disabled, config set by the script before this phase): fresh armies C and D. */
    private void phaseHostilityOff() {
        ArmyManager armies = host.armies();
        Army c = armies.getOrCreateArmy(LEADER_C);
        Army d = armies.getOrCreateArmy(LEADER_D);
        Location base = Bukkit.getWorlds().get(0).getSpawnLocation().clone().add(0.5, 0, 0.5);
        List<Bot> cUnits = List.of(
                makeUnit(armies, c, NullRank.SOLDIER, base.clone().add(0, 0, -12)),
                makeUnit(armies, c, NullRank.GENERAL, base.clone().add(2, 0, -12)),
                makeUnit(armies, c, NullRank.COMMANDER, base.clone().add(4, 0, -12)));
        List<Bot> dUnits = List.of(
                makeUnit(armies, d, NullRank.SOLDIER, base.clone().add(0, 0, -18)),
                makeUnit(armies, d, NullRank.GENERAL, base.clone().add(2, 0, -18)));
        phaseIsolation(false, cUnits, dUnits, base);
    }

    /**
     * Damage and target outcomes between armies A and B. Every damage goes through Bukkit's damage pipeline with
     * the real attacker entity, so TotemOfNull's listener decides whether it is cancelled.
     */
    private void phaseIsolation(boolean hostile, List<Bot> a, List<Bot> b, Location base) {
        ArmyManager armies = host.armies();
        String mode = hostile ? "hostility-on" : "hostility-off";
        check("isolation." + mode + ".setting", armies.settings().interArmyHostility == hostile,
                "interArmyHostility=" + armies.settings().interArmyHostility);
        LivingEntity a0 = living(a.get(0));
        LivingEntity a1 = living(a.get(1));
        LivingEntity a2 = living(a.get(2));
        LivingEntity b0 = living(b.get(0));
        LivingEntity b1 = living(b.get(1));

        double d = damageDelta(a0, a1, 4.0);
        check("isolation." + mode + ".same-army-melee.blocked", d == 0, "delta=" + d);

        d = arrowDelta(a0, a1);
        check("isolation." + mode + ".same-army-projectile.blocked", d == 0, "delta=" + d);

        d = damageDelta(a2, b0, 4.0);
        check("isolation." + mode + ".cross-army-melee." + (hostile ? "damaged" : "blocked"),
                hostile ? d > 0 : d == 0, "delta=" + d);

        d = arrowDelta(a1, b1);
        check("isolation." + mode + ".cross-army-projectile." + (hostile ? "damaged" : "blocked"),
                hostile ? d > 0 : d == 0, "delta=" + d);

        Location c1 = base.clone().add(0.5, 0, 20.5);
        d = explosionDelta(a0, a1, c1);
        check("isolation." + mode + ".same-army-explosion.blocked", d == 0, "delta=" + d);

        Location c2 = base.clone().add(0.5, 0, 40.5);
        d = explosionDelta(a2, b1, c2);
        check("isolation." + mode + ".cross-army-explosion." + (hostile ? "damaged" : "blocked"),
                hostile ? d > 0 : d == 0, "delta=" + d);

        // Control: a hostile zombie is not a NULL entity and always damages a unit.
        Zombie zombie = base.getWorld().spawn(base.clone().add(0.5, 0, -24.5), Zombie.class);
        zombie.setAI(false);
        d = damageDelta(a2, zombie, 4.0);
        check("isolation." + mode + ".hostile-zombie.damages-unit", d > 0, "delta=" + d);
        zombie.remove();
    }

    private LivingEntity living(Bot bot) {
        NPC npc = CitizensAPI.getNPCRegistry().getById(bot.npcId());
        if (npc == null || npc.getEntity() == null) {
            throw new IllegalStateException("unit " + bot.username() + " has no spawned entity");
        }
        return (LivingEntity) npc.getEntity();
    }

    /** Melee-style hit with the attacker as damager. Returns health lost by the victim. */
    private double damageDelta(LivingEntity victim, Entity attacker, double amount) {
        victim.setNoDamageTicks(0);
        double before = victim.getHealth();
        victim.damage(amount, attacker);
        return before - victim.getHealth();
    }

    /** Arrow shot by {@code shooter}, resolved through the projectile shooter like a real arrow hit. */
    private double arrowDelta(LivingEntity victim, LivingEntity shooter) {
        Arrow arrow = victim.getWorld().spawn(victim.getLocation().add(0, 1.5, 3), Arrow.class);
        arrow.setShooter(shooter);
        DamageSource source = DamageSource.builder(DamageType.ARROW)
                .withDirectEntity(arrow).withCausingEntity(shooter).build();
        victim.setNoDamageTicks(0);
        double before = victim.getHealth();
        victim.damage(4.0, source);
        double delta = before - victim.getHealth();
        arrow.remove();
        return delta;
    }

    /** Explosion sourced by {@code source} next to {@code victim}. Returns health lost by the victim. */
    private double explosionDelta(LivingEntity victim, LivingEntity source, Location center) {
        teleport(victim, center);
        teleport(source, center.clone().add(2, 0, 0));
        victim.setNoDamageTicks(0);
        double before = victim.getHealth();
        center.getWorld().createExplosion(center, 1.0f, false, false, source);
        return before - victim.getHealth();
    }

    private static void teleport(Entity entity, Location to) {
        to.getChunk().load(true);
        entity.teleport(to);
    }

    private Bot makeUnit(ArmyManager armies, Army army, NullRank rank, Location spot) {
        NullNPCFactory factory = new NullNPCFactory(armies.equipment(), new NullSkinManager(armies.settings()), host.sentinel(), getLogger());
        NullNameGenerator names = new NullNameGenerator(new Random(System.nanoTime()), armies.settings().apexLength);
        String name = names.generateUnique(rank, armies.registry().takenUsernames());
        NPC npc = factory.create(name, rank, false, spot);
        return armies.registry().addBot(army, UUID.randomUUID(), npc.getId(), rank, name, BotState.FOLLOW);
    }

    // ---------------------------------------------------------------- chunk tickets (phase 1)

    /**
     * A unit is spawned in chunk (18,0), moved by teleport to chunk (20,0), then its army is deleted. Tickets are
     * checked on the server's chunks after each step. Steps wait on the plugin's own refresh, with a bounded timeout.
     */
    private void phaseChunkMovement(Army armyB, Runnable done) {
        ArmyManager armies = host.armies();
        TotemOfNullPlugin tn = host;
        World world = phaseBase.getWorld();
        Location spot = new Location(world, 300.5, phaseBase.getY(), 0.5);
        spot.getChunk().load(true);
        Bot mover = makeUnit(armies, armyB, NullRank.SOLDIER, spot);
        NPC npc = CitizensAPI.getNPCRegistry().getById(mover.npcId());
        waitTicks(() -> tn.tickets().holds(mover.id()), 100, () -> {
            ChunkTicketManager.ChunkKey first = tn.tickets().chunkOf(mover.id());
            check("chunk.ticket.held-at-spawn-chunk", first != null && first.x() == 18 && first.z() == 0,
                    "held=" + first);
            Chunk c18 = world.getChunkAt(18, 0);
            check("chunk.spawn-chunk.force-loaded", c18.isLoaded() && c18.isForceLoaded() && hasPluginTicket(c18),
                    "forceLoaded=" + c18.isForceLoaded() + " pluginTicket=" + hasPluginTicket(c18));

            Location dest = new Location(world, 320.5, phaseBase.getY(), 0.5);
            teleport(npc.getEntity(), dest);
            waitTicks(() -> {
                ChunkTicketManager.ChunkKey k = tn.tickets().chunkOf(mover.id());
                return k != null && k.x() == 20 && k.z() == 0;
            }, 100, () -> {
                ChunkTicketManager.ChunkKey now = tn.tickets().chunkOf(mover.id());
                check("chunk.ticket.moved-to-new-chunk", now != null && now.x() == 20 && now.z() == 0, "now=" + now);
                Chunk c20 = world.getChunkAt(20, 0);
                check("chunk.new-chunk.force-loaded", c20.isForceLoaded() && hasPluginTicket(c20),
                        "forceLoaded=" + c20.isForceLoaded() + " pluginTicket=" + hasPluginTicket(c20));
                Chunk old = world.getChunkAt(18, 0);
                check("chunk.old-chunk.ticket-removed", !old.isForceLoaded() && !hasPluginTicket(old),
                        "forceLoaded=" + old.isForceLoaded() + " pluginTicket=" + hasPluginTicket(old));
                Chunk between = world.getChunkAt(19, 0);
                check("chunk.untouched-chunk.no-ticket", !hasPluginTicket(between), "chunk 19 was never occupied");

                armies.destroyArmy(armyB);
                check("chunk.ticket.released-on-army-deletion",
                        !tn.tickets().holds(mover.id()) && !hasPluginTicket(c20) && !c20.isForceLoaded(),
                        "held=" + tn.tickets().holds(mover.id()) + " pluginTicket=" + hasPluginTicket(c20));
                check("chunk.npc.removed-on-army-deletion",
                        CitizensAPI.getNPCRegistry().getById(mover.npcId()) == null, "npcId=" + mover.npcId());
                done.run();
            });
        });
    }

    private boolean hasPluginTicket(Chunk chunk) {
        return chunk.getPluginChunkTickets().contains(host);
    }

    /** Runs {@code then} on the main thread once {@code condition} holds, or after {@code maxTicks}. */
    private void waitTicks(BooleanSupplier condition, int maxTicks, Runnable then) {
        waitTicksOutcome(condition, maxTicks, ignored -> then.run());
    }

    /** Polls {@code condition} every 2 ticks for at most {@code maxTicks}; {@code then} gets whether it became true. */
    private void waitTicksOutcome(BooleanSupplier condition, int maxTicks, Consumer<Boolean> then) {
        new BukkitRunnable() {
            private int elapsed;

            @Override
            public void run() {
                elapsed += 2;
                boolean met = condition.getAsBoolean();
                if (met || elapsed >= maxTicks) {
                    cancel();
                    try {
                        then.accept(met);
                    } catch (RuntimeException ex) {
                        check("async.unexpected-exception", false, ex.toString());
                        finishSuite();
                    }
                }
            }
        }.runTaskTimer(this, 2L, 2L);
    }

    // ---------------------------------------------------------------- helpers

    private List<String[]> readState() throws IOException {
        List<String[]> rows = new ArrayList<>();
        for (String line : Files.readAllLines(getDataFolder().toPath().resolve(STATE_FILE), StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                rows.add(line.split("\\|"));
            }
        }
        return rows;
    }

    private static long countNpcsNamed(NPCRegistry registry, String name) {
        long count = 0;
        for (NPC npc : registry) {
            if (npc.getName().equals(name)) {
                count++;
            }
        }
        return count;
    }

    private void checkChestTrim(NPC npc, NullRank rank, String idPrefix) {
        ItemStack chest = npc.getOrAddTrait(Equipment.class).get(Equipment.EquipmentSlot.CHESTPLATE);
        String expectedMaterial = switch (rank) {
            case GENERAL -> "redstone";
            case COMMANDER -> "amethyst";
            case APEX -> "quartz";
            default -> "netherite";
        };
        ArmorTrim trim = chest != null && chest.getItemMeta() instanceof ArmorMeta meta ? meta.getTrim() : null;
        boolean ok = chest != null && chest.getType() == Material.NETHERITE_CHESTPLATE && trim != null
                && trim.getMaterial().getKey().getKey().equals(expectedMaterial)
                && trim.getPattern().getKey().getKey().equals(ArmorTrimSpec.PATTERN.toLowerCase());
        check(idPrefix + ".chest-trim." + rank.name(), ok, "expected netherite armor, trim " + expectedMaterial + "/flow");
    }

    /** One expected item: its material and enchantment levels by key. */
    private record ExpectedItem(Material material, Map<String, Integer> levels) {
    }

    /**
     * Checks the real NPC hand items against the expected rank loadout. The expectations are written out here,
     * independently of {@link WeaponPolicy}, so a wrong policy value is caught by this live check.
     */
    private void checkWeapon(NPC npc, NullRank rank, String idPrefix) {
        ExpectedItem hand;
        switch (rank) {
            case SOLDIER -> hand = new ExpectedItem(Material.NETHERITE_SWORD, Map.of("sharpness", 3));
            case GENERAL -> hand = new ExpectedItem(Material.NETHERITE_SWORD,
                    Map.of("sharpness", 5, "fire_aspect", 2, "sweeping_edge", 3));
            case COMMANDER -> hand = new ExpectedItem(Material.NETHERITE_AXE, Map.of("sharpness", 5));
            default -> hand = new ExpectedItem(Material.NETHERITE_SWORD,
                    Map.of("sharpness", 5, "fire_aspect", 2, "sweeping_edge", 3));
        }
        ExpectedItem shield = new ExpectedItem(Material.SHIELD,
                rank == NullRank.SOLDIER ? Map.of("unbreaking", 2) : Map.of("unbreaking", 3));
        Equipment equipment = npc.getOrAddTrait(Equipment.class);
        ItemStack handItem = equipment.get(Equipment.EquipmentSlot.HAND);
        ItemStack offItem = equipment.get(Equipment.EquipmentSlot.OFF_HAND);
        StringBuilder problems = new StringBuilder();
        compareItem("hand", handItem, hand, problems);
        compareItem("offhand", offItem, shield, problems);
        check(idPrefix + ".weapon." + rank.name(), problems.length() == 0,
                problems.length() == 0 ? "hand=" + handItem.getType() + " offhand=" + offItem.getType()
                        : problems.toString());
    }

    private static void compareItem(String slot, ItemStack item, ExpectedItem expected, StringBuilder problems) {
        if (item == null || item.getType() != expected.material()) {
            problems.append(slot).append(" expected ").append(expected.material()).append(" got ")
                    .append(item == null ? "empty" : item.getType().name()).append("; ");
            return;
        }
        for (Map.Entry<String, Integer> want : expected.levels().entrySet()) {
            int got = item.getEnchantments().entrySet().stream()
                    .filter(e -> e.getKey().getKey().getKey().equals(want.getKey()))
                    .mapToInt(Map.Entry::getValue).findFirst().orElse(0);
            if (got != want.getValue()) {
                problems.append(slot).append(' ').append(want.getKey()).append(" expected ").append(want.getValue())
                        .append(" got ").append(got).append("; ");
            }
        }
    }

    private void checkNoThorns(NPC npc, String rankName) {
        Equipment equipment = npc.getOrAddTrait(Equipment.class);
        boolean thorns = false;
        for (Equipment.EquipmentSlot slot : new Equipment.EquipmentSlot[]{Equipment.EquipmentSlot.HELMET,
                Equipment.EquipmentSlot.CHESTPLATE, Equipment.EquipmentSlot.LEGGINGS, Equipment.EquipmentSlot.BOOTS}) {
            ItemStack piece = equipment.get(slot);
            if (piece != null) {
                thorns |= piece.getEnchantments().keySet().stream()
                        .anyMatch(e -> e.getKey().getKey().equals("thorns"));
            }
        }
        check("equipment.no-thorns." + rankName, !thorns, thorns ? "Thorns found on armor" : "no Thorns on any armor piece");
    }

    // ---------------------------------------------------------------- live player (phase 5)

    /**
     * Phase 5 runs against a real client. scripts/ci/test-player joins over the network as BOT_NAME, so the server
     * creates a genuine Player. The harness drives the client through bot-cmd.json and reads bot-ack.json. Every
     * gameplay assertion is taken from server-side state: Bukkit damage events, entity health, army and Citizens
     * registries. The client's own acknowledgement is only used as evidence that the action was sent.
     */
    private static final String BOT_NAME = "FtLeader";
    private static final Pattern ACK_ID = Pattern.compile("\"id\":(\\d+)");
    private static final Pattern ACK_OK = Pattern.compile("\"ok\":(true|false)");
    private static final Pattern ACK_DETAIL = Pattern.compile("\"detail\":\"((?:[^\"\\\\]|\\\\.)*)\"");

    private record BotAck(long id, boolean ok, String detail, String raw) {}

    /** One damage event as seen by a MONITOR listener, including cancelled events. */
    private record DamageRecord(UUID damager, boolean fromUnit, boolean fromLeader, UUID victim,
                                boolean cancelled, double amount) {}

    private int botCommandId;
    private final List<DamageRecord> damageLog = new ArrayList<>();
    /** "playerUuid|HAND|cancelled" for every EntityResurrectEvent, in order. */
    private final List<String> resurrectLog = new ArrayList<>();

    /** Every damage event to the scenario leader and every death, so a lost leader can be attributed to its cause. */
    private final class LeaderDeathRecorder implements Listener {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
        public void onDamage(org.bukkit.event.entity.EntityDamageEvent event) {
            if (!(event.getEntity() instanceof Player p) || !p.getName().equals(BOT_NAME)) {
                return;
            }
            String by = event instanceof EntityDamageByEntityEvent be
                    ? " by " + be.getDamager().getType() + "/" + be.getDamager().getName() : "";
            leaderDamageLog.add("tick" + Bukkit.getCurrentTick() + " " + event.getCause() + " "
                    + fmt(event.getFinalDamage()) + by + (event.isCancelled() ? " cancelled" : ""));
        }

        @EventHandler
        public void onDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
            if (event.getEntity().getName().equals(BOT_NAME)) {
                leaderDeaths++;
                leaderLifecycle.add("tick" + Bukkit.getCurrentTick() + " DEATH");
                getLogger().warning("FT leader death #" + leaderDeaths + " at tick " + Bukkit.getCurrentTick());
            }
        }

        /** Teleports of the leader with their cause: a jump with no death must be a teleport, respawn or reconnect. */
        @EventHandler
        public void onTeleport(org.bukkit.event.player.PlayerTeleportEvent event) {
            if (event.getPlayer().getName().equals(BOT_NAME)) {
                leaderLifecycle.add("tick" + Bukkit.getCurrentTick() + " TELEPORT cause=" + event.getCause()
                        + " from=" + fmt(event.getFrom().getX()) + "," + fmt(event.getFrom().getZ())
                        + " to=" + fmt(event.getTo().getX()) + "," + fmt(event.getTo().getZ()));
            }
        }

        @EventHandler
        public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent event) {
            if (event.getPlayer().getName().equals(BOT_NAME)) {
                leaderLifecycle.add("tick" + Bukkit.getCurrentTick() + " RESPAWN");
            }
        }

        /** Hostile mobs spawned near the behaviour scenario, with their spawn reason: names what attacked the leader. */
        @EventHandler
        public void onSpawn(org.bukkit.event.entity.CreatureSpawnEvent event) {
            if (event.getEntity() instanceof org.bukkit.entity.Enemy
                    && event.getLocation().getX() > -200 && event.getLocation().getX() < 300) {
                hostileSpawnCount++;
                if (hostileSpawns.size() < 12) {
                    hostileSpawns.add("tick" + Bukkit.getCurrentTick() + " " + event.getEntityType() + " "
                            + event.getSpawnReason() + " at=" + fmt(event.getLocation().getX()) + ","
                            + fmt(event.getLocation().getZ()) + (event.isCancelled() ? " cancelled" : ""));
                }
            }
        }

        @EventHandler
        public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) {
            if (event.getPlayer().getName().equals(BOT_NAME)) {
                leaderLifecycle.add("tick" + Bukkit.getCurrentTick() + " JOIN");
            }
        }

        @EventHandler
        public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
            if (event.getPlayer().getName().equals(BOT_NAME)) {
                leaderLifecycle.add("tick" + Bukkit.getCurrentTick() + " QUIT");
            }
        }
    }

    private int leaderDeaths;
    private final List<String> leaderDamageLog = new ArrayList<>();
    private final List<String> leaderLifecycle = new ArrayList<>();
    private final List<String> hostileSpawns = new ArrayList<>();
    private int hostileSpawnCount;

    private final class LiveDamageRecorder implements Listener {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
        public void onDamage(EntityDamageByEntityEvent event) {
            Entity damager = event.getDamager();
            boolean fromLeader = damager instanceof Player p && p.getName().equals(BOT_NAME);
            boolean fromUnit = host.armies().botOfEntity(damager).isPresent();
            damageLog.add(new DamageRecord(damager.getUniqueId(), fromUnit, fromLeader,
                    event.getEntity().getUniqueId(), event.isCancelled(), event.getFinalDamage()));
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
        public void onResurrect(EntityResurrectEvent event) {
            resurrectLog.add(event.getEntity().getUniqueId() + "|" + event.getHand() + "|" + event.isCancelled());
        }
    }

    private long countDamage(java.util.function.Predicate<DamageRecord> filter) {
        return damageLog.stream().filter(filter).count();
    }

    private Path controlFile(String name) {
        return getDataFolder().toPath().resolve(name);
    }

    /** Writes one command for the client (atomic rename) and returns its id. */
    private long sendBot(String action, String extraJson) throws IOException {
        return sendCommand(getDataFolder().toPath(), action, extraJson);
    }

    /** Writes one command into a client's control directory. Ids are unique across the whole suite. */
    private long sendCommand(Path dir, String action, String extraJson) throws IOException {
        long id = ++botCommandId;
        String json = "{\"id\":" + id + ",\"action\":\"" + action + "\"" + extraJson + "}";
        Path file = dir.resolve("bot-cmd.json");
        Path tmp = dir.resolve("bot-cmd.json.tmp");
        Files.writeString(tmp, json, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return id;
    }

    private BotAck readAck() {
        return readAckFrom(getDataFolder().toPath());
    }

    private BotAck readAckFrom(Path dir) {
        try {
            String raw = Files.readString(dir.resolve("bot-ack.json"), StandardCharsets.UTF_8);
            Matcher id = ACK_ID.matcher(raw);
            Matcher ok = ACK_OK.matcher(raw);
            Matcher detail = ACK_DETAIL.matcher(raw);
            if (!id.find() || !ok.find()) {
                return null;
            }
            String text = detail.find() ? detail.group(1) : "";
            return new BotAck(Long.parseLong(id.group(1)), Boolean.parseBoolean(ok.group(1)), text, raw);
        } catch (IOException | NumberFormatException ex) {
            return null;
        }
    }

    /** Waits for the client's acknowledgement of command {@code id}. A missing ack fails the named check. */
    private void awaitAck(long id, int maxTicks, String checkName, Consumer<BotAck> then) {
        awaitAckFrom(getDataFolder().toPath(), id, maxTicks, checkName, then);
    }

    private void awaitAckFrom(Path dir, long id, int maxTicks, String checkName, Consumer<BotAck> then) {
        waitTicks(() -> {
            BotAck a = readAckFrom(dir);
            return a != null && a.id() == id;
        }, maxTicks, () -> {
            BotAck a = readAckFrom(dir);
            if (a == null || a.id() != id) {
                check(checkName, false, "no acknowledgement for command " + id + " within " + maxTicks + " ticks");
                finishSuite();
                return;
            }
            then.accept(a);
        });
    }

    private void phaseLive() {
        Bukkit.getPluginManager().registerEvents(new LiveDamageRecorder(), this);
        try {
            Files.deleteIfExists(controlFile("bot-ack.json"));
            Files.deleteIfExists(controlFile("bot-cmd.json"));
        } catch (IOException ex) {
            check("live.control-files.reset", false, ex.toString());
            finishSuite();
            return;
        }
        // 120 seconds for the client to join (the script starts it once the port is open).
        waitTicks(() -> Bukkit.getPlayerExact(BOT_NAME) != null, 2400, () -> {
            Player bot = Bukkit.getPlayerExact(BOT_NAME);
            check("live.bot.joined-as-real-player", bot != null, bot == null
                    ? "no client named " + BOT_NAME + " joined within 120 s"
                    : "Player " + bot.getName() + " uuid=" + bot.getUniqueId() + " gameMode=" + bot.getGameMode());
            if (bot == null) {
                finishSuite();
                return;
            }
            bot.setOp(true);
            check("live.bot.op-granted", bot.isOp() && bot.hasPermission("totemofnull.spawn"),
                    "op=" + bot.isOp() + " spawnPermission=" + bot.hasPermission("totemofnull.spawn"));
            bot.getInventory().setItem(0, new ItemStack(Material.DIAMOND_SWORD));
            bot.getInventory().setHeldItemSlot(0);
            waitTicks(() -> false, 40, () -> liveClientSeesInventory(bot));
        });
    }

    private void liveClientSeesInventory(Player bot) {
        try {
            long id = sendBot("status", "");
            awaitAck(id, 200, "live.bot.client-sees-inventory", ack -> {
                boolean seen = ack.raw().contains("\"heldItem\":\"diamond_sword\"");
                check("live.bot.client-sees-inventory", seen, "client view: " + abbreviate(ack.raw()));
                liveSpawnByChat(bot);
            });
        } catch (IOException ex) {
            check("live.bot.client-sees-inventory", false, ex.toString());
            finishSuite();
        }
    }

    /** The client types a real chat command; the server executes it through the plugin's command handler. */
    private void liveSpawnByChat(Player bot) {
        ArmyManager armies = host.armies();
        UUID leaderId = bot.getUniqueId();
        try {
            long id = sendBot("chat", ",\"text\":\"/null spawn 2 soldier\"");
            awaitAck(id, 100, "live.command.spawn-chat-sent", ack -> waitTicks(
                    () -> armies.armyOfLeader(leaderId).map(a -> a.bots().size() >= 2).orElse(false), 400, () -> {
                        Optional<Army> army = armies.armyOfLeader(leaderId);
                        int units = army.map(a -> a.bots().size()).orElse(0);
                        boolean spawned = army.isPresent() && army.get().bots().stream().allMatch(b -> {
                            NPC npc = CitizensAPI.getNPCRegistry().getById(b.npcId());
                            return npc != null && npc.isSpawned();
                        });
                        check("live.command.spawn-via-client-chat", units == 2 && spawned,
                                "units=" + units + " allSpawnedInCitizens=" + spawned);
                        if (army.isEmpty()) {
                            finishSuite();
                            return;
                        }
                        liveLeaderAttack(bot, army.get());
                    }));
        } catch (IOException ex) {
            check("live.command.spawn-via-client-chat", false, ex.toString());
            finishSuite();
        }
    }

    /** The leader attacks a hostile zombie with real attack packets; the army must assist. */
    private void liveLeaderAttack(Player bot, Army army) {
        ArmyManager armies = host.armies();
        UUID leaderId = bot.getUniqueId();
        Zombie zombie = bot.getWorld().spawn(bot.getLocation().add(2, 0, 0), Zombie.class, z -> {
            z.setAI(false);
            z.setPersistent(true);
            z.setMaxHealth(200.0);
            z.setHealth(200.0);
        });
        sendLeaderAttack(bot, army, zombie, 1);
    }

    /** Client attack attempts allowed while the client has not yet received the zombie's spawn packet. */
    private static final int CLIENT_SIGHT_ATTEMPTS = 5;

    /**
     * Sends the client's attack command. The client can attack only a mob it has already received. The spawn packet
     * may still be in flight when the command arrives, so a "no entity" reply is retried a bounded number of times,
     * 20 ticks apart. Any other failure is reported at once.
     */
    private void sendLeaderAttack(Player bot, Army army, Zombie zombie, int attempt) {
        ArmyManager armies = host.armies();
        UUID leaderId = bot.getUniqueId();
        UUID zombieId = zombie.getUniqueId();
        try {
            long id = sendBot("attackNearest", ",\"target\":\"zombie\",\"times\":3,\"range\":3.5,\"intervalMs\":700");
            awaitAck(id, 600, "live.bot.client-attack-sent", ack -> {
                if (!ack.ok() && attempt < CLIENT_SIGHT_ATTEMPTS && ack.detail().contains("no entity named zombie")) {
                    waitTicks(() -> false, 20, () -> sendLeaderAttack(bot, army, zombie, attempt + 1));
                    return;
                }
                check("live.bot.client-attack-sent", ack.ok(), ack.detail() + " attempt=" + attempt);
                waitTicks(() -> countDamage(r -> r.fromLeader() && !r.cancelled() && r.victim().equals(zombieId)) > 0,
                        200, () -> {
                            long leaderHits = countDamage(r -> r.fromLeader() && !r.cancelled() && r.victim().equals(zombieId));
                            check("live.combat.leader-melee-damages-hostile", leaderHits > 0 && zombie.getHealth() < 200.0,
                                    "leaderHits=" + leaderHits + " zombieHealth=" + zombie.getHealth());
                            waitTicks(() -> countDamage(r -> r.fromUnit() && !r.cancelled() && r.victim().equals(zombieId)) > 0,
                                    300, () -> {
                                        long unitHits = countDamage(r -> r.fromUnit() && !r.cancelled() && r.victim().equals(zombieId));
                                        check("live.combat.units-assist-leader", unitHits > 0,
                                                "unitHits=" + unitHits + " zombieHealth=" + zombie.getHealth());
                                        long friendly = countDamage(r -> r.fromUnit() && !r.cancelled() && r.victim().equals(leaderId));
                                        check("live.combat.no-unit-damage-to-leader", friendly == 0, "unit hits on leader=" + friendly);
                                        zombie.remove();
                                        waitTicks(() -> armies.armyOfLeader(leaderId).map(a -> a.target() == null).orElse(false), 200, () -> {
                                            boolean cleared = armies.armyOfLeader(leaderId).map(a -> a.target() == null).orElse(false);
                                            check("live.combat.released-when-target-removed", cleared,
                                                    "armyTarget=" + armies.armyOfLeader(leaderId).map(Army::target).orElse(null));
                                            boolean idle = army.bots().stream().noneMatch(b -> b.state() == BotState.COMBAT);
                                            check("live.combat.units-stop-pursuing", idle, "units still in COMBAT="
                                                    + army.bots().stream().filter(b -> b.state() == BotState.COMBAT).count());
                                            liveDefense(bot, army);
                                        });
                                    });
                        });
            });
        } catch (IOException ex) {
            check("live.bot.client-attack-sent", false, ex.toString());
            finishSuite();
        }
    }

    /**
     * A hostile mob damages the leader through the real damage API (Entity source, so the event carries the zombie as
     * damager). The army must defend: its units must damage the attacker.
     */
    private void liveDefense(Player bot, Army army) {
        Zombie attacker = bot.getWorld().spawn(bot.getLocation().add(-2, 0, 0), Zombie.class, z -> {
            z.setAI(false);
            z.setPersistent(true);
        });
        UUID attackerId = attacker.getUniqueId();
        bot.damage(4.0, attacker);
        waitTicks(() -> countDamage(r -> r.victim().equals(bot.getUniqueId()) && r.damager().equals(attackerId)) > 0, 40, () -> {
            long received = countDamage(r -> r.victim().equals(bot.getUniqueId()) && r.damager().equals(attackerId) && !r.cancelled());
            check("live.defense.leader-damaged-by-hostile", received > 0, "events=" + received);
            waitTicks(() -> countDamage(r -> r.fromUnit() && !r.cancelled() && r.victim().equals(attackerId)) > 0, 300, () -> {
                long defense = countDamage(r -> r.fromUnit() && !r.cancelled() && r.victim().equals(attackerId));
                check("live.defense.units-defend-leader", defense > 0,
                        "unit hits on attacker=" + defense + " attackerHealth=" + attacker.getHealth());
                attacker.remove();
                liveRankAndPermissions(bot, army);
            });
        });
    }

    /** Deop the client, then send spawn commands it no longer has permission for. Units must not change. */
    private void liveRankAndPermissions(Player bot, Army army) {
        ArmyManager armies = host.armies();
        UUID leaderId = bot.getUniqueId();
        int before = army.bots().size();
        bot.setOp(false);
        try {
            long denied = sendBot("chat", ",\"text\":\"/null spawn 1 soldier\"");
            awaitAck(denied, 100, "live.command.permission-denied-via-client", ack -> waitTicks(() -> false, 60, () -> {
                int after = armies.armyOfLeader(leaderId).map(a -> a.bots().size()).orElse(-1);
                check("live.command.permission-denied-via-client", after == before,
                        "units before=" + before + " after=" + after);
                bot.setOp(true);
                try {
                    long invalid = sendBot("chat", ",\"text\":\"/null spawn abc soldier\"");
                    awaitAck(invalid, 100, "live.command.invalid-count-via-client", ack2 -> waitTicks(() -> false, 60, () -> {
                        int again = armies.armyOfLeader(leaderId).map(a -> a.bots().size()).orElse(-1);
                        check("live.command.invalid-count-via-client", again == before,
                                "units before=" + before + " after=" + again);
                        liveTotem(bot, army);
                    }));
                } catch (IOException ex) {
                    check("live.command.invalid-count-via-client", false, ex.toString());
                    finishSuite();
                }
            }));
        } catch (IOException ex) {
            check("live.command.permission-denied-via-client", false, ex.toString());
            finishSuite();
        }
    }

    /**
     * Totem activation through the real resurrection path. A vanilla Totem of Undying pops normally and must not start
     * a Void Link. Moving the bound Totem between inventory slots must not start one either. A lethal hit taken with the
     * bound Totem in the off-hand must fire one EntityResurrectEvent, which must void the army exactly once.
     */
    private void liveTotem(Player bot, Army army) {
        ArmyManager armies = host.armies();
        UUID leaderId = bot.getUniqueId();
        TotemIdentity identity = new TotemIdentity(host);
        List<Bot> units = List.copyOf(army.bots());
        // Setup: the bound Totem is given through the same admin path a player would use. Its own activation is checked below.
        boolean given = host.commandExecutor().giveTotem(Bukkit.getConsoleSender(), bot);
        check("live.totem.bound-totem-given", given && identity.isTotemOfNull(firstTotem(bot, identity)),
                "giveTotem returned " + given);
        bot.getInventory().setItemInOffHand(new ItemStack(Material.TOTEM_OF_UNDYING));
        int vanillaBefore = resurrectLog.size();
        waitTicks(() -> false, 10, () -> {
            bot.damage(1000.0);
            waitTicks(() -> resurrectLog.size() > vanillaBefore, 100, () -> {
                boolean vanillaPopped = resurrectLog.size() > vanillaBefore
                        && bot.getInventory().getItemInOffHand().getType() != Material.TOTEM_OF_UNDYING;
                check("live.totem.vanilla-popped-normally", vanillaPopped && !bot.isDead(),
                        "resurrectEvents=" + resurrectLog.size() + " offHand=" + bot.getInventory().getItemInOffHand().getType()
                                + " dead=" + bot.isDead());
                waitTicks(() -> false, 40, () -> {
                    int unitsNow = armies.armyOfLeader(leaderId).map(a -> a.bots().size()).orElse(-1);
                    check("live.totem.vanilla-does-not-void-link", unitsNow == units.size() && armies.armyOfLeader(leaderId).isPresent(),
                            "units before=" + units.size() + " after=" + unitsNow);
                    liveTotemSlotMovement(bot, army, units, identity);
                });
            });
        });
    }

    private ItemStack firstTotem(Player bot, TotemIdentity identity) {
        for (ItemStack item : bot.getInventory().getContents()) {
            if (identity.isTotemOfNull(item)) {
                return item;
            }
        }
        return null;
    }

    private void liveTotemSlotMovement(Player bot, Army army, List<Bot> units, TotemIdentity identity) {
        ArmyManager armies = host.armies();
        UUID leaderId = bot.getUniqueId();
        int found = -1;
        for (int i = 0; i < bot.getInventory().getSize(); i++) {
            if (identity.isTotemOfNull(bot.getInventory().getItem(i))) {
                found = i;
                break;
            }
        }
        if (found < 0) {
            check("live.totem.bound-totem-in-inventory", false, "no bound Totem of Null in the client's inventory");
            liveQuit(bot, army);
            return;
        }
        final int slot = found;
        ItemStack totem = bot.getInventory().getItem(slot).clone();
        // slot -> off-hand -> slot 5 -> original slot: every move is a real inventory change.
        bot.getInventory().setItem(slot, null);
        bot.getInventory().setItemInOffHand(totem);
        bot.getInventory().setItemInOffHand(null);
        bot.getInventory().setItem(5, totem);
        bot.getInventory().setItem(5, null);
        bot.getInventory().setItem(slot, totem);
        waitTicks(() -> false, 40, () -> {
            boolean intact = armies.armyOfLeader(leaderId).isPresent() && armies.armyOfLeader(leaderId).get().bots().size() == units.size();
            check("live.totem.slot-movement-no-activation", intact, "armyPresent=" + armies.armyOfLeader(leaderId).isPresent());
            bot.getInventory().setItem(slot, null);
            bot.getInventory().setItemInOffHand(totem);
            liveTotemLethal(bot, army, units);
        });
    }

    private void liveTotemLethal(Player bot, Army army, List<Bot> units) {
        ArmyManager armies = host.armies();
        UUID leaderId = bot.getUniqueId();
        int before = resurrectLog.size();
        bot.damage(1000.0);
        waitTicks(() -> armies.armyOfLeader(leaderId).isEmpty() && resurrectLog.size() > before, 200, () -> {
            List<String> fresh = resurrectLog.subList(before, resurrectLog.size());
            long offHandPops = fresh.stream().filter(e -> e.startsWith(leaderId + "|OFF_HAND|false")).count();
            check("live.totem.custom-resurrect-event-fired", offHandPops == 1,
                    "resurrect events=" + fresh + " (expected one off-hand, not cancelled)");
            boolean voided = armies.armyOfLeader(leaderId).isEmpty();
            boolean npcsGone = units.stream().allMatch(b -> CitizensAPI.getNPCRegistry().getById(b.npcId()) == null);
            check("live.totem.custom-activation-voids-link", voided && npcsGone,
                    "armyRemoved=" + voided + " unitNpcsGone=" + npcsGone);
            check("live.totem.activation-exactly-once", offHandPops == 1 && armies.armyOfLeader(leaderId).isEmpty(),
                    "off-hand activations=" + offHandPops);
            check("live.totem.player-survived", !bot.isDead(), "dead=" + bot.isDead() + " health=" + bot.getHealth());
            liveQuit(bot, army);
        });
    }

    /** The client disconnects. Then the army is deleted and every reference is checked on the server. */
    private void liveQuit(Player bot, Army army) {
        ArmyManager armies = host.armies();
        TotemOfNullPlugin tn = host;
        UUID leaderId = bot.getUniqueId();
        List<Bot> units = List.copyOf(army.bots());
        try {
            long id = sendBot("quit", "");
            awaitAck(id, 100, "live.bot.quit-acknowledged", ack -> waitTicks(
                    () -> Bukkit.getPlayerExact(BOT_NAME) == null, 200, () -> {
                        boolean offline = Bukkit.getPlayerExact(BOT_NAME) == null;
                        check("live.bot.quit-leaves-server", offline, "online=" + !offline);
                        boolean armyKept = armies.armyOfLeader(leaderId).isPresent();
                        armies.armyOfLeader(leaderId).ifPresent(armies::destroyArmy);
                        boolean npcsGone = units.stream().allMatch(b -> CitizensAPI.getNPCRegistry().getById(b.npcId()) == null);
                        boolean registryGone = armies.armyOfLeader(leaderId).isEmpty();
                        check("live.cleanup.army-and-npcs-removed", npcsGone && registryGone,
                                "armyPresentBeforeCleanup=" + armyKept + " npcsGone=" + npcsGone + " registryGone=" + registryGone);
                        boolean tickets = units.stream().anyMatch(b -> tn.tickets().holds(b.id()));
                        check("live.cleanup.chunk-tickets-released", !tickets, "units still ticketed=" + tickets);
                        finishSuite();
                    }));
        } catch (IOException ex) {
            check("live.bot.quit-acknowledged", false, ex.toString());
            finishSuite();
        }
    }

    private static String abbreviate(String s) {
        return s.length() <= 300 ? s : s.substring(0, 300) + "...";
    }

    /**
     * Sentinel is detected and verified, but NULL units must not be steered by it. The check proves the disabled state
     * with a real hit: a hostile zombie damages a NULL unit with Bukkit damage, a probe records every Sentinel decision
     * for that unit at MONITOR priority, and the unit must lose health. A trait being absent is not enough on its own.
     */
    private void checkSentinel(NPCRegistry registry, Bot bot, Location base) {
        SentinelBridge bridge = host.sentinel();
        if (bridge.status() != SentinelCompatibility.Status.ACTIVE) {
            notTested("sentinel.integration", "Sentinel status " + bridge.status() + ": " + bridge.detail());
            return;
        }
        NPC npc = registry.getById(bot.npcId());
        check("sentinel.autonomy.trait-absent", npc != null && !bridge.hasSentinelTrait(npc), "npcId=" + bot.npcId());
        if (npc == null || npc.getEntity() == null) {
            check("sentinel.autonomy.npc-entity", false, "NPC " + bot.npcId() + " has no entity");
            return;
        }
        SentinelProbe probe = new SentinelProbe(npc.getId());
        getServer().getPluginManager().registerEvents(probe, this);
        LivingEntity unit = (LivingEntity) npc.getEntity();
        Zombie zombie = base.getWorld().spawn(base.clone().add(0, 0, 3), Zombie.class);
        double delta;
        try {
            unit.setNoDamageTicks(0);
            double before = unit.getHealth();
            unit.damage(1.0, zombie);
            delta = before - unit.getHealth();
        } finally {
            HandlerList.unregisterAll(probe);
            zombie.remove();
        }
        check("sentinel.autonomy.no-decisions", probe.count() == 0, probe.summary());
        check("sentinel.autonomy.hit-applied", delta > 0, "delta=" + delta);
    }

    /** Records every Sentinel decision for one NPC. Any decision means Sentinel acted on a NULL unit. */
    private static final class SentinelProbe implements Listener {
        private final int npcId;
        private final List<String> decisions = new ArrayList<>();

        SentinelProbe(int npcId) {
            this.npcId = npcId;
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
        public void onAttack(SentinelAttackEvent event) {
            record("attack", event.getNPC());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
        public void onPath(SentinelWantsToPathEvent event) {
            record("path", event.getNPC());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
        public void onChase(SentinelChaseNewTargetEvent event) {
            record("chase", event.getNPC());
        }

        private void record(String kind, NPC npc) {
            if (npc != null && npc.getId() == npcId) {
                decisions.add(kind);
            }
        }

        int count() {
            return decisions.size();
        }

        String summary() {
            return decisions.isEmpty() ? "no Sentinel decision for npc " + npcId : String.join(",", decisions);
        }
    }

    // ---------------------------------------------------------------- phase 8: three simultaneous armies

    /** Three real clients, one per leader. Each has its own control directory under plugin data/clients/<name>. */
    private static final String[] LEADERS = {"FtLeaderA", "FtLeaderB", "FtLeaderC"};

    private Path clientDir(String client) {
        return getDataFolder().toPath().resolve("clients").resolve(client);
    }

    /** Evidence for one army, written into the FT log so the report can list each army's measured state. */
    private String armyEvidence(String letter, Army army) {
        String members = army.bots().stream().map(b -> b.username() + "/" + b.rank() + "/npc" + b.npcId()
                + "/" + b.mode() + "/tickets=" + (host.tickets().holds(b.id()) ? 1 : 0))
                .collect(Collectors.joining(", "));
        return "army=" + letter + " id=" + army.id() + " leader=" + army.leader() + " mode=" + army.mode()
                + " members=" + army.bots().size() + " [" + members + "]";
    }

    /**
     * Three simultaneous armies on a real server. Each leader is a connected Player that spawns its army through the
     * real chat command. Isolation is then checked with real commands and real lethal hits: a bound Totem in each
     * leader's off-hand is popped by a real lethal Bukkit damage, so the EntityResurrectEvent is the real one.
     */
    private void phaseThreeArmies() throws IOException {
        Bukkit.getPluginManager().registerEvents(new LiveDamageRecorder(), this);
        for (String client : LEADERS) {
            Path dir = clientDir(client);
            Files.createDirectories(dir);
            Files.deleteIfExists(dir.resolve("bot-ack.json"));
            Files.deleteIfExists(dir.resolve("bot-cmd.json"));
        }
        waitTicks(() -> LEADERS.length == onlineLeaders().size(), 2400, () -> {
            List<Player> players = onlineLeaders();
            check("multi.clients.joined-as-players", players.size() == LEADERS.length,
                    "online=" + players.stream().map(Player::getName).toList());
            if (players.size() != LEADERS.length) {
                finishSuite();
                return;
            }
            for (Player p : players) {
                p.setOp(true);
            }
            spawnArmies(0, new ArrayList<>());
        });
    }

    private List<Player> onlineLeaders() {
        List<Player> players = new ArrayList<>();
        for (String name : LEADERS) {
            Player p = Bukkit.getPlayerExact(name);
            if (p != null) {
                players.add(p);
            }
        }
        return players;
    }

    /** Spawns the armies one leader after another; each uses the real `/null spawn` chat command. */
    private void spawnArmies(int index, List<Army> spawned) {
        if (index == LEADERS.length) {
            afterThreeArmiesSpawned(spawned);
            return;
        }
        String client = LEADERS[index];
        Player leader = Bukkit.getPlayerExact(client);
        try {
            long id = sendCommand(clientDir(client), "chat", ",\"text\":\"/null spawn 2 soldier\"");
            awaitAckFrom(clientDir(client), id, 200, "multi.spawn.chat-sent." + client, ack ->
                    waitTicks(() -> armyOf(leader).map(a -> a.bots().size() == 2).orElse(false), 600, () -> {
                        Optional<Army> army = armyOf(leader);
                        check("multi.spawn.army-created." + client, army.isPresent() && army.get().bots().size() == 2,
                                army.map(a -> "units=" + a.bots().size()).orElse("no army for " + leader.getName()));
                        if (army.isEmpty()) {
                            finishSuite();
                            return;
                        }
                        List<Army> next = new ArrayList<>(spawned);
                        next.add(army.get());
                        spawnArmies(index + 1, next);
                    }));
        } catch (IOException ex) {
            check("multi.spawn.chat-sent." + client, false, ex.toString());
            finishSuite();
        }
    }

    private Optional<Army> armyOf(Player leader) {
        return leader == null ? Optional.empty() : host.armies().armyOfLeader(leader.getUniqueId());
    }

    private void afterThreeArmiesSpawned(List<Army> armies) {
        ArmyManager registry = host.armies();
        Army a = armies.get(0);
        Army b = armies.get(1);
        Army c = armies.get(2);
        Set<UUID> armyIds = armies.stream().map(Army::id).collect(Collectors.toSet());
        Set<UUID> leaders = armies.stream().map(Army::leader).collect(Collectors.toSet());
        check("multi.armies.three-distinct", armyIds.size() == 3 && leaders.size() == 3
                && registry.armies().size() == 3, "armyIds=" + armyIds.size() + " leaders=" + leaders.size()
                + " registered=" + registry.armies().size());

        Set<Integer> npcIds = new java.util.HashSet<>();
        boolean allSpawned = true;
        for (Army army : armies) {
            for (Bot bot : army.bots()) {
                npcIds.add(bot.npcId());
                NPC npc = registry.npc(bot);
                allSpawned &= npc != null && npc.isSpawned();
            }
        }
        check("multi.npcs.six-unique-and-spawned", npcIds.size() == 6 && allSpawned,
                "npcIds=" + npcIds + " allSpawned=" + allSpawned);

        boolean owned = true;
        for (Army army : armies) {
            for (Bot bot : army.bots()) {
                NPC npc = registry.npc(bot);
                owned &= npc != null && npc.getEntity() != null
                        && registry.botOfEntity(npc.getEntity()).map(found -> found.id().equals(bot.id())).orElse(false)
                        && army.id().equals(registry.registry().armyOfBot(bot).map(Army::id).orElse(null));
            }
        }
        check("multi.ownership.registry-isolated", owned, "every unit resolves to exactly its own army");

        for (Army army : armies) {
            check("multi.evidence." + letterOf(army, armies), true, armyEvidence(letterOf(army, armies), army));
        }
        // Defer the command and activation checks until the armies have settled after spawning.
        waitTicks(() -> false, 60, () -> commandIsolation(a, b, c));
    }

    private String letterOf(Army army, List<Army> armies) {
        return String.valueOf((char) ('A' + armies.indexOf(army)));
    }

    /** Own-army commands take effect, and another leader's command only reaches that leader's own army. */
    private void commandIsolation(Army a, Army b, Army c) {
        try {
            Bot victim = b.bots().iterator().next();
            long passive = sendCommand(clientDir(LEADERS[1]), "chat", ",\"text\":\"/null passive\"");
            awaitAckFrom(clientDir(LEADERS[1]), passive, 200, "multi.command.passive-sent", ack ->
                    waitTicks(() -> false, 40, () -> {
                        check("multi.modes.own-command-applies", b.mode() == BotState.PASSIVE
                                && a.mode() == BotState.FOLLOW && c.mode() == BotState.FOLLOW,
                                "A=" + a.mode() + " B=" + b.mode() + " C=" + c.mode());
                        try {
                            long promote = sendCommand(clientDir(LEADERS[0]), "chat",
                                    ",\"text\":\"/null promote " + victim.username() + " general\"");
                            awaitAckFrom(clientDir(LEADERS[0]), promote, 200, "multi.command.cross-army-promote-sent", ack2 ->
                                    waitTicks(() -> false, 40, () -> {
                                        check("multi.command.cross-army-promote-refused",
                                                victim.rank() == NullRank.SOLDIER && b.bots().contains(victim),
                                                "victim=" + victim.username() + " rank=" + victim.rank());
                                        restoreModeThenVoidLink(a, b, c);
                                    }));
                        } catch (IOException ex) {
                            check("multi.command.cross-army-promote-sent", false, ex.toString());
                            finishSuite();
                        }
                    }));
        } catch (IOException ex) {
            check("multi.command.passive-sent", false, ex.toString());
            finishSuite();
        }
    }

    private void restoreModeThenVoidLink(Army a, Army b, Army c) {
        try {
            long follow = sendCommand(clientDir(LEADERS[1]), "chat", ",\"text\":\"/null follow\"");
            awaitAckFrom(clientDir(LEADERS[1]), follow, 200, "multi.command.follow-restored-sent", ack ->
                    waitTicks(() -> b.mode() == BotState.FOLLOW, 200, () -> {
                        check("multi.modes.restored-own-command", b.mode() == BotState.FOLLOW,
                                "B=" + b.mode());
                        voidLinkLeader(0, a, b, c);
                    }));
        } catch (IOException ex) {
            check("multi.command.follow-restored-sent", false, ex.toString());
            finishSuite();
        }
    }

    /**
     * Activates the bound Totem of leader {@code index} with a real lethal hit and checks that only that army is gone.
     * Leaders are processed one by one; each step checks every army that is still expected to be present.
     */
    private void voidLinkLeader(int index, Army a, Army b, Army c) {
        List<Army> armies = List.of(a, b, c);
        if (index == 2) {
            // Leader C is the last one; it is cleaned up after the isolation checks.
            finalCleanup(a, b, c);
            return;
        }
        Army target = armies.get(index);
        Player leader = Bukkit.getPlayerExact(LEADERS[index]);
        if (leader == null) {
            check("multi.voidlink." + letterOf(target, armies) + ".leader-online", false, "no Player " + LEADERS[index]);
            finishSuite();
            return;
        }
        boolean given = host.commandExecutor().giveTotem(Bukkit.getConsoleSender(), leader);
        check("multi.voidlink." + letterOf(target, armies) + ".totem-given", given && holdsBoundTotem(leader),
                "given=" + given);
        // The bound Totem is moved from its slot into the off-hand (a real inventory move), so only one copy exists.
        TotemIdentity identity = new TotemIdentity(host);
        int slot = -1;
        for (int i = 0; i < leader.getInventory().getSize(); i++) {
            if (identity.isTotemOfNull(leader.getInventory().getItem(i))) {
                slot = i;
                break;
            }
        }
        if (slot >= 0) {
            ItemStack bound = leader.getInventory().getItem(slot).clone();
            leader.getInventory().setItem(slot, null);
            leader.getInventory().setItemInOffHand(bound);
        }
        int before = resurrectLog.size();
        UUID victimId = target.leader();
        waitTicks(() -> false, 10, () -> {
            leader.damage(1000.0);
            waitTicks(() -> host.armies().armyOfLeader(victimId).isEmpty() && resurrectLog.size() > before, 200, () -> {
                String letter = letterOf(target, armies);
                List<String> fresh = resurrectLog.subList(before, resurrectLog.size());
                long offHand = fresh.stream().filter(e -> e.startsWith(victimId + "|OFF_HAND|false")).count();
                check("multi.voidlink." + letter + ".resurrect-event-once", offHand == 1, "events=" + fresh);
                check("multi.voidlink." + letter + ".army-removed", host.armies().armyOfLeader(victimId).isEmpty()
                        && host.armies().army(target.id()).isEmpty(), "armyId=" + target.id());
                boolean npcsGone = target.bots().stream().allMatch(bt -> CitizensAPI.getNPCRegistry().getById(bt.npcId()) == null);
                boolean ticketsGone = target.bots().stream().noneMatch(bt -> host.tickets().holds(bt.id()));
                check("multi.voidlink." + letter + ".npcs-and-tickets-removed", npcsGone && ticketsGone,
                        "npcsGone=" + npcsGone + " ticketsGone=" + ticketsGone);
                check("multi.voidlink." + letter + ".leader-survived", !leader.isDead(),
                        "dead=" + leader.isDead() + " health=" + leader.getHealth());
                for (int other = 0; other < armies.size(); other++) {
                    if (other == index) {
                        continue;
                    }
                    Army o = armies.get(other);
                    String ol = letterOf(o, armies);
                    if (other < index) {
                        // Armies removed by earlier activations must stay removed.
                        check("multi.voidlink." + letter + ".army-" + ol + "-stays-removed",
                                host.armies().army(o.id()).isEmpty(), "armyId=" + o.id());
                        continue;
                    }
                    boolean intact = host.armies().army(o.id()).isPresent() && o.bots().size() == 2
                            && o.bots().stream().allMatch(bt -> {
                                NPC npc = host.armies().npc(bt);
                                return npc != null && npc.isSpawned() && host.tickets().holds(bt.id());
                            });
                    check("multi.voidlink." + letter + ".army-" + ol + "-intact", intact, armyEvidence(ol, o));
                }
                // Repeated lethal hit with no bound Totem left: no Void Link may fire and nothing may be removed again.
                leader.getInventory().setItemInOffHand(null);
                int idle = resurrectLog.size();
                leader.damage(1000.0);
                waitTicks(() -> false, 60, () -> {
                    boolean noChange = resurrectLog.size() == idle && armiesMatchStage(armies, index);
                    check("multi.voidlink." + letter + ".repeat-without-totem-is-noop", noChange,
                            "new resurrect events=" + (resurrectLog.size() - idle));
                    voidLinkLeader(index + 1, a, b, c);
                });
            });
        });
    }

    private boolean holdsBoundTotem(Player leader) {
        return firstTotem(leader, new TotemIdentity(host)) != null;
    }

    /**
     * True when the state after activating leader {@code index} is as expected: armies with a lower index were removed
     * by earlier activations and must stay removed; armies with a higher index must still be registered.
     */
    private boolean armiesMatchStage(List<Army> armies, int index) {
        for (int i = 0; i < armies.size(); i++) {
            boolean present = host.armies().army(armies.get(i).id()).isPresent();
            if (i < index && present || i > index && !present) {
                return false;
            }
        }
        return true;
    }

    /** Leader C is removed through the normal army deletion path, and every reference is checked. */
    private void finalCleanup(Army a, Army b, Army c) {
        // Summary of the three-leader Void Link sequence: A and B were each removed by their own activation, C is intact.
        boolean aGone = host.armies().army(a.id()).isEmpty();
        boolean bGone = host.armies().army(b.id()).isEmpty();
        boolean cHeldAtSummary = host.armies().army(c.id()).isPresent() && c.bots().size() == 2
                && c.bots().stream().allMatch(bt -> {
                    NPC npc = host.armies().npc(bt);
                    return npc != null && npc.isSpawned() && host.tickets().holds(bt.id());
                });
        check("void-link.other-leader-isolated", aGone && bGone && cHeldAtSummary,
                "removedA=" + aGone + " removedB=" + bGone + " intactC=" + cHeldAtSummary + " " + armyEvidence("C", c));
        notTested("void-link.restart-with-three-armies", "the three-army Void Link run does not restart the server; "
                + "restart-restored multi-army isolation needs a phase that restarts with three armies");
        // Quit the clients first so no Player keeps a reference to the army being removed.
        try {
            for (String client : LEADERS) {
                sendCommand(clientDir(client), "quit", "");
            }
        } catch (IOException ex) {
            check("multi.cleanup.quit-sent", false, ex.toString());
        }
        waitTicks(() -> onlineLeaders().isEmpty(), 200, () -> {
            check("multi.cleanup.clients-disconnected", onlineLeaders().isEmpty(), "online=" + onlineLeaders().size());
            boolean cIntact = host.armies().army(c.id()).isPresent() && c.bots().size() == 2;
            check("multi.lifecycle.army-c-intact-until-cleanup", cIntact, armyEvidence("C", c));
            List<Bot> cBots = List.copyOf(c.bots());
            host.armies().destroyArmy(c);
            boolean gone = cBots.stream().allMatch(bt -> CitizensAPI.getNPCRegistry().getById(bt.npcId()) == null)
                    && host.armies().army(c.id()).isEmpty();
            boolean noTickets = cBots.stream().noneMatch(bt -> host.tickets().holds(bt.id()));
            check("multi.lifecycle.army-c-removed-completely", gone && noTickets,
                    "npcsGone=" + gone + " ticketsGone=" + noTickets);
            check("multi.lifecycle.no-army-left", host.armies().armies().isEmpty(),
                    "armies=" + host.armies().armies().size());
            finishSuite();
        });
    }

    // ---------------------------------------------------------------- phases 9 and 10: activation modes

    /** Phase 10 administrator: gets totemofnull.admin through a Bukkit permission attachment, never through op. */
    private static final String ADMIN_CLIENT = "FtAdmin";
    /** Phase 10 plain player: no operator status and no permission grant. */
    private static final String PLAIN_CLIENT = "FtPlain";

    /** The army each leader spawned in an activation-mode phase, keyed by client name. */
    private final Map<String, Army> modeArmies = new HashMap<>();
    /** Bukkit events observed by {@link ModeEventRecorder}, in order. The FT log quotes them as evidence. */
    private final List<String> modeEvents = new ArrayList<>();
    /** The bound Totem of Null dropped by a client in phase 9. */
    private org.bukkit.entity.Item modeDrop;

    /**
     * Records the Bukkit events the activation scenarios depend on: the inventory state at PlayerDeathEvent, the drops,
     * and damage to dropped Totems. The records show what the server really did, independent of the plugin's logic.
     */
    private final class ModeEventRecorder implements Listener {
        private final TotemIdentity identity = new TotemIdentity(host);

        @EventHandler(priority = EventPriority.MONITOR)
        public void onDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
            modeEvents.add("death " + event.getEntity().getName()
                    + " inventoryBound=" + boundCount(event.getEntity().getInventory().getContents())
                    + " dropsBound=" + boundCount(event.getDrops().toArray(new ItemStack[0]))
                    + " keepInventory=" + event.getKeepInventory());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onDrop(org.bukkit.event.player.PlayerDropItemEvent event) {
            modeEvents.add("drop " + event.getPlayer().getName() + " bound="
                    + identity.isTotemOfNull(event.getItemDrop().getItemStack()));
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onItemDamage(org.bukkit.event.entity.EntityDamageEvent event) {
            if (event.getEntity() instanceof org.bukkit.entity.Item item && identity.isTotemOfNull(item.getItemStack())) {
                modeEvents.add("item-damage cause=" + event.getCause() + " damage=" + fmt(event.getFinalDamage())
                        + " cancelled=" + event.isCancelled());
            }
        }

        private long boundCount(ItemStack[] stacks) {
            long n = 0;
            for (ItemStack stack : stacks) {
                if (identity.isTotemOfNull(stack)) {
                    n++;
                }
            }
            return n;
        }
    }

    private long executions() {
        return host.voidLink().executions();
    }

    private List<Player> onlineNamed(List<String> names) {
        List<Player> out = new ArrayList<>();
        for (String name : names) {
            Player p = Bukkit.getPlayerExact(name);
            if (p != null) {
                out.add(p);
            }
        }
        return out;
    }

    /** Common start: clients must be connected as real players and the configured mode must be the expected one. */
    private void phaseActivationMode(List<String> clients, VoidLinkMode expected, Runnable scenario) throws IOException {
        Bukkit.getPluginManager().registerEvents(new ModeEventRecorder(), this);
        for (String client : clients) {
            Path dir = clientDir(client);
            Files.createDirectories(dir);
            Files.deleteIfExists(dir.resolve("bot-ack.json"));
            Files.deleteIfExists(dir.resolve("bot-cmd.json"));
        }
        waitTicks(() -> onlineNamed(clients).size() == clients.size(), 2400, () -> {
            List<Player> players = onlineNamed(clients);
            check("mode.clients.joined-as-players", players.size() == clients.size(),
                    "online=" + players.stream().map(Player::getName).toList());
            VoidLinkMode loaded = host.armies().settings().voidLinkMode;
            check("mode.config.loaded", loaded == expected, "configured=" + loaded + " expected=" + expected);
            if (players.size() != clients.size() || loaded != expected) {
                finishSuite();
                return;
            }
            scenario.run();
        });
    }

    /** Spawns two soldiers for each leader through the real chat command, one leader after another. */
    private void spawnLeaders(List<String> clients, int index, Runnable next) {
        if (index == clients.size()) {
            next.run();
            return;
        }
        String client = clients.get(index);
        Player leader = Bukkit.getPlayerExact(client);
        leader.setOp(true);
        clientSays(client, "/null spawn 2 soldier", ack -> waitTicks(
                () -> armyOf(leader).map(a -> a.bots().size() == 2).orElse(false), 600, () -> {
                    Optional<Army> army = armyOf(leader);
                    check("mode.spawn." + client, army.isPresent() && army.get().bots().size() == 2,
                            army.map(a -> armyEvidence(client, a)).orElse("no army for " + client));
                    if (army.isEmpty()) {
                        finishSuite();
                        return;
                    }
                    modeArmies.put(client, army.get());
                    spawnLeaders(clients, index + 1, next);
                }));
    }

    /** Sends a chat line through the client; the server runs it as a real command. */
    private void clientSays(String client, String text, Consumer<BotAck> then) {
        clientAction(client, "chat", ",\"text\":\"" + text + "\"", then);
    }

    private void clientAction(String client, String action, String extraJson, Consumer<BotAck> then) {
        try {
            long id = sendCommand(clientDir(client), action, extraJson);
            awaitAckFrom(clientDir(client), id, 200, "mode.ack." + client + "." + action, then);
        } catch (IOException ex) {
            check("mode.ack." + client + "." + action, false, ex.toString());
            finishSuite();
        }
    }

    /** Reads the chat lines the client received since its last read. */
    private void clientMessages(String client, Consumer<String> then) {
        waitTicks(() -> false, 20, () -> clientAction(client, "messages", "", ack -> then.accept(ack.detail())));
    }

    /** Window slot for a Bukkit player-inventory index: hotbar 0-8 is window 36-44, offhand 40 is window 45. */
    private static int windowSlot(int bukkit) {
        if (bukkit < 9) {
            return bukkit + 36;
        }
        return bukkit == 40 ? 45 : bukkit;
    }

    /** Bukkit index of the first bound Totem of Null in the player's inventory, or -1. */
    private int boundSlot(Player p) {
        TotemIdentity identity = new TotemIdentity(host);
        for (int i = 0; i <= 40; i++) {
            if (identity.isTotemOfNull(p.getInventory().getItem(i))) {
                return i;
            }
        }
        return -1;
    }

    /** A bound Totem of Null lying within 8 blocks of the player, or null. */
    private org.bukkit.entity.Item droppedTotem(Player p) {
        TotemIdentity identity = new TotemIdentity(host);
        for (Entity e : p.getNearbyEntities(8, 8, 8)) {
            if (e instanceof org.bukkit.entity.Item item && identity.isTotemOfNull(item.getItemStack())) {
                return item;
            }
        }
        return null;
    }

    private long deathCount(String name) {
        return modeEvents.stream().filter(e -> e.startsWith("death " + name + " ")).count();
    }

    private String lastDeath(String name) {
        String last = "none";
        for (String e : modeEvents) {
            if (e.startsWith("death " + name + " ")) {
                last = e;
            }
        }
        return last;
    }

    /** The army is still registered, every unit is spawned and holds its chunk ticket. */
    private boolean intact(String client) {
        Army a = modeArmies.get(client);
        return a != null && host.armies().army(a.id()).isPresent() && a.bots().size() == 2
                && a.bots().stream().allMatch(bt -> {
                    NPC npc = host.armies().npc(bt);
                    return npc != null && npc.isSpawned() && host.tickets().holds(bt.id());
                });
    }

    /** The army is gone from the registry, its leader has none, its NPCs are destroyed and its tickets released. */
    private boolean voided(String client) {
        Army a = modeArmies.get(client);
        return a != null && host.armies().army(a.id()).isEmpty() && host.armies().armyOfLeader(a.leader()).isEmpty()
                && a.bots().stream().allMatch(bt -> CitizensAPI.getNPCRegistry().getById(bt.npcId()) == null)
                && a.bots().stream().noneMatch(bt -> host.tickets().holds(bt.id()));
    }

    private boolean noTrigger(long before, String client) {
        return executions() == before && intact(client);
    }

    private Player player(String name) {
        return Bukkit.getPlayerExact(name);
    }

    /** Moves the item from one Bukkit slot to another with real clicks, then checks it arrived. */
    private void moveTotem(String client, int from, int to, String name, long before, Runnable then) {
        Player p = player(client);
        clientAction(client, "moveSlot", ",\"from\":" + windowSlot(from) + ",\"to\":" + windowSlot(to), ack -> {
            check("mode." + name + ".acked", ack.ok(), ack.detail());
            waitTicks(() -> boundSlot(p) == to, 40, () -> {
                check("mode." + name + ".slot-changed", boundSlot(p) == to,
                        "from=" + from + " to=" + to + " now=" + boundSlot(p));
                check("mode." + name + ".not-triggered", noTrigger(before, client),
                        "executions=" + executions() + " " + armyEvidence(client, modeArmies.get(client)));
                then.run();
            });
        });
    }

    /** Drops the hotbar-0 stack with the real drop packet and records the dropped entity. */
    private void dropTotem(String client, long before, Runnable then) {
        Player p = player(client);
        clientAction(client, "dropHeld", ",\"slot\":0", ack -> {
            check("mode.drop.acked", ack.ok(), ack.detail());
            waitTicks(() -> droppedTotem(p) != null, 100, () -> {
                modeDrop = droppedTotem(p);
                check("mode.drop.item-on-ground", modeDrop != null, "events=" + modeEvents);
                if (modeDrop != null) {
                    // The leader stands next to the drop, and vanilla lets it pick the item up after the short pickup
                    // delay. A pickup removes the entity without a fire, so the fire scenarios need the item to stay.
                    // Paper stores the delay as a short, so 32767 ticks (about 27 minutes) is the longest value.
                    modeDrop.setPickupDelay(32767);
                    check("mode.drop.pickup-blocked", modeDrop.getPickupDelay() >= 32767,
                            "pickupDelay=" + modeDrop.getPickupDelay());
                }
                check("mode.drop.not-triggered", noTrigger(before, client),
                        "executions=" + executions() + " " + armyEvidence(client, modeArmies.get(client)));
                if (modeDrop == null) {
                    finishSuite();
                    return;
                }
                then.run();
            });
        });
    }

    /** True when the main hand or the off hand holds an identified Totem of Null. Vanilla checks both hands. */
    private boolean handsHoldTotem(Player p) {
        TotemIdentity identity = new TotemIdentity(host);
        return identity.isTotemOfNull(p.getInventory().getItemInMainHand())
                || identity.isTotemOfNull(p.getInventory().getItemInOffHand());
    }

    /**
     * Moves the bound Totem to main-inventory slot 20. A Totem in either hand would pop on lethal damage, which is a
     * resurrection and not a destruction, so the death scenarios keep the Totem out of the hands.
     */
    private void stashBoundTotem(Player p) {
        int slot = boundSlot(p);
        if (slot < 0 || slot == 20) {
            return;
        }
        ItemStack held = p.getInventory().getItem(slot).clone();
        p.getInventory().setItem(slot, null);
        p.getInventory().setItem(20, held);
    }

    /** Kills a leader with real Bukkit damage and waits until the server has recorded the PlayerDeathEvent. */
    private void kill(String name, Runnable then) {
        Player p = player(name);
        long deaths = deathCount(name);
        check("mode.death.hands-free." + name, !handsHoldTotem(p), "hand totem would pop instead of dying");
        p.damage(1000.0);
        waitTicks(() -> deathCount(name) == deaths + 1, 100, () -> {
            check("mode.death.observed." + name, deathCount(name) == deaths + 1, lastDeath(name));
            waitTicks(() -> false, 40, then);
        });
    }

    /** Phase 9 step 1: a vanilla Totem of Undying pops and never starts a Void Link. */
    private void stepVanillaTotem(Runnable next) {
        String c = "FtLeaderA";
        Player a = player(c);
        long before = executions();
        a.getInventory().setItemInOffHand(new ItemStack(Material.TOTEM_OF_UNDYING));
        waitTicks(() -> false, 10, () -> {
            a.damage(1000.0);
            waitTicks(() -> a.getInventory().getItemInOffHand().getType() != Material.TOTEM_OF_UNDYING, 100, () -> {
                check("mode.vanilla.popped-by-real-damage", a.getInventory().getItemInOffHand().getType() != Material.TOTEM_OF_UNDYING
                        && !a.isDead(), "offhand=" + a.getInventory().getItemInOffHand().getType() + " dead=" + a.isDead());
                check("mode.vanilla.no-void-link", noTrigger(before, c), "executions=" + executions());
                next.run();
            });
        });
    }

    /** Phase 9 step 2: giving, moving, storing and dropping the bound Totem never triggers. */
    private void stepMoveStoreDrop(Runnable next) {
        String c = "FtLeaderA";
        Player a = player(c);
        long before = executions();
        boolean given = host.commandExecutor().giveTotem(Bukkit.getConsoleSender(), a);
        check("mode.totem.given", given && boundSlot(a) >= 0, "given=" + given + " slot=" + boundSlot(a));
        int start = boundSlot(a);
        moveTotem(c, start, 0, "move", before, () -> moveTotem(c, 0, 9, "store", before,
                () -> moveTotem(c, 9, 0, "restore", before,
                        () -> dropTotem(c, before, next))));
    }

    /** Phase 9 step 3: the dropped Totem survives one tick of fire. Surviving must not trigger. */
    private void stepFireSurvivor(Runnable next) {
        String c = "FtLeaderA";
        org.bukkit.entity.Item item = modeDrop;
        long before = executions();
        int eventsBefore = modeEvents.size();
        item.setFireTicks(20);
        waitTicks(() -> false, 100, () -> {
            long hits = modeEvents.subList(eventsBefore, modeEvents.size()).stream()
                    .filter(e -> e.startsWith("item-damage")).count();
            check("mode.fire-survivor.fire-damage-observed", hits >= 1, "item-damage events=" + hits);
            check("mode.fire-survivor.item-alive", item.isValid(), "valid=" + item.isValid());
            check("mode.fire-survivor.not-triggered", noTrigger(before, c), "executions=" + executions());
            next.run();
        });
    }

    /** Phase 9 step 4: the same dropped Totem burns until the server removes it. Exactly one Void Link for army A. */
    private void stepFireDestroyed(Runnable next) {
        String c = "FtLeaderA";
        org.bukkit.entity.Item item = modeDrop;
        long before = executions();
        Army army = modeArmies.get(c);
        item.setFireTicks(200);
        waitTicks(() -> !item.isValid(), 400, () -> waitTicks(() -> false, 40, () -> {
            check("mode.fire-destroyed.item-removed", !item.isValid(), "valid=" + item.isValid() + " " + modeEvents);
            check("mode.fire-destroyed.void-link-once", executions() == before + 1,
                    "before=" + before + " after=" + executions());
            check("mode.fire-destroyed.army-voided", voided(c), armyEvidence(c, army));
            check("mode.fire-destroyed.others-intact", intact("FtLeaderB") && intact("FtLeaderC"),
                    armyEvidence("B", modeArmies.get("FtLeaderB")) + " " + armyEvidence("C", modeArmies.get("FtLeaderC")));
            next.run();
        }));
    }

    /**
     * Phase 9 step 5: leader C dies holding a Totem of Null that belongs to leader B, a copy whose army tag is stale,
     * and a copy without an owner. None of them may trigger a Void Link.
     */
    private void stepCrossOwnerDeath(Runnable next) {
        TotemIdentity identity = new TotemIdentity(host);
        Player b = player("FtLeaderB");
        Player c = player("FtLeaderC");
        host.commandExecutor().giveTotem(Bukkit.getConsoleSender(), b);
        int bSlot = boundSlot(b);
        ItemStack foreign = b.getInventory().getItem(bSlot).clone();
        b.getInventory().setItem(bSlot, null);
        host.commandExecutor().giveTotem(Bukkit.getConsoleSender(), c);
        int cSlot = boundSlot(c);
        ItemStack template = c.getInventory().getItem(cSlot).clone();
        c.getInventory().setItem(cSlot, null);
        ItemStack stale = template.clone();
        ItemMeta staleMeta = stale.getItemMeta();
        staleMeta.getPersistentDataContainer().set(identity.armyKey(),
                org.bukkit.persistence.PersistentDataType.STRING, UUID.randomUUID().toString());
        stale.setItemMeta(staleMeta);
        ItemStack noOwner = template.clone();
        ItemMeta ownerMeta = noOwner.getItemMeta();
        ownerMeta.getPersistentDataContainer().remove(identity.ownerKey());
        noOwner.setItemMeta(ownerMeta);
        c.getInventory().setItem(9, foreign);
        c.getInventory().setItem(10, stale);
        c.getInventory().setItem(11, noOwner);
        check("mode.cross-owner.fixtures-held", c.getInventory().getItem(9) != null && c.getInventory().getItem(10) != null
                && c.getInventory().getItem(11) != null, "C holds the three fixtures");
        long before = executions();
        kill("FtLeaderC", () -> {
            check("mode.cross-owner.no-void-link", executions() == before, "executions=" + executions()
                    + " " + lastDeath("FtLeaderC"));
            check("mode.cross-owner.leaders-intact", intact("FtLeaderB") && intact("FtLeaderC"),
                    armyEvidence("B", modeArmies.get("FtLeaderB")) + " " + armyEvidence("C", modeArmies.get("FtLeaderC")));
            next.run();
        });
    }

    /** Phase 9 step 6: leader B dies holding its own Curse-of-Vanishing Totem. Exactly one Void Link for army B. */
    private void stepCurseDeath(Runnable next) {
        String b = "FtLeaderB";
        Player p = player(b);
        host.commandExecutor().giveTotem(Bukkit.getConsoleSender(), p);
        stashBoundTotem(p);
        check("mode.curse-death.totem-held", boundSlot(p) >= 0, "slot=" + boundSlot(p));
        long before = executions();
        Army army = modeArmies.get(b);
        kill(b, () -> {
            check("mode.curse-death.void-link-once", executions() == before + 1,
                    "before=" + before + " after=" + executions() + " " + lastDeath(b));
            check("mode.curse-death.army-voided", voided(b), armyEvidence(b, army));
            check("mode.curse-death.others-intact", intact("FtLeaderC"), armyEvidence("C", modeArmies.get("FtLeaderC")));
            next.run();
        });
    }

    /** Phase 9 step 7: a bound Totem without Curse of Vanishing is dropped, not destroyed, and must not trigger. */
    private void stepRetainedDrop(Runnable next) {
        String c = "FtLeaderC";
        Player p = player(c);
        host.commandExecutor().giveTotem(Bukkit.getConsoleSender(), p);
        int slot = boundSlot(p);
        ItemStack retained = p.getInventory().getItem(slot).clone();
        ItemMeta meta = retained.getItemMeta();
        meta.removeEnchant(org.bukkit.enchantments.Enchantment.VANISHING_CURSE);
        retained.setItemMeta(meta);
        p.getInventory().setItem(slot, retained);
        check("mode.retained.curse-removed", !p.getInventory().getItem(slot).getItemMeta()
                .hasEnchant(org.bukkit.enchantments.Enchantment.VANISHING_CURSE), "slot=" + slot);
        stashBoundTotem(p);
        long before = executions();
        kill(c, () -> {
            check("mode.retained.dropped-on-death", lastDeath(c).contains("dropsBound=1"), lastDeath(c));
            check("mode.retained.not-triggered", noTrigger(before, c), "executions=" + executions());
            next.run();
        });
    }

    private void phaseTotemDestroyed() throws IOException {
        List<String> clients = List.of(LEADERS);
        Runnable finish = () -> {
            notTested("mode.totem-destroyed.transfer-by-pickup",
                    "a second player picking up a dropped Totem is not driven by the client; "
                            + "the drop and burn paths are covered instead");
            finishModeScenario(clients);
        };
        Runnable retained = () -> stepRetainedDrop(finish);
        Runnable curse = () -> stepCurseDeath(retained);
        Runnable cross = () -> stepCrossOwnerDeath(curse);
        Runnable burned = () -> stepFireDestroyed(cross);
        Runnable survivor = () -> stepFireSurvivor(burned);
        Runnable moved = () -> stepMoveStoreDrop(survivor);
        phaseActivationMode(clients, VoidLinkMode.TOTEM_DESTROYED,
                () -> spawnLeaders(clients, 0, () -> stepVanillaTotem(moved)));
    }

    /** Phase 10 (ADMIN_RECALL): permission, validation, recall, idempotency, partial cleanup and isolation. */
    private void phaseAdminRecall() throws IOException {
        List<String> clients = List.of("FtLeaderA", "FtLeaderB", "FtLeaderC", ADMIN_CLIENT, PLAIN_CLIENT);
        Runnable finish = () -> {
            notTested("admin.tab-completion.permission-aware",
                    "tab completion needs a client tab_complete exchange; not automated in this phase");
            finishModeScenario(clients);
        };
        Runnable operational = () -> stepOperational(finish);
        Runnable partialB = () -> stepPartialRecall("FtLeaderB", operational);
        Runnable repeatA = () -> stepRepeatRecall("FtLeaderA", partialB);
        Runnable recallA = () -> stepRecall("FtLeaderA", repeatA);
        Runnable invalid = () -> stepInvalidInputs(0, recallA);
        phaseActivationMode(clients, VoidLinkMode.ADMIN_RECALL, () -> spawnLeaders(List.of(LEADERS), 0, () -> {
            Player admin = player(ADMIN_CLIENT);
            Player plain = player(PLAIN_CLIENT);
            admin.addAttachment(this, "totemofnull.admin", true);
            check("admin.permission.granted-by-bukkit", admin.hasPermission("totemofnull.admin") && !admin.isOp(),
                    "op=" + admin.isOp() + " hasPermission=" + admin.hasPermission("totemofnull.admin"));
            check("admin.permission.absent-for-plain", !plain.hasPermission("totemofnull.admin") && !plain.isOp(),
                    "op=" + plain.isOp() + " hasPermission=" + plain.hasPermission("totemofnull.admin"));
            stepPlainDenied(invalid);
        }));
    }

    /** The leader UUID that the chat command receives, as a canonical string. */
    private String leaderOf(String client) {
        Player p = player(client);
        return p.getUniqueId().toString();
    }

    private boolean otherLeadersIntact(String target, Set<String> recalled) {
        for (String leader : LEADERS) {
            if (!leader.equals(target) && !recalled.contains(leader) && !intact(leader)) {
                return false;
            }
        }
        return true;
    }

    private final Set<String> recalledLeaders = new HashSet<>();

    private void stepPlainDenied(Runnable next) {
        long before = executions();
        clientSays(PLAIN_CLIENT, "/null voidlink " + leaderOf("FtLeaderA"), ack -> clientMessages(PLAIN_CLIENT, text -> {
            check("admin.denied.plain-player", text.contains("Missing permission") && executions() == before
                    && intact("FtLeaderA") && intact("FtLeaderB") && intact("FtLeaderC"), "chat=" + text);
            next.run();
        }));
    }

    /** Each invalid argument is sent by the administrator; none may remove any army. */
    private void stepInvalidInputs(int index, Runnable next) {
        String[][] cases = {
                {"malformed", "not-a-uuid", "not a canonical leader UUID"},
                {"no-hyphens", leaderOf("FtLeaderA").replace("-", ""), "not a canonical leader UUID"},
                {"uppercase", leaderOf("FtLeaderA").toUpperCase(java.util.Locale.ROOT), "not a canonical leader UUID"},
                {"unknown", UUID.randomUUID().toString(), "No army is led by"},
                {"armyless", leaderOf(ADMIN_CLIENT), "No army is led by"},
        };
        if (index == cases.length) {
            next.run();
            return;
        }
        String[] tc = cases[index];
        long before = executions();
        clientSays(ADMIN_CLIENT, "/null voidlink " + tc[1], ack -> clientMessages(ADMIN_CLIENT, text -> {
            check("admin.invalid." + tc[0], text.contains(tc[2]) && executions() == before
                    && intact("FtLeaderA") && intact("FtLeaderB") && intact("FtLeaderC"), "chat=" + text);
            stepInvalidInputs(index + 1, next);
        }));
    }

    /** The administrator recalls one leader's army through the real chat command. */
    private void stepRecall(String target, Runnable next) {
        long before = executions();
        Army army = modeArmies.get(target);
        clientSays(ADMIN_CLIENT, "/null voidlink " + leaderOf(target), ack -> clientMessages(ADMIN_CLIENT, text -> {
            recalledLeaders.add(target);
            check("admin.recall." + target + ".executed", text.contains("Void Link executed")
                    && executions() == before + 1, "chat=" + text + " executions=" + executions());
            check("admin.recall." + target + ".army-voided", voided(target), armyEvidence(target, army));
            check("admin.recall." + target + ".others-intact", otherLeadersIntact(target, recalledLeaders),
                    "remaining=" + LEADERS.length);
            next.run();
        }));
    }

    /** Recalling an already recalled leader is a no-op that reports the missing army. */
    private void stepRepeatRecall(String target, Runnable next) {
        long before = executions();
        clientSays(ADMIN_CLIENT, "/null voidlink " + leaderOf(target), ack -> clientMessages(ADMIN_CLIENT, text -> {
            check("admin.repeat." + target + ".idempotent", text.contains("No army is led by") && executions() == before
                    && otherLeadersIntact(target, recalledLeaders), "chat=" + text);
            next.run();
        }));
    }

    /** One NPC of the target army is removed beforehand; the recall must still remove every remaining unit. */
    private void stepPartialRecall(String target, Runnable next) {
        Army army = modeArmies.get(target);
        Bot first = army.bots().iterator().next();
        NPC npc = CitizensAPI.getNPCRegistry().getById(first.npcId());
        check("admin.partial." + target + ".npc-present-before", npc != null, "npc=" + first.npcId());
        if (npc != null) {
            npc.destroy();
        }
        waitTicks(() -> false, 20, () -> stepRecall(target, next));
    }

    /** The remaining leader keeps working after the recall: its command is accepted and its army stays spawned. */
    private void stepOperational(Runnable next) {
        clientSays("FtLeaderC", "/null passive", ack -> waitTicks(() -> false, 20, () -> {
            check("admin.others.command-accepted", ack.ok(), ack.detail());
            check("admin.others.still-operational", intact("FtLeaderC"),
                    armyEvidence("C", modeArmies.get("FtLeaderC")));
            next.run();
        }));
    }

    /** Quits every client, removes whatever armies remain through the normal path, and confirms the registry is empty. */
    private void finishModeScenario(List<String> clients) {
        for (String client : clients) {
            try {
                sendCommand(clientDir(client), "quit", "");
            } catch (IOException ex) {
                check("mode.cleanup.quit-sent." + client, false, ex.toString());
            }
        }
        waitTicks(() -> onlineNamed(clients).isEmpty(), 200, () -> {
            check("mode.cleanup.clients-disconnected", onlineNamed(clients).isEmpty(), "online=" + onlineNamed(clients).size());
            for (Army army : new ArrayList<>(host.armies().armies())) {
                host.armies().destroyArmy(army);
            }
            check("mode.cleanup.registry-empty", host.armies().armies().isEmpty(),
                    "armies=" + host.armies().armies().size());
            finishSuite();
        });
    }

    private void check(String name, boolean ok, String detail) {
        checks++;
        if (!ok) {
            failures++;
        }
        getLogger().info("FT|" + phase + "|" + name + "|" + (ok ? "PASS" : "FAIL") + "|" + detail);
    }

    private void notTested(String name, String reason) {
        checks++;
        getLogger().info("FT|" + phase + "|" + name + "|NOT_TESTED|" + reason);
    }

    // ---------------------------------------------------------------- live behaviour (phases 6 and 7)

    /*
     * Phase 6 runs the FOLLOW, PASSIVE, REGROUP, GUARD and combat-interruption scenarios with the real client on a fresh
     * server, then leaves the army in GUARD and stops the server. Phase 7 starts a new server on the same data directory,
     * restores the army, and checks that mode, guard point and guard behaviour survived the restart.
     * Every assertion reads server-side positions, Citizens entities, army state, or Bukkit damage events.
     * Positions are sampled over time and compared with tolerances; a navigation target is never accepted as proof.
     */
    private static final String GUARD_FILE = "guard-expected.txt";
    /** Base position of the leader; the first east walk crosses the chunk boundary at x = 96. */
    private static final double BASE_X = 90.5;
    private static final double BASE_Z = 0.5;
    /** Default guard radius (config: army.guard-radius). The live army is created with default configuration. */
    private static final double GUARD_RADIUS = 12.0;
    /** Largest distance from the leader a following unit may have once it has settled. */
    private static final double KEEP_UP_LIMIT = 8.0;
    /** Leader-to-army gap recorded at each checkpoint of the PASSIVE and resume sequence, for failure diagnostics. */
    private final List<String> gapTrace = new ArrayList<>();

    private void traceGap(String stage) {
        Army army = liveArmy();
        Location leader = leaderNow();
        double far = army == null || leader == null ? -1 : maxDistanceFrom(leader, unitLocations(army).values());
        Player p = livePlayer();
        String health = p == null ? "offline" : fmt(p.getHealth()) + (p.isDead() ? " dead" : "");
        gapTrace.add(stage + "{leader=" + (leader == null ? "none" : fmt(leader.getX()) + "," + fmt(leader.getZ()))
                + " health=" + health + " deaths=" + leaderDeaths + " maxGap=" + fmt(far) + "}");
    }

    /** One scenario step. It must call {@code next} exactly once, possibly later, from a scheduled task. */
    private interface Step {
        void run(Runnable next);
    }

    private final Map<String, Object> memo = new java.util.HashMap<>();

    private void runSteps(List<Step> steps, int index, Runnable done) {
        if (index >= steps.size()) {
            done.run();
            return;
        }
        guarded(() -> steps.get(index).run(() -> runSteps(steps, index + 1, done)));
    }

    /** Runs a scenario action and turns an unexpected exception into one FAIL, then ends the phase. */
    private void guarded(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ex) {
            check("behaviour.unexpected-exception", false, ex.toString());
            finishSuite();
        }
    }

    private Step pause(int ticks) {
        return next -> waitTicks(() -> false, ticks, next);
    }

    /** Runs a verification body (which records checks), then continues. */
    private static Step verify(Runnable body) {
        return next -> {
            body.run();
            next.run();
        };
    }

    /**
     * Waits for {@code condition}. A timeout is a recorded FAIL, not a silent continue: the body still runs so the
     * state is captured in the report, and the failure stays in the result file.
     */
    private Step waitThen(BooleanSupplier condition, int maxTicks, Runnable body) {
        return next -> waitTicksOutcome(condition, maxTicks, met -> {
            if (!met) {
                check("harness.wait-condition-met.after-" + maxTicks + "-ticks", false,
                        "condition not met within " + maxTicks + " ticks; continuing to capture state");
            }
            body.run();
            next.run();
        });
    }

    /** Sends a chat line through the real client. The line is a real command packet. */
    private Step say(String tag, String text) {
        return next -> {
            try {
                long id = sendBot("chat", ",\"text\":\"" + text + "\"");
                awaitAck(id, 100, "behaviour.command-sent." + tag, ack -> next.run());
            } catch (IOException ex) {
                check("behaviour.command-sent." + tag, false, ex.toString());
                finishSuite();
            }
        };
    }

    /** The client holds the forward key for {@code ms} milliseconds at {@code yaw} degrees. */
    private Step walk(String tag, double yaw, int ms) {
        return next -> {
            try {
                long id = sendBot("walk", ",\"yaw\":" + yaw + ",\"ms\":" + ms);
                awaitAck(id, ms / 50 + 200, "behaviour.walk-sent." + tag, ack -> next.run());
            } catch (IOException ex) {
                check("behaviour.walk-sent." + tag, false, ex.toString());
                finishSuite();
            }
        };
    }

    /** The client swings at the nearest zombie with real attack packets. */
    private Step leaderAttacks(String tag, int times) {
        return next -> sendLeaderAttackStep(tag, times, 1, next);
    }

    /** Sends the leader's attack; a "no entity" reply means the client has not received the mob yet, so retry (bounded). */
    private void sendLeaderAttackStep(String tag, int times, int attempt, Runnable next) {
        try {
            long id = sendBot("attackNearest", ",\"target\":\"zombie\",\"times\":" + times
                    + ",\"range\":3.5,\"intervalMs\":700");
            awaitAck(id, 600, "behaviour.leader-attack-sent." + tag, ack -> {
                if (!ack.ok() && attempt < CLIENT_SIGHT_ATTEMPTS && ack.detail().contains("no entity named zombie")) {
                    waitTicks(() -> false, 20, () -> sendLeaderAttackStep(tag, times, attempt + 1, next));
                    return;
                }
                check("behaviour.leader-attack-sent." + tag, ack.ok(), ack.detail() + " attempt=" + attempt);
                next.run();
            });
        } catch (IOException ex) {
            check("behaviour.leader-attack-sent." + tag, false, ex.toString());
            finishSuite();
        }
    }

    private Player livePlayer() {
        return Bukkit.getPlayerExact(BOT_NAME);
    }

    private String describeLeader() {
        Player p = livePlayer();
        if (p == null) {
            return "offline";
        }
        Location l = p.getLocation();
        return fmt(l.getX()) + "," + fmt(l.getY()) + "," + fmt(l.getZ()) + " health=" + fmt(p.getHealth())
                + " dead=" + p.isDead() + " entity=" + p.getEntityId();
    }

    private Location leaderNow() {
        Player p = livePlayer();
        return p == null ? null : p.getLocation();
    }

    private Army liveArmy() {
        Player p = livePlayer();
        return p == null ? null : host.armies().armyOfLeader(p.getUniqueId()).orElse(null);
    }

    /** Current server-side location of every unit of the army, keyed by the unit's internal id. */
    private Map<UUID, Location> unitLocations(Army army) {
        Map<UUID, Location> out = new LinkedHashMap<>();
        if (army != null) {
            for (Bot bot : army.bots()) {
                NPC npc = host.armies().npc(bot);
                // Only a spawned NPC has a live position; a stored location is not a measurement.
                if (npc != null && npc.isSpawned() && npc.getEntity() != null) {
                    out.put(bot.id(), npc.getEntity().getLocation().clone());
                }
            }
        }
        return out;
    }

    /** Per-unit diagnostics for a failing check: spawned flag, live position, configured mode, activity, navigation. */
    private String describeUnits(Army army) {
        if (army == null) {
            return "no army";
        }
        StringBuilder sb = new StringBuilder();
        UUID target = army.target();
        Entity targetEntity = target == null ? null : Bukkit.getEntity(target);
        sb.append(" armyTarget=").append(target).append(" targetAlive=")
                .append(targetEntity != null && targetEntity.isValid());
        for (Bot bot : army.bots()) {
            NPC npc = host.armies().npc(bot);
            boolean spawned = npc != null && npc.isSpawned() && npc.getEntity() != null;
            sb.append(" [").append(bot.username()).append(" spawned=").append(spawned);
            if (spawned) {
                Location at = npc.getEntity().getLocation();
                sb.append(" at=").append(fmt(at.getX())).append(',').append(fmt(at.getY())).append(',')
                        .append(fmt(at.getZ())).append(" nav=").append(npc.getNavigator().isNavigating());
            }
            sb.append(" mode=").append(bot.mode()).append(" state=").append(bot.state());
            if (bot.state() == BotState.COMBAT) {
                sb.append(" combatTarget=").append(bot.combatTarget()).append(" defending=").append(bot.isDefending());
            }
            sb.append(' ').append(host.armies().navigator().describe(bot.id())).append(']');
        }
        return sb.toString();
    }

    /** Requires the client to have spawned. Polls status for up to ~30 s; the client answers before it has spawned. */
    private Step clientReady(String tag) {
        return next -> pollReady(tag, 0, next);
    }

    private void pollReady(String tag, int attempt, Runnable next) {
        try {
            long id = sendBot("status", "");
            awaitAck(id, 100, "behaviour.client-ready." + tag, ack -> {
                if (ack.raw().contains("\"spawned\":true")) {
                    check("behaviour.client-ready." + tag, true, "attempts=" + (attempt + 1));
                    next.run();
                } else if (attempt < 30) {
                    waitTicks(() -> false, 40, () -> pollReady(tag, attempt + 1, next));
                } else {
                    check("behaviour.client-ready." + tag, false, "client not spawned after 30 attempts: "
                            + abbreviate(ack.raw()));
                    finishSuite();
                }
            });
        } catch (IOException ex) {
            check("behaviour.client-ready." + tag, false, ex.toString());
            finishSuite();
        }
    }

    private static double distance(Location a, Location b) {
        return a == null || b == null || a.getWorld() != b.getWorld() ? Double.MAX_VALUE : a.distance(b);
    }

    /** Smallest displacement of any unit between two samples. Units missing from either sample count as 0. */
    private static double minDisplacement(Map<UUID, Location> before, Map<UUID, Location> now) {
        double min = Double.MAX_VALUE;
        for (Map.Entry<UUID, Location> e : now.entrySet()) {
            Location start = before.get(e.getKey());
            min = Math.min(min, start == null ? 0.0 : distance(start, e.getValue()));
        }
        return min == Double.MAX_VALUE ? 0.0 : min;
    }

    private static double maxDisplacement(Map<UUID, Location> before, Map<UUID, Location> now) {
        double max = 0.0;
        for (Map.Entry<UUID, Location> e : now.entrySet()) {
            Location start = before.get(e.getKey());
            if (start != null) {
                max = Math.max(max, distance(start, e.getValue()));
            }
        }
        return max;
    }

    /** Smallest distance between any two units. Below one block, units are stacking. */
    private static double minSpacing(Collection<Location> spots) {
        List<Location> list = new ArrayList<>(spots);
        double min = Double.MAX_VALUE;
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) {
                min = Math.min(min, distance(list.get(i), list.get(j)));
            }
        }
        return min == Double.MAX_VALUE ? Double.MAX_VALUE : min;
    }

    private static double maxDistanceFrom(Location from, Collection<Location> spots) {
        double max = 0.0;
        for (Location l : spots) {
            max = Math.max(max, distance(from, l));
        }
        return max;
    }

    private static double avgDistanceFrom(Location from, Collection<Location> spots) {
        if (spots.isEmpty()) {
            return Double.MAX_VALUE;
        }
        double sum = 0.0;
        for (Location l : spots) {
            sum += distance(from, l);
        }
        return sum / spots.size();
    }

    private static String fmt(double d) {
        return d == Double.MAX_VALUE ? "n/a" : String.format(java.util.Locale.ROOT, "%.2f", d);
    }

    private static boolean allUnits(Army army, BotState state) {
        return army != null && !army.bots().isEmpty() && army.bots().stream().allMatch(b -> b.state() == state);
    }

    private static boolean anyUnit(Army army, BotState state) {
        return army != null && army.bots().stream().anyMatch(b -> b.state() == state);
    }

    private long unitHitsOn(UUID victim) {
        return countDamage(r -> r.fromUnit() && !r.cancelled() && r.victim().equals(victim));
    }

    private Zombie spawnZombie(Location at, boolean ai) {
        return at.getWorld().spawn(at, Zombie.class, z -> {
            z.setAI(ai);
            z.setPersistent(true);
            if (!ai) {
                // A stationary target that survives the whole exchange, so the test does not depend on killing it.
                z.setMaxHealth(200.0);
                z.setHealth(200.0);
            }
        });
    }

    private void resetControlFiles() {
        try {
            Files.deleteIfExists(controlFile("bot-ack.json"));
            Files.deleteIfExists(controlFile("bot-cmd.json"));
        } catch (IOException ex) {
            check("behaviour.control-files.reset", false, ex.toString());
            finishSuite();
        }
    }

    /** Waits for the client to join as a real Player, grants operator rights, then runs the scenario. */
    private void awaitLivePlayer(Consumer<Player> then) {
        waitTicks(() -> livePlayer() != null, 2400, () -> {
            Player bot = livePlayer();
            check("behaviour.bot.joined-as-real-player", bot != null, bot == null
                    ? "no client named " + BOT_NAME + " joined within 120 s"
                    : "Player " + bot.getName() + " uuid=" + bot.getUniqueId());
            if (bot == null) {
                finishSuite();
                return;
            }
            bot.setOp(true);
            then.accept(bot);
        });
    }

    private void phaseBehaviour() {
        Bukkit.getPluginManager().registerEvents(new LiveDamageRecorder(), this);
        Bukkit.getPluginManager().registerEvents(new LeaderDeathRecorder(), this);
        resetControlFiles();
        awaitLivePlayer(bot -> runSteps(behaviourSteps(bot), 0, this::finishSuite));
    }

    private List<Step> behaviourSteps(Player bot) {
        List<Step> s = new ArrayList<>();
        s.add(verify(() -> {
            World world = bot.getWorld();
            int y = world.getHighestBlockYAt((int) BASE_X, (int) BASE_Z) + 1;
            bot.teleport(new Location(world, BASE_X, y, BASE_Z));
        }));
        s.add(pause(60));
        s.add(clientReady("start"));

        // Four units are spawned through the real chat command.
        s.add(say("spawn", "/null spawn 4 soldier"));
        s.add(waitThen(() -> liveArmy() != null && liveArmy().bots().size() == 4, 400, () -> {
            Army army = liveArmy();
            int units = army == null ? 0 : army.bots().size();
            boolean spawned = army != null && army.bots().stream().allMatch(b -> {
                NPC npc = CitizensAPI.getNPCRegistry().getById(b.npcId());
                return npc != null && npc.isSpawned();
            });
            check("behaviour.follow.units-spawned", units == 4 && spawned, "units=" + units + " allSpawned=" + spawned);
        }));
        s.add(say("follow", "/null follow"));
        s.add(pause(100));

        // A. FOLLOW: real movement, spacing, leader movement, re-path, and a chunk crossing.
        s.add(verify(() -> {
            memo.put("p0", unitLocations(liveArmy()));
            memo.put("l0", leaderNow().clone());
        }));
        s.add(walk("east", -90, 3000));
        s.add(pause(140));
        s.add(verify(this::checkFollowFirstWalk));
        s.add(verify(() -> memo.put("p1", unitLocations(liveArmy()))));
        s.add(walk("north", 0, 2000));
        s.add(pause(100));
        s.add(verify(this::checkFollowRepath));

        // B. PASSIVE: hold position, no follow, regroup, and the combat rules that apply to PASSIVE units.
        s.add(say("passive", "/null passive"));
        s.add(pause(40));
        s.add(verify(() -> {
            memo.put("pp", unitLocations(liveArmy()));
            memo.put("lp", leaderNow().clone());
        }));
        s.add(verify(this::startPassiveSampler));
        s.add(walk("south", 180, 2500));
        s.add(pause(120));
        s.add(verify(this::checkPassiveHold));
        // The same hold with the leader standing still: any displacement here cannot come from the leader walking.
        s.add(verify(() -> {
            memo.put("pp2", unitLocations(liveArmy()));
            memo.put("lp2", leaderNow().clone());
        }));
        s.add(pause(120));
        s.add(verify(this::checkPassiveHoldLeaderStill));
        s.add(verify(() -> memo.put("pr", unitLocations(liveArmy()))));
        s.add(say("regroup", "/null regroup"));
        // REGROUP must start: a silent timeout here would measure units that never regrouped.
        s.add(waitThen(() -> anyUnit(liveArmy(), BotState.REGROUP), 200, () -> check(
                "behaviour.regroup.entered", anyUnit(liveArmy(), BotState.REGROUP), describeUnits(liveArmy()))));
        s.add(waitThen(() -> allUnits(liveArmy(), BotState.PASSIVE), 600, this::checkRegroup));
        // The leader attacks a hostile mob while the army is PASSIVE: no unit may assist.
        s.add(verify(this::spawnPassiveLeaderTargetZombie));
        s.add(leaderAttacks("passive", 3));
        s.add(waitThen(() -> leaderHitsOn((UUID) memo.get("zid")) > 0, 300, this::checkLeaderAttackedWhilePassive));
        s.add(pause(200));
        s.add(verify(this::checkPassiveNoAssist));
        s.add(verify(this::removeCombatZombie));
        // A PASSIVE unit that is directly attacked defends only itself, then holds position again.
        s.add(verify(this::spawnSelfDefenseZombie));
        s.add(verify(this::damageDefenderWithZombie));
        s.add(waitThen(() -> defenderHitsMob() > 0, 300, this::checkSelfDefense));
        s.add(pause(60));
        s.add(verify(this::removeCombatZombie));
        s.add(waitThen(() -> allUnits(liveArmy(), BotState.PASSIVE), 300, this::checkDefenderReturnsToHold));

        // C. FOLLOW resumes after PASSIVE.
        s.add(say("follow-again", "/null follow"));
        s.add(pause(60));
        s.add(verify(() -> {
            traceGap("before-follow-again");
            memo.put("pc", unitLocations(liveArmy()));
            memo.put("pcLeader", describeLeader());
        }));
        s.add(walk("east", -90, 2000));
        s.add(pause(120));
        s.add(verify(this::checkFollowResumes));

        // D. Combat interrupts FOLLOW; the army returns to FOLLOW afterwards.
        s.add(verify(this::spawnCombatZombieForFollow));
        s.add(leaderAttacks("follow", 3));
        s.add(waitThen(() -> unitHitsOn(((UUID) memo.get("zid"))) > 0, 400, this::checkFollowCombatHits));
        s.add(verify(this::removeCombatZombie));
        s.add(waitThen(() -> !anyUnit(liveArmy(), BotState.COMBAT), 300, this::checkCombatReleased));
        s.add(verify(() -> {
            memo.put("pd", unitLocations(liveArmy()));
            memo.put("pdLeader", describeLeader());
        }));
        s.add(walk("east", -90, 2000));
        s.add(pause(120));
        s.add(verify(this::checkFollowAfterCombat));

        // E. GUARD: real area control, defence inside the area, no pursuit outside it.
        s.add(say("guard", "/null guard"));
        s.add(verify(() -> {
            Player p = livePlayer();
            check("behaviour.guard.leader-alive-at-start", p != null && !p.isDead(), "leader=" + describeLeader());
            memo.put("g", leaderNow().clone());
        }));
        s.add(pause(60));
        s.add(walk("west", 90, 3000));
        s.add(pause(140));
        s.add(verify(this::checkGuardHoldsArea));
        s.add(walk("east", -90, 3000));
        s.add(pause(60));
        s.add(verify(this::spawnGuardInsideZombie));
        s.add(waitThen(() -> unitHitsOn((UUID) memo.get("zid")) > 0, 400, this::checkGuardDefendsInside));
        s.add(verify(this::removeCombatZombie));
        s.add(waitThen(() -> !anyUnit(liveArmy(), BotState.COMBAT), 300, this::checkGuardReturnsAfterCombat));
        s.add(walk("west", 90, 3000));
        s.add(pause(60));
        s.add(verify(this::spawnGuardOutsideZombie));
        s.add(waitThen(() -> zombieHitsLeader((UUID) memo.get("zid")) > 0, 300, () -> { }));
        s.add(pause(40));
        s.add(verify(this::checkGuardNoPursuit));
        s.add(verify(this::removeCombatZombie));

        // F. A mode change cancels guard navigation: units follow the leader again.
        s.add(say("follow-cancels-guard", "/null follow"));
        s.add(pause(160));
        s.add(verify(this::checkFollowCancelsGuard));

        // G. Guard again at the current position; the guard point is saved for the restart phase.
        s.add(say("guard-again", "/null guard"));
        s.add(pause(100));
        s.add(verify(this::checkGuardReassigned));

        // H. Navigation safety on a real failed path: a sealed box cannot be reached, so the probe's path fails.
        s.add(verify(this::navSafetyStart));
        s.add(waitThen(() -> navGuarded != null && !navGuarded.getNavigator().isNavigating(), 400,
                this::checkNavSafety));
        s.add(verify(this::navSafetyRecover));
        s.add(waitThen(this::navSafetyRecovered, 400, this::checkNavSafetyRecovery));
        // A destination beyond Citizens' pathfinding range: navigation cannot plan it, so it is the closest reliable
        // trigger for a STUCK cancellation. Both probes ask for it; the guarded one must never be placed there.
        s.add(verify(this::navFarStart));
        s.add(pause(400));
        s.add(verify(this::checkNavFar));
        s.add(verify(this::navSafetyCleanup));
        return s;
    }

    private void checkFollowFirstWalk() {
        Army army = liveArmy();
        Map<UUID, Location> before = castMap("p0");
        Location l0 = (Location) memo.get("l0");
        Location leader = leaderNow();
        Map<UUID, Location> now = unitLocations(army);
        double leaderMoved = distance(l0, leader);
        check("behaviour.follow.leader-moved", leaderMoved >= 8.0, "leaderMoved=" + fmt(leaderMoved));
        double minMoved = minDisplacement(before, now);
        check("behaviour.follow.units-moved-measurably", now.size() == 4 && minMoved >= 3.0,
                "units=" + now.size() + " minDisplacement=" + fmt(minMoved));
        double spacing = minSpacing(now.values());
        check("behaviour.follow.no-stacking", spacing >= 1.0, "minSpacing=" + fmt(spacing));
        double far = maxDistanceFrom(leader, now.values());
        check("behaviour.follow.units-keep-up", far <= KEEP_UP_LIMIT, "maxDistanceToLeader=" + fmt(far));
        boolean crossed = (l0.getBlockX() >> 4) != (leader.getBlockX() >> 4);
        check("behaviour.follow.continues-after-chunk-crossing", crossed && far <= KEEP_UP_LIMIT,
                "chunkCrossed=" + crossed + " maxDistanceToLeader=" + fmt(far));
    }

    private void checkFollowRepath() {
        Map<UUID, Location> p1 = castMap("p1");
        Map<UUID, Location> now = unitLocations(liveArmy());
        Location leader = leaderNow();
        double avgZBefore = avgZ(p1.values());
        double avgZNow = avgZ(now.values());
        double far = maxDistanceFrom(leader, now.values());
        check("behaviour.follow.repath-after-second-move", avgZBefore - avgZNow >= 1.5 && far <= KEEP_UP_LIMIT,
                "averageZ " + fmt(avgZBefore) + " -> " + fmt(avgZNow) + " maxDistanceToLeader=" + fmt(far)
                        + " leader=" + describeLeader() + describeUnits(liveArmy()));
    }

    /** Per-unit events while the PASSIVE walk window runs: a unit moving more than 0.3 blocks, with its context. */
    private final List<String> passiveEvents = new ArrayList<>();
    /**
     * Per-unit displacement segments for the walking PASSIVE window. The leader walks through the army, and a player
     * body pushes a living entity, so a unit may be displaced while the leader is within
     * {@link #PASSIVE_CONTACT_DISTANCE}. Only the intervals in contact are excluded from the hold bound. Every
     * non-contact interval is measured, from where it started to where it ended, against the unchanged bound.
     */
    private final Map<UUID, PassiveTrace> passiveTraces = new HashMap<>();
    private static final double PASSIVE_CONTACT_DISTANCE = 1.0;

    /** One unit's walking-window state: the largest non-contact displacement so far and the open segment. */
    private static final class PassiveTrace {
        Location segmentStart;
        Location lastFree;
        boolean inContact;
        boolean contacted;
        double maxSegment;
        int contactEpisodes;
    }
    private org.bukkit.scheduler.BukkitTask passiveSampler;
    private final Set<UUID> passiveFlagged = new HashSet<>();
    private int passiveTick;

    /**
     * Samples every 2 ticks during the PASSIVE window and records the first moment each unit leaves its hold spot by more
     * than 0.3 blocks, with the leader distance, the unit's speed, its state and its navigation owner.
     */
    private void startPassiveSampler() {
        passiveEvents.clear();
        passiveTraces.clear();
        Map<UUID, Location> pp = castMap("pp");
        for (Map.Entry<UUID, Location> e : pp.entrySet()) {
            PassiveTrace tr = new PassiveTrace();
            tr.segmentStart = e.getValue().clone();
            tr.lastFree = e.getValue().clone();
            passiveTraces.put(e.getKey(), tr);
        }
        passiveFlagged.clear();
        passiveTick = 0;
        passiveSampler = new BukkitRunnable() {
            @Override
            public void run() {
                passiveTick += 2;
                Army army = liveArmy();
                if (army == null) {
                    return;
                }
                updatePassiveTraces(army, passiveTick, passiveFlagged);
            }
        }.runTaskTimer(this, 2L, 2L);
    }

    /**
     * Advances every unit's segment state by one observation. A unit enters contact when the leader is within
     * {@link #PASSIVE_CONTACT_DISTANCE} of it. Leaving contact opens a new segment. Non-contact segments are closed
     * into {@code maxSegment}, which is the only quantity the walking-window bound reads.
     */
    private void updatePassiveTraces(Army army, int tick, Set<UUID> flagged) {
        Map<UUID, Location> pp = castMap("pp");
        Location leaderAt = leaderNow();
        int index = 0;
        for (Bot bot : army.bots()) {
            index++;
            NPC npc = CitizensAPI.getNPCRegistry().getById(bot.npcId());
            PassiveTrace tr = passiveTraces.get(bot.id());
            if (npc == null || !npc.isSpawned() || npc.getEntity() == null || tr == null) {
                continue;
            }
            Location at = npc.getEntity().getLocation();
            boolean contact = leaderAt != null && at.distance(leaderAt) <= PASSIVE_CONTACT_DISTANCE;
            if (contact && !tr.inContact) {
                // Entering contact closes the non-contact segment at the last position that was free of contact.
                tr.maxSegment = Math.max(tr.maxSegment, tr.segmentStart.distance(tr.lastFree));
                tr.inContact = true;
                tr.contacted = true;
                tr.contactEpisodes++;
            } else if (!contact && tr.inContact) {
                tr.inContact = false;
                tr.segmentStart = at.clone();
            }
            if (!contact) {
                tr.lastFree = at.clone();
            }
            Location start = pp.get(bot.id());
            if (start != null && !flagged.contains(bot.id()) && at.distance(start) > 0.3) {
                flagged.add(bot.id());
                passiveEvents.add("t=" + tick + " unit" + index + " disp=" + fmt(at.distance(start))
                        + " leaderDist=" + (leaderAt == null ? "?" : fmt(at.distance(leaderAt)))
                        + (contact ? " CONTACT" : " NO-CONTACT")
                        + " speed=" + fmt(npc.getEntity().getVelocity().length())
                        + " state=" + bot.state() + " " + host.armies().navigator().describe(bot.id()));
            }
        }
    }

    private void stopPassiveSampler() {
        if (passiveSampler != null) {
            passiveSampler.cancel();
            passiveSampler = null;
        }
    }

    /** The largest non-contact displacement of any unit, closing the open segment at the current position. */
    private double passiveMaxSegment(Army army) {
        double max = 0.0;
        for (Bot bot : army.bots()) {
            PassiveTrace tr = passiveTraces.get(bot.id());
            if (tr == null) {
                continue;
            }
            double seg = tr.maxSegment;
            if (!tr.inContact) {
                NPC npc = CitizensAPI.getNPCRegistry().getById(bot.npcId());
                if (npc != null && npc.isSpawned() && npc.getEntity() != null) {
                    seg = Math.max(seg, tr.segmentStart.distance(npc.getEntity().getLocation()));
                }
            } else {
                seg = Math.max(seg, tr.segmentStart.distance(tr.lastFree));
            }
            max = Math.max(max, seg);
        }
        return max;
    }

    private String passiveTraceSummary() {
        StringBuilder b = new StringBuilder("[");
        passiveTraces.forEach((id, tr) -> b.append(id.toString(), 0, 8).append(" contacts=").append(tr.contactEpisodes)
                .append(" maxSegment=").append(fmt(tr.maxSegment)).append(tr.inContact ? " endInContact" : "")
                .append("; "));
        return b.append("]").toString();
    }

    private void checkPassiveHold() {
        if (passiveSampler != null) {
            stopPassiveSampler();
        }
        Army army = liveArmy();
        Map<UUID, Location> pp = castMap("pp");
        Map<UUID, Location> now = unitLocations(army);
        double leaderMoved = distance((Location) memo.get("lp"), leaderNow());
        // One final observation closes the current segment at the check instant, not at the last 2-tick sample.
        updatePassiveTraces(army, passiveTick, passiveFlagged);
        // Movement during contact with the leader is excluded; every non-contact segment is bounded by 0.75.
        double maxMoved = passiveMaxSegment(army);
        long contacted = passiveTraces.values().stream().filter(tr -> tr.contacted).count();
        check("behaviour.passive.leader-moved", leaderMoved >= 4.0, "leaderMoved=" + fmt(leaderMoved));
        check("behaviour.passive.units-hold-position", maxMoved <= 0.75,
                "maxUnitDisplacement(non-contact segments)=" + fmt(maxMoved)
                + " unitsEverInContact=" + contacted
                + " traces=" + passiveTraceSummary()
                + " leaderMoved=" + fmt(leaderMoved) + " moves=" + perUnitMoves(army, pp, now)
                + " leaderLifecycle=" + leaderLifecycle + " hostileSpawns=" + hostileSpawnCount + " first=" + hostileSpawns
                + " events=" + passiveEvents + describeUnits(army));
        check("behaviour.passive.configured-mode-kept", allUnits(army, BotState.PASSIVE)
                && army.mode() == BotState.PASSIVE, "states PASSIVE=" + allUnits(army, BotState.PASSIVE));
    }

    /** Displacement of each unit between two snapshots, for failure diagnostics. */
    private String perUnitMoves(Army army, Map<UUID, Location> before, Map<UUID, Location> now) {
        StringBuilder sb = new StringBuilder("[");
        for (Bot bot : army.bots()) {
            Location a = before.get(bot.id());
            Location b = now.get(bot.id());
            sb.append(bot.username()).append('=').append(a == null || b == null ? "?" : fmt(distance(a, b))).append(' ');
        }
        return sb.append(']').toString();
    }

    private void checkRegroup() {
        Army army = liveArmy();
        Map<UUID, Location> pr = castMap("pr");
        Map<UUID, Location> now = unitLocations(army);
        double minTravel = minDisplacement(pr, now);
        double spacing = minSpacing(now.values());
        double far = maxDistanceFrom(leaderNow(), now.values());
        // The farthest unit must travel at least 3 blocks. A unit whose rebuilt slot is near its start may travel less;
        // every unit's displacement is listed so that the run shows the full picture.
        double maxTravel = 0;
        for (Map.Entry<UUID, Location> e : pr.entrySet()) {
            Location b = now.get(e.getKey());
            if (b != null) {
                maxTravel = Math.max(maxTravel, distance(e.getValue(), b));
            }
        }
        check("behaviour.regroup.distant-units-travel", maxTravel >= 3.0,
                "maxTravel=" + fmt(maxTravel) + " minTravel=" + fmt(minTravel));
        // Stacking limit: the game keeps bodies about 0.6 apart (collision box). Rows settle at 0.6-0.9, so 1.0 is not held.
        check("behaviour.regroup.spacing", spacing >= 0.5, "minSpacing=" + fmt(spacing) + " (stacking limit 0.5, body width 0.6)");
        traceGap("regroup-arrived");
        check("behaviour.regroup.arrival-restores-configured-mode", far <= KEEP_UP_LIMIT && allUnits(army, BotState.PASSIVE),
                "maxDistanceToLeader=" + fmt(far) + " PASSIVE=" + allUnits(army, BotState.PASSIVE)
                + " trace=" + gapTrace + describeUnits(army));
    }

    private void spawnPassiveLeaderTargetZombie() {
        Zombie zombie = spawnZombie(leaderNow().add(2, 0, 0), false);
        memo.put("zid", zombie.getUniqueId());
        memo.put("zombie", zombie);
    }

    private long leaderHitsOn(UUID victim) {
        return countDamage(r -> r.fromLeader() && !r.cancelled() && r.victim().equals(victim));
    }

    private void checkLeaderAttackedWhilePassive() {
        check("behaviour.passive.leader-attacks-hostile", leaderHitsOn((UUID) memo.get("zid")) > 0,
                "leader hits on the mob=" + leaderHitsOn((UUID) memo.get("zid")));
    }

    /** The PASSIVE hold window with the leader standing still. Same bound as the walking window; no bound is changed. */
    private void checkPassiveHoldLeaderStill() {
        Army army = liveArmy();
        Map<UUID, Location> pp = castMap("pp2");
        Map<UUID, Location> now = unitLocations(army);
        double leaderMoved = distance((Location) memo.get("lp2"), leaderNow());
        double maxMoved = maxDisplacement(pp, now);
        check("behaviour.passive.hold-with-leader-still", maxMoved <= 0.75, "maxUnitDisplacement=" + fmt(maxMoved)
                + " leaderMovedDuringWindow=" + fmt(leaderMoved) + " moves=" + perUnitMoves(army, pp, now)
                + describeUnits(army));
    }

    private void checkPassiveNoAssist() {
        traceGap("after-leader-attack");
        UUID zid = (UUID) memo.get("zid");
        Army army = liveArmy();
        long assists = unitHitsOn(zid);
        check("behaviour.passive.no-assist-on-leader-attack", assists == 0 && !anyUnit(army, BotState.COMBAT),
                "unit hits on the mob=" + assists + " units in COMBAT=" + anyUnit(army, BotState.COMBAT));
    }

    private void spawnSelfDefenseZombie() {
        Army army = liveArmy();
        Bot defender = army.bots().iterator().next();
        NPC npc = host.armies().npc(defender);
        Location at = npc.getEntity().getLocation().clone().add(1.5, 0, 0);
        Zombie zombie = spawnZombie(at, false);
        memo.put("zid", zombie.getUniqueId());
        memo.put("zombie", zombie);
        memo.put("defenderBot", defender.id());
        memo.put("defenderEntity", npc.getEntity().getUniqueId());
        memo.put("defenderStart", npc.getEntity().getLocation().clone());
    }

    /** The defender is hit through the Bukkit damage API with the zombie as source, so the real listeners run. */
    private void damageDefenderWithZombie() {
        Army army = liveArmy();
        UUID defenderBot = (UUID) memo.get("defenderBot");
        Bot defender = army.bot(defenderBot);
        LivingEntity body = (LivingEntity) host.armies().npc(defender).getEntity();
        body.damage(4.0, (Zombie) memo.get("zombie"));
    }

    private long defenderHitsMob() {
        UUID entity = (UUID) memo.get("defenderEntity");
        UUID zid = (UUID) memo.get("zid");
        return countDamage(r -> r.damager().equals(entity) && r.victim().equals(zid) && !r.cancelled());
    }

    private void checkSelfDefense() {
        UUID entity = (UUID) memo.get("defenderEntity");
        UUID zid = (UUID) memo.get("zid");
        long defenderHits = defenderHitsMob();
        long othersHits = countDamage(r -> r.fromUnit() && !r.damager().equals(entity) && r.victim().equals(zid));
        check("behaviour.passive.self-defense-hits", defenderHits > 0,
                "defender hits=" + defenderHits + " defender was damaged by the mob="
                        + countDamage(r -> r.victim().equals(entity) && r.damager().equals(zid)));
        check("behaviour.passive.defender-only", othersHits == 0, "other units' hits on the mob=" + othersHits);
    }

    private void checkDefenderReturnsToHold() {
        traceGap("after-self-defense");
        Army army = liveArmy();
        Map<UUID, Location> now = unitLocations(army);
        Location start = (Location) memo.get("defenderStart");
        Location at = now.get((UUID) memo.get("defenderBot"));
        double moved = distance(start, at);
        check("behaviour.passive.returns-to-hold", allUnits(army, BotState.PASSIVE) && moved <= 4.0,
                "PASSIVE=" + allUnits(army, BotState.PASSIVE) + " defender displacement=" + fmt(moved));
    }

    private void checkFollowResumes() {
        Army army = liveArmy();
        Map<UUID, Location> pc = castMap("pc");
        Map<UUID, Location> now = unitLocations(army);
        double minMoved = minDisplacement(pc, now);
        double far = maxDistanceFrom(leaderNow(), now.values());
        check("behaviour.resume.units-follow-again", allUnits(army, BotState.FOLLOW) && minMoved >= 2.0,
                "minDisplacement=" + fmt(minMoved) + " FOLLOW=" + allUnits(army, BotState.FOLLOW) + describeUnits(army));
        traceGap("after-follow-walk");
        check("behaviour.resume.units-keep-up", far <= KEEP_UP_LIMIT, "maxDistanceToLeader=" + fmt(far)
                + " leader=" + describeLeader() + " leaderAtSample=" + memo.get("pcLeader") + " trace=" + gapTrace
                + describeUnits(army));
    }

    private void spawnCombatZombieForFollow() {
        Zombie zombie = spawnZombie(leaderNow().add(2, 0, 0), false);
        memo.put("zid", zombie.getUniqueId());
        memo.put("zombie", zombie);
    }

    private void checkFollowCombatHits() {
        UUID zid = (UUID) memo.get("zid");
        // The leader's own swings must land first: without them the army has nothing to engage.
        check("behaviour.combat.leader-hit-mob", leaderHitsOn(zid) > 0, "leader hits on the mob=" + leaderHitsOn(zid));
        Player leaderNowPlayer = livePlayer();
        UUID leaderUuid = leaderNowPlayer == null ? null : leaderNowPlayer.getUniqueId();
        long friendly = countDamage(r -> r.fromUnit() && !r.cancelled() && r.victim().equals(leaderUuid));
        check("behaviour.combat.no-unit-damage-to-leader", friendly == 0, "unit hits on leader=" + friendly
                + " leaderDamage=" + leaderDamageLog);
        long hits = unitHitsOn(zid);
        check("behaviour.combat.units-assist-during-follow", hits > 0, "unit hits on the mob=" + hits
                + " armyEngaged=" + (liveArmy() != null && liveArmy().target() != null));
    }

    private void removeCombatZombie() {
        Object z = memo.remove("zombie");
        if (z instanceof Zombie zombie && !zombie.isDead()) {
            zombie.remove();
        }
    }

    private void checkCombatReleased() {
        check("behaviour.combat.released-after-target-removed", !anyUnit(liveArmy(), BotState.COMBAT),
                "units in COMBAT=" + (liveArmy() == null ? -1 : liveArmy().bots().stream()
                        .filter(b -> b.state() == BotState.COMBAT).count()));
    }

    private void checkFollowAfterCombat() {
        Army army = liveArmy();
        Map<UUID, Location> pd = castMap("pd");
        Map<UUID, Location> now = unitLocations(army);
        double minMoved = minDisplacement(pd, now);
        double far = maxDistanceFrom(leaderNow(), now.values());
        check("behaviour.combat.follow-resumes-after-combat", allUnits(army, BotState.FOLLOW)
                && minMoved >= 2.0 && far <= KEEP_UP_LIMIT,
                "FOLLOW=" + allUnits(army, BotState.FOLLOW) + " minDisplacement=" + fmt(minMoved)
                        + " maxDistanceToLeader=" + fmt(far) + " leader=" + describeLeader()
                        + " leaderAtSample=" + memo.get("pdLeader") + " leaderDamage=" + leaderDamageLog
                        + " leaderLifecycle=" + leaderLifecycle + " hostileSpawns=" + hostileSpawnCount + " first=" + hostileSpawns
                        + " trace=" + gapTrace + describeUnits(army));
    }

    private void spawnGuardInsideZombie() {
        Location g = (Location) memo.get("g");
        Zombie zombie = spawnZombie(g.clone().add(4, 0, 0), true);
        memo.put("zid", zombie.getUniqueId());
        memo.put("zombie", zombie);
    }

    private void spawnGuardOutsideZombie() {
        Location leader = leaderNow();
        Zombie zombie = spawnZombie(leader.clone().add(-3, 0, 0), true);
        memo.put("zid", zombie.getUniqueId());
        memo.put("zombie", zombie);
    }

    private void checkGuardHoldsArea() {
        Army army = liveArmy();
        Location g = (Location) memo.get("g");
        Map<UUID, Location> now = unitLocations(army);
        double far = maxDistanceFrom(g, now.values());
        double fromLeader = avgDistanceFrom(leaderNow(), now.values());
        check("behaviour.guard.units-hold-guard-area", far <= GUARD_RADIUS + 1.0,
                "max distance from guard point=" + fmt(far) + " radius=" + fmt(GUARD_RADIUS));
        check("behaviour.guard.units-do-not-follow-leader", fromLeader >= 6.0,
                "average distance to leader=" + fmt(fromLeader));
    }

    private void checkGuardDefendsInside() {
        UUID zid = (UUID) memo.get("zid");
        long hits = unitHitsOn(zid);
        long leaderHitByZombie = zombieHitsLeader(zid);
        check("behaviour.guard.defends-inside-area", hits > 0,
                "unit hits=" + hits + " zombie hits on leader=" + leaderHitByZombie);
    }

    private void checkGuardReturnsAfterCombat() {
        Army army = liveArmy();
        Location g = (Location) memo.get("g");
        double far = maxDistanceFrom(g, unitLocations(army).values());
        check("behaviour.guard.returns-to-guard-after-combat",
                allUnits(army, BotState.GUARD) && far <= GUARD_RADIUS + 1.0,
                "GUARD=" + allUnits(army, BotState.GUARD) + " maxDistanceFromGuard=" + fmt(far));
    }

    private void checkGuardNoPursuit() {
        Army army = liveArmy();
        Location g = (Location) memo.get("g");
        UUID zid = (UUID) memo.get("zid");
        long hits = unitHitsOn(zid);
        double far = maxDistanceFrom(g, unitLocations(army).values());
        check("behaviour.guard.no-pursuit-outside-area", hits == 0,
                "unit hits on the mob outside the area=" + hits + " leaderHitByMob=" + zombieHitsLeader(zid));
        check("behaviour.guard.units-stay-in-area-outside-threat", far <= GUARD_RADIUS + 1.0,
                "maxDistanceFromGuard=" + fmt(far));
    }

    private void checkFollowCancelsGuard() {
        Army army = liveArmy();
        double far = maxDistanceFrom(leaderNow(), unitLocations(army).values());
        check("behaviour.guard.follow-cancels-guard", allUnits(army, BotState.FOLLOW) && far <= KEEP_UP_LIMIT,
                "FOLLOW=" + allUnits(army, BotState.FOLLOW) + " maxDistanceToLeader=" + fmt(far)
                        + " leader=" + describeLeader() + " leaderLifecycle=" + leaderLifecycle + " hostileSpawns=" + hostileSpawnCount + " first=" + hostileSpawns + describeUnits(army));
    }

    // ------------------------------------------------------------------ navigation safety (Citizens stuck action)

    /** Centre of the sealed box (block centre, away from the army). */
    private static final double NAV_BOX_X = 60.5;
    private static final double NAV_BOX_Z = 30.5;
    /** Corners of the sealed box (block coordinates): interior x 59..61, z 29..31, walls at x 58/62 and z 28/32. */
    private static final int NAV_MIN_X = 58;
    private static final int NAV_MAX_X = 62;
    private static final int NAV_MIN_Z = 28;
    private static final int NAV_MAX_Z = 32;
    private NPC navGuarded;
    private NPC navControl;
    private Location navStart;
    private Location navControlStart;
    private Location navDest;
    private Location navOpen;
    private int navFloorY;

    /**
     * Builds a sealed stone box in open ground away from the army, spawns two villager probes west of it, and sends
     * both toward the box centre. The probe {@code ftnavguard} gets the same stuck-action setting that UnitNavigator
     * applies to army units. {@code ftnavcontrol} keeps the Citizens default. The box cannot be reached, so the path
     * fails. Physical positions are checked afterwards, not navigation state alone.
     */
    private void navSafetyStart() {
        org.bukkit.World world = leaderNow().getWorld();
        int x0 = (int) Math.floor(NAV_BOX_X);
        int z0 = (int) Math.floor(NAV_BOX_Z);
        navFloorY = world.getHighestBlockYAt(x0, z0);
        for (int x = NAV_MIN_X; x <= NAV_MAX_X; x++) {
            for (int z = NAV_MIN_Z; z <= NAV_MAX_Z; z++) {
                for (int y = navFloorY + 1; y <= navFloorY + 4; y++) {
                    boolean wall = x == NAV_MIN_X || x == NAV_MAX_X || z == NAV_MIN_Z || z == NAV_MAX_Z;
                    boolean roof = y == navFloorY + 4;
                    if (wall || roof) {
                        world.getBlockAt(x, y, z).setType(Material.STONE, false);
                    }
                }
            }
        }
        navDest = new Location(world, NAV_BOX_X, navFloorY + 1, NAV_BOX_Z);
        navStart = new Location(world, NAV_BOX_X - 10, navFloorY + 1, NAV_BOX_Z);
        navControlStart = new Location(world, NAV_BOX_X - 10, navFloorY + 1, NAV_BOX_Z - 6);
        navOpen = new Location(world, NAV_BOX_X - 10, navFloorY + 1, NAV_BOX_Z + 6);
        navGuarded = CitizensAPI.getNPCRegistry().createNPC(org.bukkit.entity.EntityType.VILLAGER, "ftnavguard");
        navControl = CitizensAPI.getNPCRegistry().createNPC(org.bukkit.entity.EntityType.VILLAGER, "ftnavcontrol");
        if (!navGuarded.spawn(navStart) || !navControl.spawn(navControlStart)) {
            check("navigation.probes-spawned", false, "a navigation probe could not spawn");
            return;
        }
        navGuarded.getNavigator().getDefaultParameters().stuckAction(null);
        navGuarded.getNavigator().setTarget(navDest);
        navControl.getNavigator().setTarget(navDest);
        memo.put("navStartAt", navGuarded.getEntity().getLocation().clone());
    }

    private static boolean insideNavBox(Location l, int floorY) {
        int x = l.getBlockX();
        int z = l.getBlockZ();
        int y = l.getBlockY();
        return x >= NAV_MIN_X && x <= NAV_MAX_X && z >= NAV_MIN_Z && z <= NAV_MAX_Z && y >= floorY + 1 && y <= floorY + 3;
    }

    private void checkNavSafety() {
        Location start = navStart;
        Location at = navGuarded.getEntity().getLocation();
        Location controlAt = navControl.getEntity().getLocation();
        boolean inside = insideNavBox(at, navFloorY);
        double toDest = at.distance(navDest);
        double fromStart = at.distance(start);
        boolean ended = !navGuarded.getNavigator().isNavigating();
        String evidence = "start=" + loc(start) + " end=" + loc(at) + " toDest=" + fmt(toDest)
                + " navigating=" + !ended + " controlEnd=" + loc(controlAt)
                + " controlInside=" + insideNavBox(controlAt, navFloorY)
                + " controlToDest=" + fmt(controlAt.distance(navDest));
        check("navigation.guarded.no-teleport-to-destination", !inside && toDest > 2.5, evidence);
        check("navigation.guarded.no-teleport-unrelated", fromStart <= 12.0, "fromStart=" + fmt(fromStart) + " " + evidence);
        check("navigation.guarded.failed-path-ends", ended, evidence);
    }

    private void navSafetyRecover() {
        navGuarded.getNavigator().setTarget(navOpen);
    }

    private boolean navSafetyRecovered() {
        return navGuarded.getEntity().getLocation().distance(navOpen) <= 2.5;
    }

    private void checkNavSafetyRecovery() {
        Location at = navGuarded.getEntity().getLocation();
        check("navigation.guarded.recovers-after-failure", at.distance(navOpen) <= 2.5,
                "end=" + loc(at) + " target=" + loc(navOpen) + " distance=" + fmt(at.distance(navOpen)));
    }

    private void navSafetyCleanup() {
        for (NPC npc : java.util.Arrays.asList(navGuarded, navControl)) {
            if (npc != null) {
                npc.destroy();
            }
        }
        navGuarded = null;
        navControl = null;
        org.bukkit.World world = leaderNow().getWorld();
        for (int x = NAV_MIN_X; x <= NAV_MAX_X; x++) {
            for (int z = NAV_MIN_Z; z <= NAV_MAX_Z; z++) {
                for (int y = navFloorY + 1; y <= navFloorY + 4; y++) {
                    world.getBlockAt(x, y, z).setType(Material.AIR, false);
                }
            }
        }
    }

    private Location navFar;

    private void navFarStart() {
        org.bukkit.World world = leaderNow().getWorld();
        navFar = new Location(world, navStart.getX() - 120.0, navFloorY + 1, navStart.getZ());
        navGuarded.getNavigator().setTarget(navFar);
        navControl.getNavigator().setTarget(navFar);
    }

    /**
     * The stuck action of the probe's default navigation parameters, read from the live Citizens object. Read by
     * reflection so the harness does not depend on an accessor whose exact signature was not compiled locally. The
     * result is the runtime class name, or "null" when the action is disabled.
     */
    private static String stuckActionOf(NPC npc) {
        try {
            Object params = npc.getNavigator().getDefaultParameters();
            Object value = params.getClass().getMethod("stuckAction").invoke(params);
            return value == null ? "null" : value.getClass().getName();
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return "unavailable: " + ex.getClass().getSimpleName();
        }
    }

    private void checkNavFar() {
        // The guarded probe was re-targeted three times since its stuck action was cleared; the setting must persist.
        String guardedStuck = stuckActionOf(navGuarded);
        String controlStuck = stuckActionOf(navControl);
        check("navigation.stuck-action.persists-across-retarget", "null".equals(guardedStuck),
                "guardedDefaultStuckAction=" + guardedStuck + " controlDefaultStuckAction=" + controlStuck);
        Location guardedAt = navGuarded.getEntity().getLocation();
        Location controlAt = navControl.getEntity().getLocation();
        double guardedToFar = guardedAt.distance(navFar);
        double controlToFar = controlAt.distance(navFar);
        check("navigation.far-target.guarded-no-teleport", guardedToFar > 2.5,
                "targetDistance=" + fmt(navFar.distance(navStart)) + " guardedEnd=" + loc(guardedAt)
                        + " guardedToFar=" + fmt(guardedToFar) + " navigating=" + navGuarded.getNavigator().isNavigating()
                        + " controlEnd=" + loc(controlAt) + " controlToFar=" + fmt(controlToFar)
                        + " controlTeleportedToFar=" + (controlToFar <= 2.5));
    }

    private static String loc(Location l) {
        return fmt(l.getX()) + "," + fmt(l.getY()) + "," + fmt(l.getZ());
    }

    private void checkGuardReassigned() {
        Army army = liveArmy();
        Location guard = army == null ? null : army.guardPoint();
        double far = guard == null ? Double.MAX_VALUE : maxDistanceFrom(guard, unitLocations(army).values());
        check("behaviour.guard.reassigned-holds-area", guard != null && far <= GUARD_RADIUS + 1.0
                && allUnits(army, BotState.GUARD), "maxDistanceFromGuard=" + fmt(far)
                        + " guard=" + (guard == null ? "none" : fmt(guard.getX()) + "," + fmt(guard.getZ()))
                        + " leaderLifecycle=" + leaderLifecycle + " hostileSpawns=" + hostileSpawnCount + " first=" + hostileSpawns + describeUnits(army));
        if (guard != null) {
            try {
                Files.writeString(controlFile(GUARD_FILE), guard.getWorld().getName() + " " + guard.getX() + " "
                        + guard.getY() + " " + guard.getZ(), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                check("behaviour.guard.saved-for-restart", false, ex.toString());
            }
        }
    }

    private long zombieHitsLeader(UUID zombie) {
        Player p = livePlayer();
        if (p == null) {
            return 0;
        }
        return countDamage(r -> r.damager().equals(zombie) && r.victim().equals(p.getUniqueId()) && !r.cancelled());
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, Location> castMap(String key) {
        return (Map<UUID, Location>) memo.getOrDefault(key, new LinkedHashMap<UUID, Location>());
    }

    private static double avgZ(Collection<Location> spots) {
        if (spots.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (Location l : spots) {
            sum += l.getZ();
        }
        return sum / spots.size();
    }

    /** Phase 7: a new server on the same data directory. The army must come back exactly as it was saved. */
    private void phaseBehaviourRestart() {
        Bukkit.getPluginManager().registerEvents(new LiveDamageRecorder(), this);
        resetControlFiles();
        awaitLivePlayer(bot -> {
            Location expected = readGuardExpected();
            List<Step> s = new ArrayList<>();
            s.add(clientReady("restart"));
            s.add(waitThen(() -> liveArmy() != null && liveArmy().bots().size() == 4, 600, () -> {
                Army army = liveArmy();
                check("behaviour.restart.army-restored", army != null && army.bots().size() == 4,
                        "units=" + (army == null ? -1 : army.bots().size()));
                if (army == null) {
                    return;
                }
                check("behaviour.restart.mode-guard-restored", army.mode() == BotState.GUARD
                        && army.bots().stream().allMatch(b -> b.mode() == BotState.GUARD), "armyMode=" + army.mode());
                double drift = expected == null || army.guardPoint() == null ? Double.MAX_VALUE
                        : distance(expected, army.guardPoint());
                check("behaviour.restart.guard-point-restored", drift <= 0.5, "guard drift=" + fmt(drift));
                long distinctNpcs = army.bots().stream().map(Bot::npcId).distinct().count();
                boolean npcsAlive = army.bots().stream().allMatch(b -> {
                    NPC npc = CitizensAPI.getNPCRegistry().getById(b.npcId());
                    return npc != null;
                });
                check("behaviour.restart.units-restored-once", distinctNpcs == 4 && npcsAlive,
                        "distinctNpcs=" + distinctNpcs + " allNpcsPresent=" + npcsAlive);
            }));
            s.add(walk("west", 90, 2500));
            s.add(pause(140));
            s.add(verify(() -> {
                Army army = liveArmy();
                if (army == null || expected == null) {
                    check("behaviour.restart.guard-behaviour-restored", false, "army or guard point missing");
                    return;
                }
                Map<UUID, Location> now = unitLocations(army);
                double far = maxDistanceFrom(expected, now.values());
                double fromLeader = avgDistanceFrom(leaderNow(), now.values());
                check("behaviour.restart.guard-behaviour-restored", far <= GUARD_RADIUS + 1.0 && fromLeader >= 6.0
                                && allUnits(army, BotState.GUARD),
                        "maxDistanceFromGuard=" + fmt(far) + " averageDistanceToLeader=" + fmt(fromLeader));
            }));
            s.add(verify(this::cleanupRestartArmy));
            runSteps(s, 0, this::finishSuite);
        });
    }

    private Location readGuardExpected() {
        try {
            String[] parts = Files.readString(controlFile(GUARD_FILE), StandardCharsets.UTF_8).trim().split(" ");
            World world = Bukkit.getWorld(parts[0]);
            return new Location(world, Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                    Double.parseDouble(parts[3]));
        } catch (IOException | RuntimeException ex) {
            check("behaviour.restart.expected-guard-readable", false, ex.toString());
            return null;
        }
    }

    private void cleanupRestartArmy() {
        Army army = liveArmy();
        if (army == null) {
            check("behaviour.cleanup.army-removed", false, "no army to remove");
            return;
        }
        List<Integer> npcIds = army.bots().stream().map(Bot::npcId).toList();
        host.armies().destroyArmy(army);
        boolean npcsGone = npcIds.stream().allMatch(id -> CitizensAPI.getNPCRegistry().getById(id) == null);
        check("behaviour.cleanup.army-removed", npcsGone && host.armies().armyOfLeader(livePlayer().getUniqueId()).isEmpty(),
                "npcsGone=" + npcsGone);
    }


    // ---------------------------------------------------------------- phase 11: physical construction

    private static final String BUILD_A = "FtLeaderA";
    private static final String BUILD_B = "FtLeaderB";
    /** Leader feet columns for the two construction sites. 80 blocks apart, so the footprints never touch. */
    private static final int SITE_A_X = 400;
    private static final int SITE_A_Z = 0;
    private static final int SITE_B_X = 400;
    private static final int SITE_B_Z = 80;
    /** Third site for the cancel build, so it never overlaps the stair build at site B. */
    private static final int SITE_C_X = 500;
    /** Vanilla reach from the eyes. Every placement must be within this distance of the block centre. */
    private static final double BUILD_REACH = 4.5;

    private BuildSession wallSession;
    private BuildSession stairSession;
    private BuildSession towerSession;
    private Army buildArmyA;
    private Army buildArmyB;
    private Location siteA;
    private Location siteB;
    private int placedAtPause;
    private int placedAtCancel;

    private void phaseConstruction() throws IOException {
        List<String> clients = List.of(BUILD_A, BUILD_B);
        phaseActivationMode(clients, VoidLinkMode.ACTIVATION_ONLY,
                () -> runBuildSteps(constructionSteps(clients), 0, () -> finishConstruction(clients)));
    }

    private static String worldState(World world, int x, int y, int z) {
        return world.getBlockAt(x, y, z).getBlockData().getAsString();
    }

    private static String canonicalState(String state) {
        return Bukkit.createBlockData(state).getAsString();
    }

    private static String tail(String text) {
        return text == null ? "null" : text.length() > 300 ? text.substring(text.length() - 300) : text;
    }

    private void runBuildSteps(List<Consumer<Runnable>> steps, int index, Runnable done) {
        if (index == steps.size()) {
            done.run();
            return;
        }
        steps.get(index).accept(() -> runBuildSteps(steps, index + 1, done));
    }

    /** Sends a chat command as the client and checks that the reply contains the needle. */
    private void expectReply(String client, String command, String needle, String checkName, Runnable next) {
        clientSays(client, command, ack -> clientMessages(client, text -> {
            check(checkName, text.contains(needle), "needle='" + needle + "' reply=" + tail(text));
            next.run();
        }));
    }

    /** Builder state for a failing check: activity, mode, NPC position, navigation, current block and standing spot. */
    private String builderSnapshot(BuildSession s, Army army) {
        if (s == null || army == null) {
            return "no session";
        }
        StringBuilder out = new StringBuilder();
        for (Bot b : army.bots()) {
            NPC npc = host.armies().npc(b);
            out.append(b.username()).append('[').append(b.state()).append(" mode=").append(b.mode());
            if (npc == null || !npc.isSpawned() || npc.getEntity() == null) {
                out.append(" npc=unspawned");
            } else {
                Location l = npc.getEntity().getLocation();
                out.append(String.format(java.util.Locale.ROOT, " at=%.1f,%.1f,%.1f nav=%s", l.getX(), l.getY(), l.getZ(),
                        npc.getNavigator().isNavigating()));
            }
            BuildTaskQueue.Task t = s.currentTask(b.id());
            if (t == null) {
                out.append(" task=none");
            } else {
                out.append(" task=").append(t.x()).append(',').append(t.y()).append(',').append(t.z())
                        .append(' ').append(t.status()).append(" retries=").append(t.retries());
            }
            int[] site = s.site(b.id());
            out.append(" site=").append(site == null ? "none" : site[0] + "," + site[1] + "," + site[2])
                    .append(" step=").append(s.lastStep(b.id())).append("] ");
        }
        return out.toString() + " lastFault=" + s.lastFault() + " lastFailure=" + s.lastFailure();
    }

    private boolean sessionPresent(Army army) {
        return army != null && host.builds().session(army.id()).isPresent();
    }

    /** Levels a stone platform beside the leader's column and clears the air above it. Returns the leader's feet spot. */
    private Location prepareSite(int x0, int z0) {
        World world = Bukkit.getWorlds().get(0);
        int feet = world.getHighestBlockYAt(x0, z0) + 1;
        for (int x = x0 - 2; x <= x0 + 8; x++) {
            for (int z = z0 + 1; z <= z0 + 7; z++) {
                world.getBlockAt(x, feet - 1, z).setType(Material.STONE, false);
                for (int y = feet; y <= feet + 5; y++) {
                    world.getBlockAt(x, y, z).setType(Material.AIR, false);
                }
            }
        }
        return new Location(world, x0 + 0.5, feet, z0 + 0.5, 0f, 0f);
    }

    /** Spawns the army through the real chat command. Records the army of each leader. */
    private void spawnUnits(String client, int count, Runnable next) {
        Player leader = player(client);
        clientSays(client, "/null spawn " + count + " soldier", ack -> waitTicks(
                () -> armyOf(leader).map(a -> a.bots().size() == count).orElse(false), 600, () -> {
                    Optional<Army> army = armyOf(leader);
                    check("construction.spawn." + client, army.isPresent() && army.get().bots().size() == count,
                            army.map(a -> armyEvidence(client, a)).orElse("no army for " + client));
                    if (army.isEmpty()) {
                        finishSuite();
                        return;
                    }
                    if (client.equals(BUILD_A)) {
                        buildArmyA = army.get();
                    } else {
                        buildArmyB = army.get();
                    }
                    next.run();
                }));
    }

    private List<Consumer<Runnable>> constructionSteps(List<String> clients) {
        List<Consumer<Runnable>> steps = new ArrayList<>();
        steps.add(next -> {
            Player a = player(BUILD_A);
            Player b = player(BUILD_B);
            a.setOp(true);
            b.setOp(true);
            siteA = prepareSite(SITE_A_X, SITE_A_Z);
            siteB = prepareSite(SITE_B_X, SITE_B_Z);
            a.teleport(siteA);
            b.teleport(siteB);
            next.run();
        });
        steps.add(next -> spawnUnits(BUILD_A, 2, next));
        steps.add(next -> spawnUnits(BUILD_B, 1, next));

        // Rejections: each one leaves no session behind.
        steps.add(next -> expectReply(BUILD_A, "/null build ft-bad-block",
                "cannot place these block states: minecraft:not_a_real_block", "construction.reject.unknown-block", next));
        steps.add(next -> expectReply(BUILD_A, "/null build ft-bad-version", "Unsupported Sponge schematic version 1",
                "construction.reject.bad-version", next));
        steps.add(next -> expectReply(BUILD_A, "/null build ../evil", "Invalid schematic name",
                "construction.reject.path-traversal", next));
        steps.add(next -> expectReply(BUILD_A, "/null build ft-missing", "No schematic named 'ft-missing'",
                "construction.reject.missing-file", next));
        steps.add(next -> {
            check("construction.reject.no-session-left", !sessionPresent(buildArmyA) && !sessionPresent(buildArmyB),
                    "sessionA=" + sessionPresent(buildArmyA) + " sessionB=" + sessionPresent(buildArmyB));
            next.run();
        });

        // Two armies start builds at the same time. Army A has two builders, army B has one.
        steps.add(next -> clientSays(BUILD_A, "/null build ft-wall", ack -> waitTicks(
                () -> sessionPresent(buildArmyA), 400, () -> {
                    wallSession = host.builds().session(buildArmyA.id()).orElse(null);
                    check("construction.start.wall", wallSession != null && wallSession.totalPlanned() == 24,
                            wallSession == null ? "no session; ack=" + tail(ack.detail())
                                    : "total=" + wallSession.totalPlanned() + " skippedAir=" + wallSession.skippedAir());
                    next.run();
                })));
        steps.add(next -> clientSays(BUILD_B, "/null build ft-stair 0", ack -> waitTicks(
                () -> sessionPresent(buildArmyB), 400, () -> {
                    stairSession = host.builds().session(buildArmyB.id()).orElse(null);
                    boolean both = stairSession != null && sessionPresent(buildArmyA) && sessionPresent(buildArmyB);
                    check("construction.concurrent.two-armies-building", both && stairSession.totalPlanned() == 3,
                            "stairTotal=" + (stairSession == null ? -1 : stairSession.totalPlanned())
                                    + " wallRunning=" + sessionPresent(buildArmyA)
                                    + " ack=" + tail(ack.detail()));
                    next.run();
                })));
        steps.add(next -> expectReply(BUILD_A, "/null build ft-wall", "already has an active build",
                "construction.duplicate.second-build-refused", next));
        steps.add(next -> expectReply(BUILD_A, "/null build status", "Build 'ft-wall'",
                "construction.status.reports-progress", next));

        // Pause: no progress while paused; builders show BUILD_PAUSED.
        steps.add(next -> expectReply(BUILD_A, "/null build pause", "Construction paused",
                "construction.pause.accepted", next));
        steps.add(next -> waitTicks(() -> wallSession != null && wallSession.paused(), 200, () -> {
            placedAtPause = wallSession == null ? -1 : wallSession.placed();
            check("construction.pause.session-paused", wallSession != null && wallSession.paused(),
                    "placed=" + placedAtPause + " total=" + (wallSession == null ? -1 : wallSession.totalPlanned()));
            next.run();
        }));
        steps.add(next -> waitTicks(() -> false, 100, () -> {
            int after = wallSession == null ? -2 : wallSession.placed();
            boolean paused = buildArmyA.bots().stream().allMatch(b -> b.state() == BotState.BUILD_PAUSED);
            check("construction.pause.no-progress-while-paused", after == placedAtPause,
                    "before=" + placedAtPause + " after=" + after);
            check("construction.pause.builders-show-paused", paused, "states=" + buildArmyA.bots().stream()
                    .map(b -> b.state().name()).toList() + " " + builderSnapshot(wallSession, buildArmyA));
            next.run();
        }));
        steps.add(next -> expectReply(BUILD_A, "/null build resume", "resumed",
                "construction.resume.accepted", next));
        steps.add(next -> waitTicks(() -> wallSession != null && (wallSession.placed() > placedAtPause
                || !sessionPresent(buildArmyA)), 600, () -> {
            check("construction.resume.progresses", wallSession != null && (wallSession.placed() > placedAtPause
                    || !sessionPresent(buildArmyA)), "placedAtPause=" + placedAtPause + " now="
                    + (wallSession == null ? -1 : wallSession.placed()) + " " + builderSnapshot(wallSession, buildArmyA));
            next.run();
        }));

        // Both builds run to completion without any manual help.
        steps.add(next -> waitTicks(() -> !sessionPresent(buildArmyA), 3000, () -> {
            check("construction.finish.wall", wallSession != null && !sessionPresent(buildArmyA)
                    && wallSession.queue().isFinished(), "placed=" + (wallSession == null ? -1 : wallSession.placed())
                    + " failed=" + (wallSession == null ? -1 : wallSession.failed()) + " " + builderSnapshot(wallSession, buildArmyA));
            next.run();
        }));
        steps.add(next -> waitTicks(() -> !sessionPresent(buildArmyB), 3000, () -> {
            check("construction.finish.stair", stairSession != null && !sessionPresent(buildArmyB)
                    && stairSession.queue().isFinished(), "placed=" + (stairSession == null ? -1 : stairSession.placed())
                    + " failed=" + (stairSession == null ? -1 : stairSession.failed()) + " " + builderSnapshot(stairSession, buildArmyB));
            next.run();
        }));
        steps.add(next -> {
            verifyBuild("wall", wallSession, buildArmyA, 2);
            verifyWallOrientation(wallSession);
            next.run();
        });
        steps.add(next -> {
            verifyBuild("stair", stairSession, buildArmyB, 1);
            verifyStairOrientation(stairSession);
            next.run();
        });

        // Cancel: army B builds the tower. Army A cannot see or touch that build.
        steps.add(next -> {
            player(BUILD_B).teleport(prepareSite(SITE_C_X, 0));
            next.run();
        });
        steps.add(next -> clientSays(BUILD_B, "/null build ft-tower", ack -> waitTicks(
                () -> sessionPresent(buildArmyB), 400, () -> {
                    towerSession = host.builds().session(buildArmyB.id()).orElse(null);
                    check("construction.start.tower", towerSession != null && towerSession.totalPlanned() == 54,
                            "total=" + (towerSession == null ? -1 : towerSession.totalPlanned()));
                    next.run();
                })));
        steps.add(next -> expectReply(BUILD_A, "/null build status", "No active build",
                "construction.isolation.army-a-sees-no-build", next));
        steps.add(next -> expectReply(BUILD_A, "/null build cancel", "No build is active",
                "construction.isolation.army-a-cannot-cancel-b", next));
        steps.add(next -> waitTicks(() -> towerSession != null && towerSession.placed() >= 3, 1200, () -> {
            check("construction.tower.progress-before-cancel", towerSession != null && towerSession.placed() >= 3,
                    "placed=" + (towerSession == null ? -1 : towerSession.placed()));
            next.run();
        }));
        steps.add(next -> expectReply(BUILD_B, "/null build cancel", "Construction cancelled",
                "construction.cancel.accepted", () -> {
                    placedAtCancel = towerSession == null ? -1 : towerSession.placed();
                    next.run();
                }));
        steps.add(next -> waitTicks(() -> false, 100, () -> {
            BuildTaskQueue q = towerSession == null ? null : towerSession.queue();
            check("construction.cancel.session-removed", !sessionPresent(buildArmyB), "present=" + sessionPresent(buildArmyB));
            check("construction.cancel.partial", q != null && placedAtCancel > 0 && placedAtCancel < 54,
                    "placed=" + placedAtCancel + " of 54");
            check("construction.cancel.no-placement-after-cancel", q != null && towerSession.placed() == placedAtCancel,
                    "placedAtCancel=" + placedAtCancel + " now=" + (towerSession == null ? -1 : towerSession.placed()));
            check("construction.cancel.no-claims-left", q != null && q.count(BuildTaskQueue.Status.CLAIMED) == 0
                    && q.count(BuildTaskQueue.Status.IN_PROGRESS) == 0, "claims released");
            boolean unplaced = q != null && q.tasks().stream().filter(t -> t.status() != BuildTaskQueue.Status.COMPLETED)
                    .allMatch(t -> worldState(towerSession.origin().getWorld(), t.x(), t.y(), t.z()).equals("minecraft:air"));
            check("construction.cancel.unfinished-cells-stay-air", unplaced, "pending cells not placed");
            boolean returned = buildArmyB.bots().stream().allMatch(b -> b.state() == b.mode());
            check("construction.cancel.builder-returned-to-mode", returned, "states=" + buildArmyB.bots().stream()
                    .map(b -> b.state().name() + "/" + b.mode().name()).toList());
            next.run();
        }));
        steps.add(next -> {
            verifyBuild("wall-after-cancel", wallSession, buildArmyA, 2);
            next.run();
        });

        // Lifecycle items (combat pause, reassignment after removal, restart restore) are checked in phases 12-15.
        steps.add(next -> {
            checkPhysicalPlacement();
            next.run();
        });
        return steps;
    }

    /**
     * Compares the world with the plan, one block at a time. The wall needs both builders, so the cooperation check
     * requires both bots to have placed blocks.
     */
    private void verifyBuild(String label, BuildSession s, Army army, int expectedBuilders) {
        verifyBuild(label, s, army, expectedBuilders, null, 0);
    }

    /**
     * Full check of one build. {@code knownBuilders} adds bots that are no longer in the army (removed builders still
     * placed blocks). {@code restoredTasks} counts tasks completed by a restore, which were never placed in this run.
     * {@code expectedBuilders} of zero skips the cooperation check.
     */
    private void verifyBuild(String label, BuildSession s, Army army, int expectedBuilders, Set<UUID> knownBuilders,
                             int restoredTasks) {
        if (s == null || army == null) {
            check("construction." + label + ".session-available", false, "no session");
            return;
        }
        World world = s.origin().getWorld();
        List<BuildTaskQueue.Task> tasks = s.queue().tasks();
        int mismatches = 0;
        int incomplete = 0;
        StringBuilder bad = new StringBuilder();
        for (BuildTaskQueue.Task t : tasks) {
            if (t.status() != BuildTaskQueue.Status.COMPLETED) {
                incomplete++;
            }
            String actual = worldState(world, t.x(), t.y(), t.z());
            if (!actual.equals(canonicalState(t.blockData()))) {
                mismatches++;
                if (bad.length() < 200) {
                    bad.append(t.x()).append(',').append(t.y()).append(',').append(t.z()).append(' ');
                }
            }
        }
        check("construction." + label + ".world-matches-plan", incomplete == 0 && mismatches == 0,
                "tasks=" + tasks.size() + " incomplete=" + incomplete + " mismatches=" + mismatches + " " + bad);
        List<BuildSession.Placement> placements = s.placements();
        long distinctTasks = placements.stream().map(BuildSession.Placement::taskIndex).distinct().count();
        check("construction." + label + ".no-duplicate-assignment", distinctTasks == placements.size(),
                "placements=" + placements.size() + " distinctTasks=" + distinctTasks);
        Set<UUID> botIds = new HashSet<>();
        for (Bot b : army.bots()) {
            botIds.add(b.id());
        }
        if (knownBuilders != null) {
            botIds.addAll(knownBuilders);
        }
        boolean allByArmy = placements.stream().allMatch(p -> botIds.contains(p.bot()));
        int completed = s.queue().count(BuildTaskQueue.Status.COMPLETED);
        check("construction." + label + ".placed-by-npc-tasks",
                placements.size() == s.placed() && allByArmy && completed == s.placed() + s.verifiedExisting() + s.skipped() + restoredTasks,
                "placements=" + placements.size() + " placed=" + s.placed() + " completed=" + completed
                        + " verifiedExisting=" + s.verifiedExisting() + " allByArmy=" + allByArmy);
        double maxDistance = placements.stream().mapToDouble(BuildSession.Placement::distance).max().orElse(-1);
        check("construction." + label + ".placed-within-reach", !placements.isEmpty() && maxDistance <= BUILD_REACH,
                "maxDistance=" + String.format("%.2f", maxDistance) + " limit=" + BUILD_REACH);
        Map<UUID, Integer> by = s.builtBy();
        if (expectedBuilders > 0) check("construction." + label + ".cooperation", by.size() == expectedBuilders && by.values().stream().allMatch(v -> v > 0),
                "builders=" + by.size() + " expected=" + expectedBuilders + " counts=" + by.values());
    }

    /** Facing, axis, slab type and stairs half must be exactly the schematic's values after the build. */
    private void verifyWallOrientation(BuildSession s) {
        if (s == null) {
            check("construction.wall.orientation-preserved", false, "no session");
            return;
        }
        World world = s.origin().getWorld();
        int ox = s.origin().getBlockX();
        int oy = s.origin().getBlockY();
        int oz = s.origin().getBlockZ();
        String[][] expected = {
                {"2", "1", "0", "minecraft:oak_stairs[facing=east,half=bottom]"},
                {"3", "1", "0", "minecraft:oak_stairs[facing=west,half=bottom]"},
                {"0", "1", "0", "minecraft:oak_log[axis=x]"},
                {"1", "1", "0", "minecraft:oak_log[axis=z]"},
                {"5", "1", "0", "minecraft:oak_log[axis=y]"},
                {"0", "2", "0", "minecraft:stone_brick_slab[type=top]"},
        };
        StringBuilder detail = new StringBuilder();
        boolean ok = true;
        for (String[] e : expected) {
            int x = ox + Integer.parseInt(e[0]);
            int y = oy + Integer.parseInt(e[1]);
            int z = oz + Integer.parseInt(e[2]);
            String want = canonicalState(e[3]);
            String got = worldState(world, x, y, z);
            if (!want.equals(got)) {
                ok = false;
            }
            detail.append(e[0]).append(',').append(e[1]).append(',').append(e[2]).append('=').append(got).append(' ');
        }
        check("construction.wall.orientation-preserved", ok, detail.toString());
    }

    private void verifyStairOrientation(BuildSession s) {
        if (s == null) {
            check("construction.stair.orientation-preserved", false, "no session");
            return;
        }
        World world = s.origin().getWorld();
        int ox = s.origin().getBlockX();
        int oy = s.origin().getBlockY();
        int oz = s.origin().getBlockZ();
        String got = worldState(world, ox, oy + 1, oz);
        String want = canonicalState("minecraft:oak_stairs[facing=north,half=bottom]");
        check("construction.stair.orientation-preserved", want.equals(got), "want=" + want + " got=" + got);
    }

    /** Ends the phase: removes the armies through the normal path, checks that nothing is left, then quits the clients. */
    private void finishConstruction(List<String> clients) {
        for (Army army : new ArrayList<>(host.armies().armies())) {
            host.armies().destroyArmy(army);
        }
        check("construction.cleanup.no-sessions", host.builds().sessions().isEmpty(),
                "sessions=" + host.builds().sessions().size());
        boolean held = (buildArmyA != null && host.tickets().holds(buildArmyA.id()))
                || (buildArmyB != null && host.tickets().holds(buildArmyB.id()));
        check("construction.cleanup.tickets-released", !held, "held=" + held);
        finishModeScenario(clients);
    }

    // ---------------------------------------------------------------- phases 12-15: construction lifecycle

    /** The one leader that runs the lifecycle phases 12-15 (one real client). */
    private static final String LIFE_LEADER = "FtLeaderA";
    /** Plugin data file written by phase 14 and read by phase 15. */
    private static final String RESTART_STATE = "restart-state.txt";
    /** Ticks the combat window stays open before the attacker is removed. */
    private static final int COMBAT_HOLD_TICKS = 200;

    private Zombie combatZombie;
    private int combatPlacedAt;
    private int combatPlacementsBefore;
    private Set<Integer> finishedBeforeCombat = new HashSet<>();
    private Set<UUID> knownBuilders = new HashSet<>();
    private UUID victimId;
    private UUID survivorId;
    private BuildTaskQueue.Task victimTask;
    private long deathTick = -1;
    private int savedCompleted = -1;
    private int failuresAtStart;

    private void phaseCombatLifecycle() throws IOException {
        List<String> clients = List.of(LIFE_LEADER);
        phaseActivationMode(clients, VoidLinkMode.ACTIVATION_ONLY,
                () -> runBuildSteps(combatSteps(clients), 0, () -> finishLifecycle(clients)));
    }

    private void phaseReassignLifecycle() throws IOException {
        List<String> clients = List.of(LIFE_LEADER);
        phaseActivationMode(clients, VoidLinkMode.ACTIVATION_ONLY,
                () -> runBuildSteps(reassignSteps(clients), 0, () -> finishLifecycle(clients)));
    }

    private void phaseRestartSave() throws IOException {
        List<String> clients = List.of(LIFE_LEADER);
        phaseActivationMode(clients, VoidLinkMode.ACTIVATION_ONLY,
                () -> runBuildSteps(restartSaveSteps(clients), 0, this::finishSuite));
    }

    private void phaseRestartRestore() throws IOException {
        List<String> clients = List.of(LIFE_LEADER);
        Map<String, String> saved = readRestartState();
        phaseActivationMode(clients, VoidLinkMode.ACTIVATION_ONLY,
                () -> runBuildSteps(restartRestoreSteps(clients, saved), 0, () -> finishLifecycle(clients)));
    }

    /** Operator leader, a stone site beside the leader, and the leader teleported onto it. Also starts the composite window. */
    private Consumer<Runnable> lifecycleSetup() {
        return next -> {
            Player leader = player(LIFE_LEADER);
            leader.setOp(true);
            siteA = prepareSite(SITE_A_X, SITE_A_Z);
            leader.teleport(siteA);
            failuresAtStart = failures;
            next.run();
        };
    }

    /** Starts ft-wall through the real chat command and records its session. */
    private Consumer<Runnable> startWall(String checkName) {
        return next -> clientSays(LIFE_LEADER, "/null build ft-wall", ack -> waitTicks(
                () -> sessionPresent(buildArmyA), 400, () -> {
                    wallSession = host.builds().session(buildArmyA.id()).orElse(null);
                    check(checkName, wallSession != null && wallSession.totalPlanned() == 24,
                            wallSession == null ? "no session; ack=" + tail(ack.detail())
                                    : "total=" + wallSession.totalPlanned());
                    next.run();
                }));
    }

    private Set<Integer> completedIndices(BuildSession s) {
        Set<Integer> out = new HashSet<>();
        for (BuildTaskQueue.Task t : s.queue().tasks()) {
            if (t.status() == BuildTaskQueue.Status.COMPLETED) {
                out.add(t.index());
            }
        }
        return out;
    }

    /** True when every planned block of the session has exactly its planned state in the world. */
    private boolean allBlocksMatch(BuildSession s) {
        World world = s.origin().getWorld();
        return s.queue().tasks().stream().allMatch(t ->
                worldState(world, t.x(), t.y(), t.z()).equals(canonicalState(t.blockData())));
    }

    private boolean combatEngaged() {
        return wallSession != null && combatZombie != null && buildArmyA != null && wallSession.paused()
                && wallSession.pauseReason() == BuildSession.PauseReason.COMBAT
                && combatZombie.getUniqueId().equals(buildArmyA.target());
    }

    /** Finishes a lifecycle phase: no session may remain, then the normal army and client cleanup. */
    private void finishLifecycle(List<String> clients) {
        check("construction.cleanup.no-sessions", host.builds().sessions().isEmpty(),
                "sessions=" + host.builds().sessions().size());
        finishModeScenario(clients);
    }

    private List<Consumer<Runnable>> combatSteps(List<String> clients) {
        List<Consumer<Runnable>> steps = new ArrayList<>();
        steps.add(lifecycleSetup());
        steps.add(next -> spawnUnits(LIFE_LEADER, 2, next));
        steps.add(startWall("lifecycle.combat.build-started"));
        steps.add(next -> waitTicks(() -> wallSession != null && wallSession.placed() >= 3, 1200, () -> {
            check("construction.combat.placed-before-attack", wallSession != null && wallSession.placed() >= 3,
                    "placed=" + (wallSession == null ? -1 : wallSession.placed()));
            next.run();
        }));

        // The attack is a real damage event from a hostile mob. The zombie is harness-owned: no AI, and invulnerable so
        // that the combat window stays open for the whole check instead of ending when the units kill it.
        steps.add(next -> {
            if (wallSession == null) {
                finishSuite();
                return;
            }
            finishedBeforeCombat = completedIndices(wallSession);
            combatPlacementsBefore = wallSession.placements().size();
            Player leader = player(LIFE_LEADER);
            combatZombie = leader.getWorld().spawn(leader.getLocation().add(-2, 0, 0), Zombie.class, z -> {
                z.setAI(false);
                z.setPersistent(true);
                z.setInvulnerable(true);
            });
            combatPlacedAt = wallSession.placed();
            // A real damage event on an army member (the same pattern as the liveDefense check in phase 6).
            Bot attacked = buildArmyA.bots().iterator().next();
            NPC attackedBody = host.armies().npc(attacked);
            ((LivingEntity) attackedBody.getEntity()).damage(4.0, combatZombie);
            next.run();
        });
        steps.add(next -> waitTicks(this::combatEngaged, 200, () -> {
            check("construction.combat.engaged-with-attacker", combatEngaged(),
                    "target=" + (buildArmyA == null ? null : buildArmyA.target())
                            + " zombie=" + (combatZombie == null ? null : combatZombie.getUniqueId()));
            check("construction.combat.construction-paused", wallSession != null && wallSession.paused()
                            && wallSession.pauseReason() == BuildSession.PauseReason.COMBAT,
                    "paused=" + (wallSession == null ? "n/a" : wallSession.paused() + " reason=" + wallSession.pauseReason()));
            List<Bot> bots = List.copyOf(buildArmyA.bots());
            check("construction.combat.builders-in-combat",
                    !bots.isEmpty() && bots.stream().allMatch(b -> b.state() == BotState.COMBAT),
                    "states=" + bots.stream().map(b -> b.state().name()).toList());
            boolean noClaims = wallSession.queue().count(BuildTaskQueue.Status.CLAIMED) == 0
                    && wallSession.queue().count(BuildTaskQueue.Status.IN_PROGRESS) == 0
                    && bots.stream().allMatch(b -> wallSession.currentTask(b.id()) == null);
            check("construction.combat.claims-released", noClaims, "claimed=" + wallSession.queue().count(BuildTaskQueue.Status.CLAIMED)
                    + " inProgress=" + wallSession.queue().count(BuildTaskQueue.Status.IN_PROGRESS));
            List<String> nav = bots.stream().map(b -> host.armies().navigator().describe(b.id())).toList();
            check("construction.combat.no-build-navigation", nav.stream().noneMatch(d -> d.contains("owner=BUILD")),
                    "nav=" + nav);
            next.run();
        }));
        steps.add(next -> waitTicks(() -> false, COMBAT_HOLD_TICKS, () -> {
            check("construction.combat.no-placement-during-combat",
                    wallSession != null && wallSession.placed() == combatPlacedAt,
                    "placedAtAttack=" + combatPlacedAt + " now=" + (wallSession == null ? -1 : wallSession.placed()));
            World world = wallSession == null ? null : wallSession.origin().getWorld();
            boolean untouched = wallSession != null && wallSession.queue().tasks().stream()
                    .filter(t -> finishedBeforeCombat.contains(t.index()))
                    .allMatch(t -> worldState(world, t.x(), t.y(), t.z()).equals(canonicalState(t.blockData())));
            check("construction.combat.finished-blocks-untouched", untouched, "finished=" + finishedBeforeCombat.size());
            check("construction.combat.still-engaged", combatEngaged(), "target=" + (buildArmyA == null ? null : buildArmyA.target()));
            next.run();
        }));

        // End of combat: the attacker is removed through the normal death path of a mob.
        steps.add(next -> {
            combatZombie.remove();
            next.run();
        });
        steps.add(next -> waitTicks(() -> wallSession != null && !wallSession.paused() && buildArmyA.target() == null, 400, () -> {
            boolean back = wallSession != null && !wallSession.paused() && buildArmyA.target() == null
                    && buildArmyA.bots().stream().allMatch(b -> b.state() == BotState.BUILD);
            check("construction.combat.resumed-after-combat", back, "paused=" + (wallSession == null ? "n/a" : wallSession.paused())
                    + " states=" + buildArmyA.bots().stream().map(b -> b.state().name()).toList());
            next.run();
        }));
        steps.add(next -> waitTicks(() -> wallSession == null || wallSession.placed() > combatPlacedAt || !sessionPresent(buildArmyA), 600, () -> {
            check("construction.combat.construction-resumes", wallSession != null
                            && (wallSession.placed() > combatPlacedAt || !sessionPresent(buildArmyA)),
                    "placedAtAttack=" + combatPlacedAt + " now=" + (wallSession == null ? -1 : wallSession.placed()));
            next.run();
        }));
        steps.add(next -> waitTicks(() -> !sessionPresent(buildArmyA), 3000, () -> {
            check("construction.combat.build-finished", wallSession != null && !sessionPresent(buildArmyA)
                    && wallSession.queue().isFinished(), "placed=" + (wallSession == null ? -1 : wallSession.placed()));
            next.run();
        }));
        steps.add(next -> {
            if (wallSession == null) {
                finishSuite();
                return;
            }
            long repeated = wallSession.placements().stream().skip(combatPlacementsBefore)
                    .filter(p -> finishedBeforeCombat.contains(p.taskIndex())).count();
            check("construction.combat.no-replacement-of-finished-blocks", repeated == 0, "repeated=" + repeated);
            verifyBuild("combat", wallSession, buildArmyA, 0);
            next.run();
        });
        steps.add(next -> {
            check("construction.combat.pause-and-resume", failures == failuresAtStart,
                    "combat sub-checks failed=" + (failures - failuresAtStart));
            next.run();
        });
        return steps;
    }

    /** The bot that holds a claim and has already placed a block: the unit that will be removed. */
    private Bot chooseVictim() {
        for (Bot b : buildArmyA.bots()) {
            if (wallSession.currentTask(b.id()) != null && wallSession.builtBy().containsKey(b.id())) {
                return b;
            }
        }
        return null;
    }

    private List<Consumer<Runnable>> reassignSteps(List<String> clients) {
        List<Consumer<Runnable>> steps = new ArrayList<>();
        steps.add(lifecycleSetup());
        steps.add(next -> spawnUnits(LIFE_LEADER, 2, next));
        steps.add(startWall("lifecycle.reassign.build-started"));
        steps.add(next -> waitTicks(() -> wallSession != null && wallSession.placed() >= 4, 1200, () -> {
            check("construction.reassign.placed-before-removal", wallSession != null && wallSession.placed() >= 4,
                    "placed=" + (wallSession == null ? -1 : wallSession.placed()));
            next.run();
        }));
        steps.add(next -> {
            if (wallSession == null) {
                finishSuite();
                return;
            }
            knownBuilders = new HashSet<>();
            for (Bot b : buildArmyA.bots()) {
                knownBuilders.add(b.id());
            }
            Bot victim = chooseVictim();
            Bot survivor = victim == null ? null : buildArmyA.bots().stream()
                    .filter(b -> !b.id().equals(victim.id())).findFirst().orElse(null);
            NPC body = victim == null ? null : host.armies().npc(victim);
            if (victim == null || survivor == null || body == null || body.getEntity() == null) {
                check("construction.reassign.victim-selected", false, "no builder with a claim and placed blocks");
                finishSuite();
                return;
            }
            victimId = victim.id();
            survivorId = survivor.id();
            victimTask = wallSession.currentTask(victimId);
            check("construction.reassign.victim-held-claim", victimTask != null && victimTask.status() != BuildTaskQueue.Status.COMPLETED,
                    "victim=" + victim.username() + " task=" + (victimTask == null ? "none"
                            : victimTask.x() + "," + victimTask.y() + "," + victimTask.z() + " " + victimTask.status())
                            + " placedByVictim=" + wallSession.builtBy().get(victimId));
            // A real death: damage to the NPC body. The death listener removes the unit and releases its claim.
            deathTick = Bukkit.getCurrentTick();
            ((LivingEntity) body.getEntity()).damage(1000.0);
            next.run();
        });
        steps.add(next -> waitTicks(() -> victimId != null && buildArmyA.bots().stream().noneMatch(b -> b.id().equals(victimId)), 200, () -> {
            check("construction.reassign.unit-removed", victimId != null && buildArmyA.bots().size() == 1
                    && buildArmyA.bots().stream().allMatch(b -> b.id().equals(survivorId)),
                    "bots=" + buildArmyA.bots().size());
            boolean released = wallSession.queue().tasks().stream().noneMatch(t -> victimId.equals(t.owner()))
                    && wallSession.currentTask(victimId) == null;
            check("construction.reassign.claim-released", released, "victimOwnsNothing=" + released);
            next.run();
        }));
        steps.add(next -> waitTicks(() -> victimTask != null && victimTask.status() == BuildTaskQueue.Status.COMPLETED, 1200, () -> {
            List<BuildSession.Placement> onTask = wallSession.placements().stream()
                    .filter(p -> p.taskIndex() == victimTask.index()).toList();
            boolean bySurvivor = onTask.size() == 1 && survivorId.equals(onTask.get(0).bot());
            check("construction.reassign.task-taken-by-survivor", bySurvivor,
                    "placementsOnTask=" + onTask.size() + " status=" + victimTask.status());
            next.run();
        }));
        steps.add(next -> waitTicks(() -> !sessionPresent(buildArmyA), 3000, () -> {
            check("construction.reassign.build-completes", wallSession != null && !sessionPresent(buildArmyA)
                    && wallSession.queue().isFinished(), "placed=" + (wallSession == null ? -1 : wallSession.placed())
                    + " failed=" + (wallSession == null ? -1 : wallSession.failed()));
            long afterDeath = wallSession == null ? -1 : wallSession.placements().stream()
                    .filter(p -> victimId.equals(p.bot()) && p.tick() >= deathTick).count();
            check("construction.reassign.no-placement-after-removal", afterDeath == 0, "placementsAfterDeath=" + afterDeath);
            if (wallSession != null) {
                verifyBuild("reassign", wallSession, buildArmyA, 0, knownBuilders, 0);
            }
            next.run();
        }));
        steps.add(next -> {
            check("construction.reassign.unavailable-npc", failures == failuresAtStart,
                    "reassign sub-checks failed=" + (failures - failuresAtStart));
            next.run();
        });
        return steps;
    }

    private List<Consumer<Runnable>> restartSaveSteps(List<String> clients) {
        List<Consumer<Runnable>> steps = new ArrayList<>();
        steps.add(lifecycleSetup());
        steps.add(next -> spawnUnits(LIFE_LEADER, 2, next));
        steps.add(startWall("lifecycle.restart.build-started"));
        steps.add(next -> waitTicks(() -> wallSession != null && wallSession.placed() >= 10, 1500, () -> {
            check("construction.restart.placed-before-save", wallSession != null && wallSession.placed() >= 10,
                    "placed=" + (wallSession == null ? -1 : wallSession.placed()));
            next.run();
        }));
        // Pause through the real command: claims are released, nothing more is placed, and the saved record is stable.
        steps.add(next -> expectReply(LIFE_LEADER, "/null build pause", "Construction paused",
                "construction.restart.paused-for-save", next));
        steps.add(next -> waitTicks(() -> wallSession != null && wallSession.paused(), 200, () -> {
            if (wallSession == null) {
                finishSuite();
                return;
            }
            List<BuildTaskQueue.Task> done = wallSession.queue().tasks().stream()
                    .filter(t -> t.status() == BuildTaskQueue.Status.COMPLETED)
                    .sorted(java.util.Comparator.comparingInt(BuildTaskQueue.Task::index)).toList();
            if (done.size() < 4) {
                check("construction.restart.saved-state", false, "completed=" + done.size());
                finishSuite();
                return;
            }
            // Fault injection after placement and before shutdown. The saved progress still records both tasks as
            // COMPLETED, so only the restore's world check can detect them: one block is removed (missing), and one
            // is replaced by water (a wrong, replaceable block). A solid wrong block is never destroyed by design.
            BuildTaskQueue.Task missing = done.get(0);
            BuildTaskQueue.Task wrong = done.get(done.size() - 1);
            World world = wallSession.origin().getWorld();
            world.getBlockAt(missing.x(), missing.y(), missing.z()).setType(Material.AIR, false);
            world.getBlockAt(wrong.x(), wrong.y(), wrong.z()).setType(Material.WATER, false);
            savedCompleted = done.size();
            try {
                String text = "army=" + buildArmyA.id() + "\n"
                        + "bots=" + buildArmyA.bots().stream().map(b -> b.id().toString()).reduce((a, b) -> a + "," + b).orElse("") + "\n"
                        + "npcs=" + buildArmyA.bots().stream().map(b -> String.valueOf(b.npcId())).reduce((a, b) -> a + "," + b).orElse("") + "\n"
                        + "completed=" + savedCompleted + "\n"
                        + "missing=" + missing.index() + "\n"
                        + "wrong=" + wrong.index() + "\n";
                Files.writeString(getDataFolder().toPath().resolve(RESTART_STATE), text, StandardCharsets.UTF_8);
                check("construction.restart.saved-state", true, "completed=" + savedCompleted + " missing=" + missing.index()
                        + " wrong=" + wrong.index() + " paused=" + wallSession.paused());
            } catch (IOException ex) {
                check("construction.restart.saved-state", false, ex.toString());
            }
            // The shutdown saves the army and the paused build session through the plugin's normal save path.
            next.run();
        }));
        return steps;
    }

    private Map<String, String> readRestartState() throws IOException {
        Map<String, String> values = new HashMap<>();
        for (String line : Files.readAllLines(getDataFolder().toPath().resolve(RESTART_STATE), StandardCharsets.UTF_8)) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                values.put(line.substring(0, eq), line.substring(eq + 1));
            }
        }
        return values;
    }

    private static Set<String> csv(String value) {
        Set<String> out = new HashSet<>();
        if (value != null) {
            for (String part : value.split(",")) {
                if (!part.isBlank()) {
                    out.add(part.trim());
                }
            }
        }
        return out;
    }

    private List<Consumer<Runnable>> restartRestoreSteps(List<String> clients, Map<String, String> saved) {
        List<Consumer<Runnable>> steps = new ArrayList<>();
        steps.add(next -> {
            failuresAtStart = failures;
            next.run();
        });
        steps.add(next -> waitTicks(() -> restoredArmy() != null && restoredSession() != null, 1200, () -> {
            buildArmyA = restoredArmy();
            wallSession = restoredSession();
            if (buildArmyA == null || wallSession == null) {
                check("construction.restart.army-restored", false, "army=" + (buildArmyA != null) + " session=" + (wallSession != null));
                finishSuite();
                return;
            }
            Set<String> botIds = new HashSet<>();
            Set<String> npcIds = new HashSet<>();
            for (Bot b : buildArmyA.bots()) {
                botIds.add(b.id().toString());
                npcIds.add(String.valueOf(b.npcId()));
            }
            check("construction.restart.army-restored", buildArmyA.id().toString().equals(saved.get("army"))
                            && botIds.equals(csv(saved.get("bots"))) && buildArmyA.bots().size() == 2,
                    "army=" + buildArmyA.id() + " bots=" + botIds.size());
            check("construction.restart.no-duplicate-npcs", npcIds.equals(csv(saved.get("npcs")))
                            && npcIds.size() == buildArmyA.bots().size(),
                    "npcs=" + npcIds + " saved=" + csv(saved.get("npcs")));
            check("construction.restart.no-duplicate-army-or-session",
                    host.armies().armies().size() == 1 && host.builds().sessions().size() == 1,
                    "armies=" + host.armies().armies().size() + " sessions=" + host.builds().sessions().size());
            check("construction.restart.pause-restored", wallSession.paused(),
                    "paused=" + wallSession.paused() + " reason=" + wallSession.pauseReason());
            // COMPLETED now and not placed since the restore = the progress restored from the save.
            Set<Integer> restored = completedIndices(wallSession);
            Set<Integer> placedNow = new HashSet<>();
            for (BuildSession.Placement p : wallSession.placements()) {
                placedNow.add(p.taskIndex());
            }
            restored.removeAll(placedNow);
            // The count comes from the state file: phase 14 is a different server run, so its fields are not set here.
            int savedCount = Integer.parseInt(saved.get("completed"));
            int missing = Integer.parseInt(saved.get("missing"));
            int wrong = Integer.parseInt(saved.get("wrong"));
            boolean requeued = !restored.contains(missing) && !restored.contains(wrong);
            check("construction.restart.completed-checked-against-world",
                    restored.size() == savedCount - 2 && requeued,
                    "restoredCompleted=" + restored.size() + " saved=" + savedCount + " missingRequeued="
                            + !restored.contains(missing) + " wrongRequeued=" + !restored.contains(wrong));
            restoredTasks = restored;
            next.run();
        }));
        steps.add(next -> expectReply(LIFE_LEADER, "/null build resume", "resumed",
                "construction.restart.resume-accepted", next));
        steps.add(next -> waitTicks(() -> !sessionPresent(buildArmyA), 3000, () -> {
            check("construction.restart.build-completes", wallSession != null && !sessionPresent(buildArmyA)
                    && wallSession.queue().isFinished(), "placed=" + (wallSession == null ? -1 : wallSession.placed())
                    + " failed=" + (wallSession == null ? -1 : wallSession.failed()));
            if (wallSession != null) {
                long recompleted = wallSession.placements().stream().filter(p -> restoredTasks.contains(p.taskIndex())).count();
                check("construction.restart.no-recompletion", recompleted == 0, "placedAgainAfterRestore=" + recompleted);
                verifyBuild("restart", wallSession, buildArmyA, 0, knownBuilders(), restoredTasks.size());
            }
            next.run();
        }));
        steps.add(next -> {
            check("construction.restart.restore", failures == failuresAtStart,
                    "restore sub-checks failed=" + (failures - failuresAtStart));
            next.run();
        });
        return steps;
    }

    private Set<Integer> restoredTasks = new HashSet<>();

    private Set<UUID> knownBuilders() {
        Set<UUID> ids = new HashSet<>(knownBuilders);
        if (buildArmyA != null) {
            for (Bot b : buildArmyA.bots()) {
                ids.add(b.id());
            }
        }
        return ids;
    }

    private Army restoredArmy() {
        Player leader = Bukkit.getPlayerExact(LIFE_LEADER);
        return leader == null ? null : host.armies().armyOfLeader(leader.getUniqueId()).orElse(null);
    }

    private BuildSession restoredSession() {
        Army army = restoredArmy();
        return army == null ? null : host.builds().session(army.id()).orElse(null);
    }

    /** Lifecycle-level physical check: both fixtures are complete, every planned block matches, and NPC placement is all of it. */
    private void checkPhysicalPlacement() {
        boolean wallOk = wallSession != null && wallSession.queue().isFinished() && allBlocksMatch(wallSession)
                && wallSession.placements().size() == wallSession.placed();
        boolean stairOk = stairSession != null && stairSession.queue().isFinished() && allBlocksMatch(stairSession)
                && stairSession.placements().size() == stairSession.placed();
        check("construction.physical.npc-placement", wallOk && stairOk,
                "wall=" + wallOk + " stair=" + stairOk + " placedByNpc="
                        + (wallSession == null ? -1 : wallSession.placed()) + "+" + (stairSession == null ? -1 : stairSession.placed()));
    }

    // ---------------------------------------------------------------- phase 16: visual identity and formations

    /**
     * A unit counts as at its slot within the formation arrival radius plus 0.5 blocks. The arrival radius is the
     * distance at which the navigator stops a unit (see FormationLayout.arrivalFor); the 0.5 covers the position
     * sampled at check time.
     */
    private double slotTolerance() {
        return FormationLayout.arrivalFor(host.armies().settings().formationSpacing) + 0.5;
    }

    /**
     * Allowed shortfall of the measured minimum separation below the configured spacing. Positions are sampled once
     * per check, so a measured value can be a few hundredths below the slot geometry.
     */
    private static final double SEPARATION_SAMPLING = 0.05;

    /** Per-NPC samples of the settle window: samples every 10 ticks for units 0 and 5, at most 30 samples. */
    private final List<String> settleTrace = new ArrayList<>();
    private final NavigationEventRecorder navEvents = new NavigationEventRecorder();

    /**
     * Starts the physical trace for the settle window. Position, velocity and Citizens' navigating flag are sampled
     * for two units, so a failing settle check shows whether a unit is moving, blocked, or no longer driven.
     */
    private void startSettleTrace() {
        settleTrace.clear();
        navEvents.clear();
        new BukkitRunnable() {
            int samples;

            @Override
            public void run() {
                Army army = liveArmy();
                if (army == null || samples >= 30) {
                    cancel();
                    return;
                }
                List<Bot> bots = new ArrayList<>(army.bots());
                StringBuilder sb = new StringBuilder("t").append(samples * 10).append(':');
                for (int idx : new int[]{0, 5}) {
                    if (idx >= bots.size()) {
                        continue;
                    }
                    Location at = host.armies().locationOf(bots.get(idx));
                    NPC npc = host.armies().npc(bots.get(idx));
                    if (at == null || npc == null || !npc.isSpawned()) {
                        continue;
                    }
                    Vector v = npc.getEntity().getVelocity();
                    sb.append(" u").append(idx).append('(').append(fmt(at.getX())).append(',')
                            .append(fmt(at.getZ())).append(" v").append(fmt(v.getX())).append(',')
                            .append(fmt(v.getZ())).append(npc.getNavigator().isNavigating() ? " n" : " -").append(')');
                }
                settleTrace.add(sb.toString());
                samples++;
            }
        }.runTaskTimer(FunctionalTestPlugin.this, 0L, 10L);
    }

    /**
     * Records Citizens' own navigation events per NPC: completed, cancelled with its reason, or stuck. Each entry
     * carries the distance to the target, the remaining path length and the NPC's range. A reason is read from the
     * event, never inferred from navigating=false.
     */
    private final class NavigationEventRecorder implements Listener {
        private static final int MAX_PER_NPC = 6;
        private final Map<Integer, List<String>> events = new ConcurrentHashMap<>();

        void clear() {
            events.clear();
        }

        String summary(int npcId) {
            List<String> list = events.get(npcId);
            return list == null || list.isEmpty() ? "none" : String.join(";", list);
        }

        private void record(Navigator nav, String what) {
            if (nav == null || nav.getNPC() == null) {
                return;
            }
            List<String> list = events.computeIfAbsent(nav.getNPC().getId(), k -> new ArrayList<>());
            if (list.size() < MAX_PER_NPC) {
                list.add(what + detail(nav));
            }
        }

        private static String detail(Navigator nav) {
            NPC npc = nav.getNPC();
            Location target = nav.getTargetAsLocation();
            String dist = "-";
            if (target != null && npc.isSpawned() && npc.getEntity().getWorld().equals(target.getWorld())) {
                dist = fmt(npc.getEntity().getLocation().distance(target));
            }
            PathStrategy path = nav.getPathStrategy();
            String plan = "nostrategy";
            if (path != null) {
                Iterable<Vector> nodes = path.getPath();
                if (nodes == null) {
                    plan = "nopath";
                } else {
                    int n = 0;
                    for (Vector ignored : nodes) {
                        n++;
                    }
                    plan = String.valueOf(n);
                }
            }
            return "(d=" + dist + " plan=" + plan + " range=" + fmt(nav.getLocalParameters().range()) + ")";
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onComplete(NavigationCompleteEvent event) {
            record(event.getNavigator(), "COMPLETE");
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onCancel(NavigationCancelEvent event) {
            record(event.getNavigator(), "CANCEL:" + event.getCancelReason());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onStuck(NavigationStuckEvent event) {
            record(event.getNavigator(), "STUCK:action=" + (event.getAction() == null ? "null"
                    : event.getAction().getClass().getSimpleName()));
        }
    }

    /**
     * One line per unit for a failing formation check: position, assigned slot, distance to it, and the navigator's
     * owner, aim, failure and resume state. It also reports Citizens' navigating flag and margins, so a failure can be
     * read without a second run.
     */
    private String unitDiagnostics(List<double[]> slots) {
        Army army = liveArmy();
        if (army == null) {
            return " no-army";
        }
        StringBuilder sb = new StringBuilder();
        int i = 0;
        for (Bot b : army.bots()) {
            Location at = host.armies().locationOf(b);
            double[] slot = i < slots.size() ? slots.get(i) : null;
            sb.append(" [u").append(i);
            if (at != null) {
                sb.append(" at=").append(fmt(at.getX())).append(',').append(fmt(at.getZ()));
            }
            if (slot != null) {
                sb.append(" slot=").append(fmt(slot[0])).append(',').append(fmt(slot[1]));
                if (at != null) {
                    double d = Math.hypot(at.getX() - slot[0], at.getZ() - slot[1]);
                    sb.append(" dSlot=").append(fmt(d));
                    if (d > SEPARATION_SAMPLING + FormationLayout.arrivalFor(
                            host.armies().settings().formationSpacing)) {
                        sb.append(' ').append(obstacleProbe(at, slot));
                    }
                }
            }
            NPC npc = host.armies().npc(b);
            if (npc != null) {
                var params = npc.getNavigator().getDefaultParameters();
                sb.append(" navigating=").append(npc.getNavigator().isNavigating())
                        .append(" margins=").append(fmt(params.distanceMargin())).append('/')
                        .append(fmt(params.pathDistanceMargin()));
                sb.append(" pf=").append(params.pathfinderType());
                sb.append(" ev={").append(navEvents.summary(npc.getId())).append('}');
            }
            sb.append(' ').append(host.armies().navigationDescription(b)).append(']');
            i++;
        }
        return sb.toString();
    }

    /**
     * The blocks and entities between a unit and its slot, for a unit outside tolerance. Blocks are sampled on the
     * slot's column at the unit's height and one block above; entities within 1.5 blocks of the slot are listed.
     */
    private String obstacleProbe(Location at, double[] slot) {
        org.bukkit.World w = at.getWorld();
        int y = at.getBlockY();
        int x0 = (int) Math.floor(Math.min(at.getX(), slot[0]));
        int x1 = (int) Math.floor(Math.max(at.getX(), slot[0]));
        int[] zs = {(int) Math.floor(at.getZ()), (int) Math.floor(slot[1])};
        StringBuilder sb = new StringBuilder("probe{");
        for (int z : zs) {
            sb.append("z").append(z).append(':');
            for (int x = x0; x <= x1 + 1 && x <= x0 + 6; x++) {
                for (int dy = -1; dy <= 1; dy++) {
                    org.bukkit.block.Block b = w.getBlockAt(x, y + dy, z);
                    sb.append(x).append(',').append(y + dy).append('=').append(b.getType().name())
                            .append(b.isPassable() ? "(p) " : "(s) ");
                }
            }
        }
        sb.append("entities=");
        for (org.bukkit.entity.Entity e : w.getNearbyEntities(new Location(w, slot[0], y, slot[1]), 1.5, 2.0, 1.5)) {
            sb.append(e.getType().name()).append(' ');
        }
        return sb.append('}').toString();
    }

    /** Distinct units closer than one body width (0.6 blocks): stacked NPCs. */
    private static long stackedPairs(List<Location> points) {
        long n = 0;
        for (int i = 0; i < points.size(); i++) {
            for (int j = i + 1; j < points.size(); j++) {
                if (points.get(i).distance(points.get(j)) < FormationLayout.BODY_WIDTH) {
                    n++;
                }
            }
        }
        return n;
    }

    /** Mean, over all slots, of the distance to the nearest other slot. Equals the spacing for a regular layout. */
    private static double meanNeighbourSlotDistance(List<double[]> slots) {
        double sum = 0;
        for (int i = 0; i < slots.size(); i++) {
            double nearest = Double.MAX_VALUE;
            for (int j = 0; j < slots.size(); j++) {
                if (i != j) {
                    nearest = Math.min(nearest, Math.hypot(slots.get(i)[0] - slots.get(j)[0],
                            slots.get(i)[1] - slots.get(j)[1]));
                }
            }
            sum += nearest;
        }
        return slots.isEmpty() ? 0 : sum / slots.size();
    }

    /** Largest distance between a unit and its own slot, or -1 when the counts differ. */
    private double maxSlotError(List<double[]> slots) {
        Army army = liveArmy();
        if (army == null) {
            return -1;
        }
        List<Location> at = positions(army);
        if (at.size() != slots.size()) {
            return -1;
        }
        double worst = 0;
        for (int i = 0; i < at.size(); i++) {
            worst = Math.max(worst, Math.hypot(at.get(i).getX() - slots.get(i)[0], at.get(i).getZ() - slots.get(i)[1]));
        }
        return worst;
    }

    // Formation precision (phases 17-20): one fresh server per formation.stop-margin, identical geometry and moves.
    /** Five independent leader moves per precision run: the acceptance set is three or more at or above 2.45. */
    private static final double[] PRECISION_YAWS = {-90, 0, 90, 180, -90};
    private static final String[] PRECISION_HEADINGS = {"east", "south", "west", "north", "east"};
    /** Longest wait for a trial to converge: stable and inside the slot tolerance (about 45 s). */
    private static final int PRECISION_CONVERGE_TICKS = 900;
    /** Most a unit may travel over the one-second stability window before it counts as at rest. */
    private static final double PRECISION_STABLE_TRAVEL = 0.05;
    /** Most a unit may travel over the 3-second stationary window after the rest snapshot. */
    private static final double PRECISION_STATIONARY = 0.1;
    /** Polls of the stability window: the condition runs every 2 ticks, so 10 polls are 1 second. */
    private static final int PRECISION_WINDOW = 10;

    private void phasePrecision() {
        resetControlFiles();
        awaitLivePlayer(bot -> runSteps(precisionSteps(bot), 0, this::finishSuite));
    }

    private String precisionTag() {
        return "formation.precision.m" + fmt(host.armies().settings().formationStopMargin) + ".s"
                + fmt(host.armies().settings().formationFinalSpeed);
    }

    private List<Step> precisionSteps(Player leader) {
        List<Step> s = new ArrayList<>();
        s.add(verify(() -> {
            World world = leader.getWorld();
            int y = world.getHighestBlockYAt((int) BASE_X, (int) BASE_Z) + 1;
            leader.teleport(new Location(world, BASE_X, y, BASE_Z));
        }));
        s.add(pause(60));
        s.add(clientReady("precision-start"));
        s.add(say("spawn", "/null spawn 9 soldier"));
        s.add(waitThen(() -> liveArmy() != null && liveArmy().bots().size() == 9 && allSpawned(), 600, () ->
                check(precisionTag() + ".spawn.nine-units", liveArmy() != null && liveArmy().bots().size() == 9
                        && allSpawned(), "units=" + (liveArmy() == null ? -1 : liveArmy().bots().size()))));
        s.add(say("follow", "/null follow"));
        s.add(waitThen(this::allNearFollowSlots, 1200, () -> { }));
        for (int k = 0; k < PRECISION_YAWS.length; k++) {
            s.add(precisionTrial(k));
        }
        return s;
    }

    /**
     * One leader move and its measurement. Convergence is a stable window (every unit moved at most
     * PRECISION_STABLE_TRAVEL over one second) with every unit inside the slot tolerance. Positions are then taken
     * after 5 s of rest and again 3 s later, so a unit that is still moving or is pushed after arrival shows up.
     */
    private Step precisionTrial(int k) {
        String id = precisionTag() + ".t" + (k + 1);
        List<Step> s = new ArrayList<>();
        s.add(walk(PRECISION_HEADINGS[k], PRECISION_YAWS[k], 3000));
        s.add(next -> {
            Deque<List<Location>> window = new ArrayDeque<>();
            int[] polls = {0};
            waitTicksOutcome(() -> {
                polls[0]++;
                Army army = liveArmy();
                if (army == null) {
                    return false;
                }
                List<Location> at = positions(army);
                List<Location> previous = window.peekLast();
                window.addLast(at);
                if (window.size() > PRECISION_WINDOW) {
                    window.removeFirst();
                }
                if (previous != null && previous.size() == at.size()) {
                    // Largest unit speed over the last poll (2 ticks), in blocks per tick.
                    double vmax = 0;
                    for (int i = 0; i < at.size(); i++) {
                        vmax = Math.max(vmax, previous.get(i).distance(at.get(i)) / 2.0);
                    }
                    memo.put(id + ".vnow", vmax);
                }
                if (window.size() < PRECISION_WINDOW || at.size() != army.size()) {
                    return false;
                }
                boolean stable = true;
                List<Location> first = window.peekFirst();
                for (int i = 0; i < at.size(); i++) {
                    stable &= first.get(i).distance(at.get(i)) <= PRECISION_STABLE_TRAVEL;
                }
                boolean met = stable && nearSlots(followSlots(army));
                if (met) {
                    memo.put(id + ".conv", at);
                }
                return met;
            }, PRECISION_CONVERGE_TICKS, met -> {
                memo.put(id + ".converged", met);
                memo.put(id + ".ticks", polls[0] * 2);
                memo.put(id + ".vconv", memo.get(id + ".vnow"));
                next.run();
            });
        });
        s.add(pause(100));
        s.add(verify(() -> memo.put(id + ".rest", positions(liveArmy()))));
        s.add(pause(60));
        s.add(verify(() -> reportPrecisionTrial(id)));
        return next -> runSteps(s, 0, next);
    }

    private void reportPrecisionTrial(String id) {
        Army army = liveArmy();
        if (army == null) {
            check(id + ".nine-units", false, "no army");
            return;
        }
        @SuppressWarnings("unchecked")
        List<Location> rest = (List<Location>) memo.get(id + ".rest");
        @SuppressWarnings("unchecked")
        List<Location> conv = (List<Location>) memo.get(id + ".conv");
        List<Location> later = positions(army);
        List<double[]> slots = followSlots(army);
        Location leader = leaderNow();
        double spacing = host.armies().settings().formationSpacing;
        double minPair = rest == null ? -1 : minPairDistance(rest);
        long stacked = rest == null ? -1 : stackedPairs(rest);
        double maxError = maxSlotError(slots);
        double meanSlot = meanNeighbourSlotDistance(slots);
        double stationary = 0;
        double drift = 0;
        StringBuilder per = new StringBuilder();
        for (int i = 0; rest != null && i < rest.size() && i < later.size() && i < slots.size(); i++) {
            stationary = Math.max(stationary, rest.get(i).distance(later.get(i)));
            double err = Math.hypot(rest.get(i).getX() - slots.get(i)[0], rest.get(i).getZ() - slots.get(i)[1]);
            if (conv != null && i < conv.size()) {
                drift = Math.max(drift, conv.get(i).distance(rest.get(i)));
            }
            per.append(" u").append(i).append(" e=").append(fmt(err)).append(" at=")
                    .append(fmt(rest.get(i).getX())).append(',').append(fmt(rest.get(i).getZ()));
        }
        long behind = rest == null ? 0 : rest.stream().filter(p -> behindLeader(p, leader, 2.0)).count();
        String detail = " ticks=" + memo.get(id + ".ticks") + " vConv=" + memo.get(id + ".vconv") + " spacing="
                + fmt(spacing) + " meanSlot="
                + fmt(meanSlot) + " maxSlotError=" + fmt(maxError) + " minPair=" + fmt(minPair) + " stacked=" + stacked
                + " drift=" + fmt(drift) + " stationary=" + fmt(stationary) + " behind=" + behind + "/"
                + (rest == null ? 0 : rest.size()) + " |" + per;
        check(id + ".nine-units", rest != null && rest.size() == 9, "units=" + (rest == null ? -1 : rest.size()));
        boolean converged = Boolean.TRUE.equals(memo.get(id + ".converged"));
        check(id + ".converged", converged, "ticks=" + memo.get(id + ".ticks") + detail);
        check(id + ".slot-spacing", Math.abs(meanSlot - spacing) <= 0.05,
                "meanNeighbourSlotDistance=" + fmt(meanSlot) + " configured=" + fmt(spacing));
        check(id + ".max-slot-error", maxError >= 0 && maxError <= slotTolerance(),
                "maxSlotError=" + fmt(maxError) + " tolerance=" + fmt(slotTolerance()));
        boolean spaced = minPair >= spacing - SEPARATION_SAMPLING && stacked == 0;
        check(id + ".min-spacing", spaced, "minPairDistance=" + fmt(minPair) + " threshold="
                + fmt(spacing - SEPARATION_SAMPLING) + " stacked=" + stacked + (spaced ? "" : unitDiagnostics(slots)));
        check(id + ".stationary", stationary <= PRECISION_STATIONARY, "maxMovedIn3s=" + fmt(stationary));
        check(id + ".behind-leader", behind == 9, "behind=" + behind + "/" + (rest == null ? 0 : rest.size()));
    }

    private void phaseFormation() {
        resetControlFiles();
        awaitLivePlayer(bot -> runSteps(formationSteps(bot), 0, this::finishSuite));
    }

    private List<Step> formationSteps(Player leader) {
        List<Step> s = new ArrayList<>();
        // The leader stands on the base site, as in phase 6, and the client reports ready before any command.
        s.add(verify(() -> {
            World world = leader.getWorld();
            int y = world.getHighestBlockYAt((int) BASE_X, (int) BASE_Z) + 1;
            leader.teleport(new Location(world, BASE_X, y, BASE_Z));
        }));
        s.add(pause(60));
        s.add(clientReady("formation-start"));
        s.add(say("spawn", "/null spawn 9 soldier"));
        s.add(waitThen(() -> liveArmy() != null && liveArmy().bots().size() == 9 && allSpawned(), 600, () ->
                check("formation.spawn.nine-units", liveArmy() != null && liveArmy().bots().size() == 9 && allSpawned(),
                        "units=" + (liveArmy() == null ? -1 : liveArmy().bots().size()))));
        s.add(verify(() -> visualCheck("formation.visual.soldier", null)));
        s.add(say("follow", "/null follow"));

        // FOLLOW: rows behind the leader, no overlap, every unit at its slot.
        s.add(waitThen(this::allNearFollowSlots, 1200, () -> {
            List<Location> at = positions(liveArmy());
            Location l = leaderNow();
            int rows = distinctRows(at, l);
            check("formation.follow.multiple-rows", rows == 2, "rows=" + rows + " for 9 units with row width 5");
            check("formation.follow.units-at-slots", allNearFollowSlots(), "slotTolerance=" + fmt(slotTolerance())
                    + " maxSlotError=" + fmt(maxSlotError(followSlots(liveArmy()))));
            double minPair = minPairDistance(at);
            long stacked = stackedPairs(at);
            check("formation.follow.no-overlap", minPair >= FormationLayout.BODY_WIDTH && stacked == 0,
                    "minPairDistance=" + fmt(minPair) + " stackedPairs=" + stacked + " (body width 0.6)");
            double avgSlot = meanNeighbourSlotDistance(followSlots(liveArmy()));
            double spacing = host.armies().settings().formationSpacing;
            check("formation.follow.neighbour-spacing", Math.abs(avgSlot - spacing) <= 0.05,
                    "meanNeighbourSlotDistance=" + fmt(avgSlot) + " configured=" + fmt(spacing));
            long behind = at.stream().filter(p -> behindLeader(p, l, 2.5)).count();
            check("formation.follow.behind-leader", behind == at.size(), "behind=" + behind + "/" + at.size());
        }));

        // The leader turns and walks east. The formation rebuilds behind the new facing.
        // The rotation check runs after the units settle: the leader stops at the end of the walk, and a unit
        // still has to travel to its new slot. The 1.5 s budget used before was shorter than that trip.
        s.add(walk("east", -90, 3000));
        s.add(verify(this::startSettleTrace));
        // Rotation: once the leader has turned, every unit must be behind its new facing, and must reach its slot.
        s.add(waitThen(() -> {
            Location l = leaderNow();
            Army army = liveArmy();
            return army != null && army.bots().stream().allMatch(b -> {
                Location at = host.armies().locationOf(b);
                return at != null && behindLeader(at, l, 2.0);
            });
        }, 5000, () -> {
            List<Location> at = positions(liveArmy());
            Location l = leaderNow();
            long behind = at.stream().filter(p -> behindLeader(p, l, 2.0)).count();
            check("formation.follow.rotates-with-leader", behind == at.size(),
                    "behindNewFacing=" + behind + "/" + at.size() + " leader=" + fmt(l.getX()) + ","
                            + fmt(l.getZ()) + " yaw=" + fmt(l.getYaw()));
        }));
        // The leader is still. Each unit must reach its new slot within the tolerance and hold it.
        s.add(waitThen(this::allNearFollowSlots, 10000, () -> {
            List<double[]> slots = followSlots(liveArmy());
            check("formation.follow.rotated-slots-settle", allNearFollowSlots(),
                    "slotTolerance=" + fmt(slotTolerance()) + " maxSlotError="
                            + fmt(maxSlotError(slots)) + unitDiagnostics(slots)
                            + (allNearFollowSlots() ? "" : " trace{" + String.join(" ", settleTrace) + "}"));
        }));
        // Separation is measured at rest, after the units have had 5 s to reach their slots. A unit still walking in
        // (the convergence check above passes within the 1.45 tolerance) can be closer to its neighbour than at rest.
        s.add(pause(100));
        s.add(verify(() -> {
            List<Location> at = positions(liveArmy());
            double spacing = host.armies().settings().formationSpacing;
            double minPair = minPairDistance(at);
            check("formation.follow.rotated-min-separation",
                    minPair >= spacing - SEPARATION_SAMPLING && stackedPairs(at) == 0,
                    "measuredAtRest=5s minPairDistance=" + fmt(minPair) + " configured=" + fmt(spacing)
                            + " stackedPairs=" + stackedPairs(at) + " threshold=" + fmt(spacing - SEPARATION_SAMPLING)
                            + " maxSlotError=" + fmt(maxSlotError(followSlots(liveArmy())))
                            + (minPair >= spacing - SEPARATION_SAMPLING ? "" : unitDiagnostics(followSlots(liveArmy()))));
        }));
        // Settle for 5 s after the rotation check (units keep walking to their slots until they are at rest), then
        // measure 3 s with the leader still.
        s.add(pause(100));
        s.add(verify(() -> memo.put("formation.settled", positions(liveArmy()))));
        s.add(pause(60));
        s.add(verify(() -> {
            @SuppressWarnings("unchecked")
            List<Location> before = (List<Location>) memo.get("formation.settled");
            List<Location> now = positions(liveArmy());
            double worst = 0;
            for (int i = 0; before != null && i < Math.min(before.size(), now.size()); i++) {
                worst = Math.max(worst, before.get(i).distance(now.get(i)));
            }
            check("formation.follow.no-runaway-navigation", before != null && worst <= 0.6,
                    "maxMovedIn60Ticks=" + fmt(worst) + " while the leader is still");
        }));

        // Combat takes priority over formation navigation, and the formation resumes afterwards.
        s.add(next -> formationCombat(next));

        // GUARD: a grid around the guard point, no stacking, inside the guard radius.
        s.add(say("guard", "/null guard"));
        s.add(waitThen(this::allNearGuardSlots, 1500, () -> {
            List<Location> at = positions(liveArmy());
            double minPair = minPairDistance(at);
            long cells = at.stream().map(p -> (long) Math.floor(p.getX()) * 100003L + (long) Math.floor(p.getZ()))
                    .distinct().count();
            check("formation.guard.distributed", minPair >= FormationLayout.BODY_WIDTH && stackedPairs(at) == 0 && cells >= 9,
                    "minPairDistance=" + fmt(minPair) + " distinctCells=" + cells);
            Location guard = liveArmy().guardPoint();
            double far = 0;
            for (Location p : at) {
                far = Math.max(far, Math.hypot(p.getX() - guard.getX(), p.getZ() - guard.getZ()));
            }
            check("formation.guard.inside-radius", far <= host.armies().settings().guardRadius,
                    "farthestUnit=" + fmt(far) + " radius=" + host.armies().settings().guardRadius);
            check("formation.guard.units-at-slots", allNearGuardSlots(), "slotTolerance=" + fmt(slotTolerance())
                    + " maxSlotError=" + fmt(maxSlotError(guardSlots(liveArmy()))));
        }));

        // REGROUP: units return to the formation of their leader.
        s.add(say("follow-again", "/null follow"));
        s.add(waitThen(this::allNearFollowSlots, 1500, () -> check("formation.follow.restored-after-guard",
                allNearFollowSlots(), "back in rows behind the leader")));
        s.add(say("regroup", "/null regroup"));
        s.add(waitThen(() -> allNearFollowSlots() && liveArmy().bots().stream()
                .allMatch(b -> b.state() == BotState.FOLLOW), 1500, () -> check("formation.regroup.rebuilt",
                liveArmy().bots().stream().allMatch(b -> b.state() == BotState.FOLLOW) && allNearFollowSlots(),
                "states=" + liveArmy().bots().stream().map(b -> b.state().name()).distinct().toList())));

        // Visual identity by rank: promote one unit through every rank and check its real equipment each time.
        s.add(verify(() -> memo.put("formation.promotee", liveArmy().bots().iterator().next().id())));
        for (NullRank rank : new NullRank[] {NullRank.GENERAL, NullRank.COMMANDER, NullRank.APEX}) {
            s.add(promote(rank));
            s.add(verify(() -> visualCheck("formation.visual." + rank.name().toLowerCase(java.util.Locale.ROOT), rank)));
        }

        // Skins: no skin is configured in this run, so every rank uses the armour-only fallback and still has armour.
        s.add(verify(() -> {
            NullSkinManager none = new NullSkinManager(host.armies().settings());
            boolean noProfile = Arrays.stream(NullRank.values()).noneMatch(none::hasProfile);
            check("skin.fallback.no-profile-without-config", noProfile && !none.isConfigured(),
                    "configured=" + none.isConfigured());
            check("skin.fallback.report-covers-every-rank", none.report().size() == NullRank.values().length,
                    "lines=" + none.report().size());
            boolean armoured = liveArmy().bots().stream().allMatch(b -> {
                NPC npc = host.armies().npc(b);
                return npc != null && npc.getOrAddTrait(Equipment.class).get(Equipment.EquipmentSlot.HELMET) != null;
            });
            check("skin.fallback.units-keep-armour", armoured, "every unit has a helmet");
            // Citizens SkinTrait of every unit, read through the API: no texture or signature, and no default skin fetch.
            boolean noSkinData = liveArmy().bots().stream().allMatch(b -> {
                NPC npc = host.armies().npc(b);
                if (npc == null) {
                    return false;
                }
                net.citizensnpcs.trait.SkinTrait trait = npc.getOrAddTrait(net.citizensnpcs.trait.SkinTrait.class);
                return trait.getTexture() == null && trait.getSignature() == null && !trait.fetchDefaultSkin()
                        && !trait.shouldUpdateSkins();
            });
            check("skin.fallback.citizens-no-skin-data", noSkinData,
                    "SkinTrait: texture and signature null, fetchDefaultSkin false, shouldUpdateSkins false");
        }));

        s.add(say("killall", "/null killall"));
        s.add(waitThen(() -> liveArmy() == null || liveArmy().bots().isEmpty(), 600, () ->
                check("formation.cleanup.units-removed", liveArmy() == null || liveArmy().bots().isEmpty(), "cleaned")));
        return s;
    }

    private boolean allSpawned() {
        Army army = liveArmy();
        return army != null && army.bots().stream().allMatch(b -> {
            NPC npc = host.armies().npc(b);
            return npc != null && npc.isSpawned();
        });
    }

    /** Positions of the army's units in army order. Units without a location are skipped. */
    private List<Location> positions(Army army) {
        List<Location> out = new ArrayList<>();
        if (army == null) {
            return out;
        }
        for (Bot b : army.bots()) {
            Location l = host.armies().locationOf(b);
            if (l != null) {
                out.add(l);
            }
        }
        return out;
    }

    /** The FOLLOW slot of every unit, using the production layout and the current settings. */
    private List<double[]> followSlots(Army army) {
        PluginSettings st = host.armies().settings();
        Location l = leaderNow();
        int count = army.size();
        List<double[]> out = new ArrayList<>();
        int i = 0;
        for (Bot ignored : army.bots()) {
            out.add(FormationLayout.follow(l.getX(), l.getZ(), l.getYaw(), i++, count, st.followDistance,
                    st.formationSpacing, st.formationRowWidth, 0));
        }
        return out;
    }

    private List<double[]> guardSlots(Army army) {
        PluginSettings st = host.armies().settings();
        Location g = army.guardPoint();
        int count = army.size();
        List<double[]> out = new ArrayList<>();
        int i = 0;
        for (Bot ignored : army.bots()) {
            out.add(FormationLayout.guard(g.getX(), g.getZ(), i++, count, st.formationSpacing, st.formationRowWidth,
                    st.guardRadius * 0.8, 0));
        }
        return out;
    }

    private boolean nearSlots(List<double[]> slots) {
        Army army = liveArmy();
        if (army == null || army.bots().isEmpty() || slots.size() != army.size()) {
            return false;
        }
        List<Location> at = positions(army);
        if (at.size() != slots.size()) {
            return false;
        }
        for (int i = 0; i < at.size(); i++) {
            double[] p = slots.get(i);
            if (Math.hypot(at.get(i).getX() - p[0], at.get(i).getZ() - p[1]) > slotTolerance()) {
                return false;
            }
        }
        return true;
    }

    private boolean allNearFollowSlots() {
        Army army = liveArmy();
        return army != null && nearSlots(followSlots(army));
    }

    private boolean allNearGuardSlots() {
        Army army = liveArmy();
        return army != null && army.guardPoint() != null && nearSlots(guardSlots(army));
    }

    private static double minPairDistance(List<Location> points) {
        double min = Double.MAX_VALUE;
        for (int i = 0; i < points.size(); i++) {
            for (int j = i + 1; j < points.size(); j++) {
                min = Math.min(min, points.get(i).distance(points.get(j)));
            }
        }
        return min == Double.MAX_VALUE ? 0 : min;
    }

    /** Number of distinct rows, counted from the leader's facing in steps of the configured spacing. */
    private int distinctRows(List<Location> at, Location leader) {
        PluginSettings st = host.armies().settings();
        double yaw = Math.toRadians(leader.getYaw());
        double fx = -Math.sin(yaw);
        double fz = Math.cos(yaw);
        Set<Long> rows = new HashSet<>();
        for (Location p : at) {
            double behind = -((p.getX() - leader.getX()) * fx + (p.getZ() - leader.getZ()) * fz);
            rows.add(Math.round((behind - st.followDistance) / st.formationSpacing));
        }
        return rows.size();
    }

    private boolean behindLeader(Location p, Location leader, double minBehind) {
        double yaw = Math.toRadians(leader.getYaw());
        double fx = -Math.sin(yaw);
        double fz = Math.cos(yaw);
        return -((p.getX() - leader.getX()) * fx + (p.getZ() - leader.getZ()) * fz) > minBehind;
    }

    /** Combat interrupts formation navigation; the formation resumes when combat ends. Real zombie damage, as in phase 12. */
    private void formationCombat(Runnable next) {
        Army army = liveArmy();
        if (army == null || army.bots().isEmpty()) {
            check("formation.combat.setup", false, "no army");
            finishSuite();
            return;
        }
        Bot victim = army.bots().iterator().next();
        NPC body = host.armies().npc(victim);
        Location at = body.getEntity().getLocation();
        Zombie zombie = at.getWorld().spawn(at.clone().add(2, 0, 0), Zombie.class, z -> {
            z.setAI(false);
            z.setPersistent(true);
            z.setInvulnerable(true);
        });
        ((LivingEntity) body.getEntity()).damage(4.0, zombie);
        waitTicksOutcome(() -> army.bots().stream().anyMatch(b -> b.state() == BotState.COMBAT), 200, started -> {
            check("formation.combat.started", started, "states=" + army.bots().stream().map(b -> b.state().name()).toList());
            // Let the navigator hand over before inspecting it.
            waitTicksOutcome(() -> false, 40, ignored -> {
                List<String> navs = army.bots().stream().map(b -> host.armies().navigator().describe(b.id())).toList();
                boolean noMovement = navs.stream().noneMatch(d -> d.contains("owner=MOVEMENT"));
                boolean combatOwns = navs.stream().anyMatch(d -> d.contains("owner=COMBAT"));
                check("formation.combat.interrupts-formation-navigation", started && noMovement && combatOwns,
                        "movementOwners=" + navs.stream().filter(d -> d.contains("owner=MOVEMENT")).count()
                                + " combatOwners=" + navs.stream().filter(d -> d.contains("owner=COMBAT")).count());
                zombie.remove();
                waitTicksOutcome(() -> army.bots().stream().allMatch(b -> b.state() == BotState.FOLLOW), 600, ended -> {
                    check("formation.combat.ended-and-mode-restored", ended,
                            "states=" + army.bots().stream().map(b -> b.state().name()).distinct().toList());
                    waitTicksOutcome(this::allNearFollowSlots, 1200, back -> {
                        check("formation.combat.formation-resumes", back, "units back at their FOLLOW slots");
                        next.run();
                    });
                });
            });
        });
    }

    /** Promotes the tracked unit through the real chat command, then waits for the rank to change. */
    private Step promote(NullRank rank) {
        return next -> {
            Bot target = liveArmy().bot((UUID) memo.get("formation.promotee"));
            try {
                long id = sendBot("chat", ",\"text\":\"/null promote " + target.username() + " "
                        + rank.name().toLowerCase(java.util.Locale.ROOT) + "\"");
                awaitAck(id, 100, "formation.promote.sent." + rank, ack -> waitTicksOutcome(
                        () -> target.rank() == rank, 300, met -> {
                            check("formation.promote.rank-" + rank.name().toLowerCase(java.util.Locale.ROOT), met,
                                    "rank=" + target.rank() + " name=" + target.username());
                            next.run();
                        }));
            } catch (IOException ex) {
                check("formation.promote.sent." + rank, false, ex.toString());
                finishSuite();
            }
        };
    }

    /**
     * Checks the real equipment of every unit (or of the promoted unit when {@code only} is null, every unit is checked
     * against its own rank). Thorns is never present, and the trim, armour and weapon match the rank profile.
     */
    private void visualCheck(String checkName, NullRank onlyRank) {
        Army army = liveArmy();
        List<String> problems = new ArrayList<>();
        int checked = 0;
        for (Bot b : army == null ? List.<Bot>of() : army.bots()) {
            if (onlyRank != null && b.rank() != onlyRank) {
                continue;
            }
            NPC npc = host.armies().npc(b);
            String problem = npc == null ? "no NPC" : visualProblem(npc, b.rank());
            checked++;
            if (problem != null) {
                problems.add(b.username() + ": " + problem);
            }
        }
        check(checkName, checked > 0 && problems.isEmpty(), "checked=" + checked + " problems=" + problems);
    }

    private String visualProblem(NPC npc, NullRank rank) {
        Equipment equipment = npc.getOrAddTrait(Equipment.class);
        Map<ArmorTrimSpec.Slot, String> trims = host.armies().equipment().rankTrims(rank);
        Map<ArmorTrimSpec.Slot, Equipment.EquipmentSlot> slots = Map.of(
                ArmorTrimSpec.Slot.HELMET, Equipment.EquipmentSlot.HELMET,
                ArmorTrimSpec.Slot.CHESTPLATE, Equipment.EquipmentSlot.CHESTPLATE,
                ArmorTrimSpec.Slot.LEGGINGS, Equipment.EquipmentSlot.LEGGINGS,
                ArmorTrimSpec.Slot.BOOTS, Equipment.EquipmentSlot.BOOTS);
        for (Map.Entry<ArmorTrimSpec.Slot, Equipment.EquipmentSlot> entry : slots.entrySet()) {
            ItemStack item = equipment.get(entry.getValue());
            String piece = entry.getKey().name();
            if (item == null || item.getType() != Material.valueOf("NETHERITE_" + piece)) {
                return piece + " is not netherite armour";
            }
            ArmorTrim trim = item.getItemMeta() instanceof ArmorMeta meta ? meta.getTrim() : null;
            String wanted = trims.get(entry.getKey()).toLowerCase(java.util.Locale.ROOT);
            if (trim == null || !trim.getMaterial().getKey().getKey().equals(wanted)
                    || !trim.getPattern().getKey().getKey().equals(ArmorTrimSpec.PATTERN.toLowerCase(java.util.Locale.ROOT))) {
                return piece + " trim is not " + wanted + "/flow";
            }
            List<String> thorns = NullEquipmentManager.validateArmor(item);
            if (!thorns.isEmpty()) {
                return thorns.get(0);
            }
        }
        ItemStack hand = equipment.get(Equipment.EquipmentSlot.HAND);
        String wantedHand = WeaponPolicy.forRank(rank).mainHand().material();
        if (hand == null || hand.getType() != Material.valueOf(wantedHand)) {
            return "weapon is not " + wantedHand;
        }
        return null;
    }
}
