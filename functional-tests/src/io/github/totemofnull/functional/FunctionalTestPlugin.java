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
import io.github.totemofnull.totem.NullTotemFactory;
import io.github.totemofnull.totem.TotemIdentity;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.npc.NPCRegistry;
import net.citizensnpcs.api.trait.trait.Equipment;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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

    private int phase;
    private int failures;
    private TotemOfNullPlugin host;
    /** Last damage event seen at MONITOR priority (after TotemOfNull's listeners), for diagnostics. */
    private volatile String lastDamageEvent = "none";

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void onDamage(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
                lastDamageEvent = "damager=" + event.getDamager().getType() + " cause=" + event.getCause()
                        + " cancelled=" + event.isCancelled() + " victim=" + event.getEntity().getType();
            }

            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void onRemove(org.bukkit.event.entity.EntityRemoveEvent event) {
                if (event.getEntity() instanceof org.bukkit.entity.Player && event.getEntity().getName() != null
                        && event.getEntity().hasMetadata("NPC")) {
                    getLogger().info("FT-DIAG NPC entity removed: " + event.getEntity().getName()
                            + " cause=" + event.getCause().name());
                }
            }
        }, this);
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
                case 1 -> phaseCreate();
                case 2 -> phaseRestoredAndVoidLink();
                case 3 -> phaseVoidLinkPersisted();
                default -> check("phase.known", false, "unknown phase " + phase);
            }
        } catch (RuntimeException | IOException ex) {
            check("phase." + phase + ".unexpected-exception", false, ex.toString());
            getLogger().severe(ex.toString());
        }
        getLogger().info("FT_SUITE_COMPLETE phase=" + phase + " failures=" + failures);
        Bukkit.getScheduler().runTaskLater(this, () -> Bukkit.getServer().shutdown(), 20L);
    }

    // ---------------------------------------------------------------- phase 1

    private void phaseCreate() throws IOException {
        ArmyManager armies = host.armies();
        PluginSettings settings = armies.settings();
        check("restore.start.empty", armies.armies().isEmpty(), "fresh data directory expected");

        Army army = armies.getOrCreateArmy(LEADER);
        NullNPCFactory factory = new NullNPCFactory(armies.equipment(), new NullSkinManager(settings), getLogger());
        NullNameGenerator names = new NullNameGenerator(new Random(7L), settings.apexLength);
        World world = Bukkit.getWorlds().get(0);
        Location base = world.getSpawnLocation().clone().add(0.5, 0, 0.5);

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
            checkChestTrim(npc, bot.rank());
            checkNoThorns(npc, rankName);
            state.append(bot.npcId()).append('|').append(bot.rank().name()).append('|')
                    .append(bot.username()).append('\n');
        }
        state.append("army|").append(army.id()).append('\n');
        Files.writeString(getDataFolder().toPath().resolve(STATE_FILE), state.toString(), StandardCharsets.UTF_8);

        phaseFriendlyFire(bots, base);
        phaseTotemIdentity(armies, army, settings);

        // Skin: no texture or signature is configured in the test server, so no skin can be applied.
        check("skin.failure.handled", !new NullSkinManager(settings).applyBlackSkin(
                registry.getById(bots.get(0).npcId())) && registry.getById(bots.get(0).npcId()).isSpawned(),
                "unconfigured skin reports false and keeps the NPC");
        notTested("skin.black.applied", "requires skins.texture and skins.signature; no valid signed texture is available offline");
        notTested("combat.leader.attacked.assist", "needs a connected Player leader; no player client in this harness");
        notTested("command.null.*", "commands require a Player sender; no player client in this harness");
        notTested("totem.vanilla-activation.and-slot-movement", "needs EntityResurrectEvent from a real player");
        notTested("construction.physical.placement", "needs WorldEdit runtime; not installed (see report)");
        notTested("sentinel.integration", "Sentinel is not integrated by the plugin (see report)");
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

    /** Samples the restored units every 10 ticks for diagnosis of unexplained despawns. */
    private void sampleUnits(List<Integer> ids, int remaining) {
        NPCRegistry registry = CitizensAPI.getNPCRegistry();
        StringBuilder line = new StringBuilder("FT-DIAG tick=" + Bukkit.getCurrentTick());
        for (int id : ids) {
            NPC npc = registry.getById(id);
            if (npc == null) {
                line.append(" [").append(id).append(" missing]");
                continue;
            }
            Entity e = npc.getEntity();
            String chunk = "?";
            if (npc.getStoredLocation() != null) {
                Location l = npc.getStoredLocation();
                chunk = l.getWorld() == null ? "noworld" : String.valueOf(l.getWorld().isChunkLoaded(
                        l.getBlockX() >> 4, l.getBlockZ() >> 4));
            }
            line.append(" [").append(id).append(" spawned=").append(npc.isSpawned())
                    .append(" entity=").append(e == null ? "null" : e.isValid())
                    .append(" chunkLoaded=").append(chunk).append("]");
        }
        getLogger().info(line.toString());
        if (remaining > 0) {
            Bukkit.getScheduler().runTaskLater(this, () -> sampleUnits(ids, remaining - 1), 10L);
        }
    }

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
        List<Integer> sampled = new ArrayList<>();
        for (String[] row : stored) {
            if (!row[0].equals("army")) {
                sampled.add(Integer.parseInt(row[0]));
            }
        }
        sampleUnits(sampled, 6);
        for (String[] row : stored) {
            if (row[0].equals("army")) {
                continue;
            }
            int npcId = Integer.parseInt(row[0]);
            Bot bot = armies.registry().botByNpcId(npcId).orElse(null);
            NPC npc = registry.getById(npcId);
            check("restart.npc.restored." + row[1], bot != null && npc != null && bot.rank().name().equals(row[1])
                    && bot.username().equals(row[2]), "npcId=" + npcId + " user=" + row[2]);
            long copies = countNpcsNamed(registry, row[2]);
            check("restart.npc.no-duplicate." + row[1], copies == 1, "copies=" + copies);
            if (npc != null) {
                checkChestTrim(npc, NullRank.valueOf(row[1]));
                check("restart.npc.spawned." + row[1], npc.isSpawned(), "spawned after restart; entity="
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
        notTested("void-link.other-leader-isolated", "requires a second army; covered by ArmyRegistryTest only");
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

    private void checkChestTrim(NPC npc, NullRank rank) {
        ItemStack chest = npc.getOrAddTrait(Equipment.class).get(Equipment.EquipmentSlot.CHESTPLATE);
        String expectedMaterial = switch (rank) {
            case GENERAL -> "redstone";
            case COMMANDER, APEX -> "quartz";
            default -> "netherite";
        };
        ArmorTrim trim = chest != null && chest.getItemMeta() instanceof ArmorMeta meta ? meta.getTrim() : null;
        boolean ok = chest != null && chest.getType() == Material.NETHERITE_CHESTPLATE && trim != null
                && trim.getMaterial().getKey().getKey().equals(expectedMaterial)
                && trim.getPattern().getKey().getKey().equals(ArmorTrimSpec.PATTERN.toLowerCase());
        check("equipment.chest-trim." + rank.name(), ok, "expected netherite armor, trim " + expectedMaterial + "/flow");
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
        check("equipment.no-thorns." + rankName, !thorns, "Thorns on armor");
    }

    private void check(String name, boolean ok, String detail) {
        if (!ok) {
            failures++;
        }
        getLogger().info("FT|" + phase + "|" + name + "|" + (ok ? "PASS" : "FAIL") + "|" + detail);
    }

    private void notTested(String name, String reason) {
        getLogger().info("FT|" + phase + "|" + name + "|NOT_TESTED|" + reason);
    }
}
