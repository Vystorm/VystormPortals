package at.esoren.vystormportals;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.commands.CoreCommands;
import Vystorm.vystorm_core.schedule.TaskGroup;
import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

/** Portal-specific rules and persistence; all visual geometry lives in Vystorm Core. */
public final class PortalsPlugin implements Listener {
    final JavaPlugin owner;

    PortalsPlugin(JavaPlugin owner) { this.owner = owner; }
    org.bukkit.Server getServer() { return owner.getServer(); }
    java.util.logging.Logger getLogger() { return owner.getLogger(); }
    java.io.File getDataFolder() { return owner.getDataFolder(); }
    org.bukkit.configuration.file.FileConfiguration getConfig() { return owner.getConfig(); }
    boolean isEnabled() { return owner.isEnabled(); }

    // Folia (2026-12): state that player, region and global threads share is concurrent; on Paper all of it is used
    // by the main thread only, as before.
    private volatile Map<String, Portal> portals = Map.of();
    private record Failure(long next, int attempts) {}
    private final Map<String, Failure> failures = new java.util.concurrent.ConcurrentHashMap<>();

    boolean retry(String operation, long now) {
        Failure failure = failures.get(operation);
        return failure == null || now >= failure.next();
    }
    void failed(String operation, long now, RuntimeException cause) {
        Failure last = failures.get(operation);
        int attempts = last == null ? 1 : last.attempts() + 1;
        if (attempts == 1 || attempts % 10 == 0) getLogger().warning(operation + " failed (" + attempts + " attempts): " + cause);
        failures.put(operation,new Failure(now + Math.min(1200,20L << Math.min(6,attempts - 1)),attempts));
    }
    void recovered(String operation) {
        Failure last = failures.remove(operation);
        if (last != null) getLogger().info(operation + " recovered after " + last.attempts() + " failed attempts");
    }
    private final Map<UUID, ActiveView> views = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Passage> pending = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, AdmissionCorrection> corrections = new java.util.concurrent.ConcurrentHashMap<>();
    private record Approach(String portal, String reason, Location from) {
        boolean near(Location to) { return from.getWorld().equals(to.getWorld()) && from.distanceSquared(to) <= 9; }
    }
    private final Map<UUID, Approach> approaches = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Approach> projections = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, String> hourStates = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Portal> arrivals = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> cooldown = new java.util.concurrent.ConcurrentHashMap<>();
    /** Folia (2026-12): where work about a place or a player runs; at once on Paper. Replaced in onEnable. */
    private Regions regions = new Regions(null);
    Regions regions() { return Regions.or(regions); }
    /** Views granted in the current tick (at most 32; on Folia the players' threads count together). */
    private final java.util.concurrent.atomic.AtomicInteger viewers = new java.util.concurrent.atomic.AtomicInteger();
    PortalFlags flags = PortalFlags.NONE;
    private PortalStore store;
    private PortalStyles styles;
    private PortalHours hours;
    /** 1.33.0: more destinations and entry commands per portal (portal-extras.yml). */
    private PortalExtras extras;
    private UnlitPortals unlit;   // T-325: flat and door portals whose frame broke
    private TaskGroup tasks;
    /** Folia (2026-12): destination blocks for views, read through their region. */
    private ChunkReads reads;
    private DestinationChunks destinationChunks;
    private NativeEndViews endViews;
    private NativeNetherViews netherViews;
    private NativeGatewayViews gatewayViews;
    /** False on Folia: the previews through vanilla portals are off there (see onEnable). */
    private boolean nativeViews = true;
    private InstantPortalTravel instantTravel;
    private EntityTravel entityTravel;
    private PortalMenu menu;
    private PortalPanels panelMenus;
    private PortalTrips trips;
    private boolean tripStoreFailed;
    TravelGates gates;
    /** The homes and warps menu (1.27.0); null without the language system. */
    private TravelMenu travel;
    private volatile Trust trust = new Trust(true, 16, true);
    /** Ticks of the global timer; written by the global thread only. */
    private volatile long tick;
    /** trust.* config: trusted players may use a private portal. Disabled = saved lists are kept but ignored. */
    record Trust(boolean enabled, int maxPerPortal, boolean playerMenu) {
        static Trust read(org.bukkit.configuration.ConfigurationSection c) {
            return new Trust(c.getBoolean("trust.enabled", true), Math.clamp(c.getInt("trust.max-per-portal", 16), 1, Portal.MAX_TRUSTED), c.getBoolean("trust.player-menu", true));
        }
    }
    private record ActiveView(String portal, PortalView.Window view) {}
    /** Everything shown that is not a real block (1.28.0 seam, see {@link PortalView}). */
    private PortalView shown;
    PortalView views() { return shown; }
    private record Passage(String portal, String target, Location start, long due, PlayerMoveEvent admission) {}
    /** The Core hub; set first thing in onEnable. */
    private Vystorm.vystorm_core.API core;
    /** The Core hub for the classes of this plugin (they get the plugin in their constructor). */
    Vystorm.vystorm_core.API core() { return core; }
    public void onEnable() {
        core = CoreApi.api().orElseThrow();
        tasks = core.tasks().of(owner, "portal-visuals");
        regions = new Regions(tasks);
        reads = new ChunkReads(regions);
        shown = new CoreViews(core, owner, reads, regions);
        core.admin().updates().spigot(owner, 139879);
        owner.saveDefaultConfig();
        if (YamlCheck.readConfig(owner, false) != null) {
            getServer().getPluginManager().disablePlugin(owner);
            return;
        }
        try {
            lang = core.lang().register(owner);
        } catch (RuntimeException unavailable) {
            lang = null;
        }
        validateSettings();
        flags = PortalFlags.register(core, owner, lang);
        try {
            // 1.24.0: a reload hook applies changes at once (views read their switches every tick and close when one is
            // off); Core merges new keys into an existing config.yml. Only the short commands and the tutorial need a restart.
            var config = core.settings().config();
            config.registerAll(owner, this::reloadSettings);
            declareSwitches(config, owner, lang);
        } catch (RuntimeException configMenuUnavailable) {
            getLogger().fine("Config menu unavailable: " + configMenuUnavailable);
        }
        try {
            if (PortalSwitches.on(getConfig(), PortalSwitches.TUTORIAL)) core.registerTutorial(owner);
        } catch (RuntimeException noTutorial) {
            getLogger().fine("Tutorial not registered: " + noTutorial);
        }
        store = new PortalStore(getDataFolder().toPath().resolve("portals.yml"));
        try {
            portals = store.load();
            Map<String, Portal> centred = PortalShapes.centred(portals);
            if (centred != portals) {
                long moved = portals.keySet().stream().filter(id -> !centred.get(id).frame().equals(portals.get(id).frame())).count();
                portals = centred;
                store.save(portals);
                getLogger().info("Moved " + moved + " even-width portal(s) half a block onto their opening (1.28.1)");
            }
        } catch (Exception failure) {
            getLogger().severe("Manual portals are read-only until restart. Repair portals.yml: " + failure);
            store = null;
            portals = Map.of();
        }
        styles = new PortalStyles(getDataFolder().toPath().resolve("styles.yml"), core.data().files());
        if (store != null) styles.retain(portals.keySet());
        hours = new PortalHours(getDataFolder().toPath().resolve("hours.yml"), core.data().files());
        if (store != null) hours.retain(portals.keySet());
        unlit = new UnlitPortals(getDataFolder().toPath().resolve("unlit.yml"), core.data().files());
        if (store != null) unlit.retain(portals.keySet());
        extras = new PortalExtras(getDataFolder().toPath().resolve("portal-extras.yml"), core.data().files());
        if (store != null) extras.retain(portals.keySet());
        counts = new PlayerCounts(getDataFolder().toPath().resolve("players.yml"), core.data().files());
        if (counts.problem() != null) getLogger().severe(counts.problem());
        getServer().getPluginManager().registerEvents(this, owner);
        handleBlockEvents(core.priority().stages());
        handleSharedEvents(core.priority().stages());
        core.command().register(owner, lang, commandSpec(this));
        if (getConfig().getBoolean("travel-gates.enabled", true) && getConfig().getBoolean("travel-gates.short-commands", true))
            for (CommandSpec spec : gateCommands(this)) {
                try {
                    core.command().register(owner, lang, spec);
                } catch (RuntimeException taken) {
                    getLogger().info("/" + spec.name() + " not registered (" + taken.getMessage() + "); /vportal " + spec.name() + " still works");
                }
            }
        // 1.28.0: /spawn and /setspawn are left to another plugin that already has them (EssentialsX-like); the console says so
        if (PortalSwitches.spawn(getConfig()) && getConfig().getBoolean("spawn.short-commands", true))
            for (CommandSpec spec : spawnCommands(this)) {
                String foreign = foreignOwner(spec.name());
                if (foreign != null) {
                    getLogger().info("/" + spec.name() + " belongs to " + foreign + "; Vystorm Portals leaves it alone, use /vportal " + spec.name());
                    continue;
                }
                try {
                    var registration = core.command().register(owner, lang, spec);
                    String conflict = registration == null ? null : registration.labelConflict();
                    if (conflict != null) getLogger().info("/" + spec.name() + " is taken (" + conflict + "); use /vportal " + spec.name() + " or /vystormportals:" + spec.name());
                } catch (RuntimeException | LinkageError taken) {
                    getLogger().info("/" + spec.name() + " not registered (" + taken.getMessage() + "); /vportal " + spec.name() + " still works");
                }
            }
        destinationChunks = new DestinationChunks(owner, core.compat().platform());
        if (Regions.threaded()) destinationChunks.nextTick(regions()::next);   // Folia (2026-12): no main-thread scheduler
        getServer().getPluginManager().registerEvents(destinationChunks, owner);
        gates = new TravelGates(this, destinationChunks, System::currentTimeMillis);
        try {
            PortalsPlaceholders.register(core.placeholders(), owner, lang, placeholderSource());
        } catch (RuntimeException unavailable) {
            getLogger().warning("Placeholders not registered: " + unavailable);
        }
        try {
            trips = new PortalTrips(this, destinationChunks);
            getServer().getPluginManager().registerEvents(trips, owner);
            trips.handleSharedEvents(core.priority().stages());
        } catch (Exception failure) {
            tripStoreFailed = true;
            getLogger().severe("Portal itineraries unavailable; preserving trips.yml: " + failure);
        }
        endViews = new NativeEndViews(owner, core, destinationChunks, shown);
        netherViews = new NativeNetherViews(owner, core, destinationChunks, shown);
        gatewayViews = new NativeGatewayViews(owner, core, destinationChunks, shown);
        // Folia (2026-12): the previews into vanilla Nether, End and gateway portals read and prepare the other
        // dimension from the player's thread (and the Nether one builds its counterpart through Minecraft's portal
        // code); there is no single thread for that on Folia, so they are off there. Vanilla travel is untouched.
        nativeViews = TaskGroup.supports(TaskGroup.ServerFeature.MAIN_THREAD);
        if (nativeViews) getServer().getPluginManager().registerEvents(netherViews, owner);
        else TaskGroup.unsupported(owner, TaskGroup.ServerFeature.MAIN_THREAD, "Previews through vanilla Nether, End and gateway portals");
        applyInstantTravel();
        entityTravel = new EntityTravel(this, EntityTravel.Options.read(getConfig()));
        tasks.timer(1, 1, this::update);
        tasks.timer(1200, 1200, this::saveCounts);
        ownerNames();
        applyRankings();
        trust = Trust.read(getConfig());
        // the menu object always exists so menu.enabled can be switched at runtime; access checks the switch
        if (lang != null) {
            menu = new PortalMenu(this, lang);
            travel = new TravelMenu(this, lang);
        }
        if (lang != null) {
            try {
                PortalPanels created = new PortalPanels(this, lang, menu);
                try {
                    created.register(true);
                    panelMenus = created;
                } catch (RuntimeException | LinkageError failure) {
                    created.close();
                    throw failure;
                }
            } catch (RuntimeException | LinkageError unavailable) {
                getLogger().info("Core panels unavailable; using chest menus: " + unavailable);
            }
        }
        if (menu != null && panelMenus == null) {
            try {
                core.gui().registerMenu(owner, "portals", lang.ref("menu.entry"), Material.ENDER_EYE,
                    p -> PortalSwitches.menu(getConfig()) && p.hasPermission("vystormportals.menu") && p.hasPermission("vystormportals.use"), this::openMenu,
                    Vystorm.vystorm_core._uiMethods.menu.MenuCategory.WORLD.group(), lang.ref("menu.entry-desc"));
                } catch (RuntimeException unavailable) {
                getLogger().info("Core main menu unavailable; /vportal menu still works");
            }
        }
        if (travel != null && panelMenus == null) {
            try {
                core.gui().registerMenu(owner, TravelMenu.NAME, lang.ref("travel.entry"), Material.RED_BED, travel::access,
                    p -> TravelChest.open(travel, p), Vystorm.vystorm_core._uiMethods.menu.MenuCategory.WORLD.group(), lang.ref("travel.entry-desc"));
            } catch (RuntimeException unavailable) {
                getLogger().info("Core main menu unavailable; /homes and /warps still work");
            }
        }
        // always registered; the entry is only shown while trust.enabled, trust.player-menu and manual portals are on
        if (lang != null) {
            try {
                TrustMenuEntries.register(this, lang);
            } catch (RuntimeException failure) {
                getLogger().warning("Player menu entry unavailable: " + failure.getMessage());
            }
        }
    }
    public void onDisable() {
        if (gates != null) {
            gates.shutdown();
            gates = null;
        }
        if (panelMenus != null) {
            panelMenus.close();
            panelMenus = null;
        }
        if (trips != null) trips.close();
        if (entityTravel != null) entityTravel.close();
        // Folia: off the global thread at shutdown the gamerules cannot be restored (they stay at 0)
        if (instantTravel != null) { InstantPortalTravel travel = instantTravel; regions().global(travel::close); }
        if (tasks != null) tasks.close();
        if (counts != null) {
            try { counts.write(counts.takeChanges()); }
            catch (java.io.IOException failure) { getLogger().warning("Could not save players.yml: " + failure.getMessage()); }
        }
        if (endViews != null) endViews.close();
        if (gatewayViews != null) gatewayViews.close();
        if (netherViews != null) netherViews.close();
        if (destinationChunks != null) destinationChunks.close();
        if (shown != null) shown.close();
        if (reads != null) reads.clear();
        if (core != null) core.particle().visuals().release(owner);
        views.clear();
        pending.clear();
        corrections.clear();
        cooldown.clear();
    }
    /** What Core receives for {@code /vadmin features}: every switch with its name and description (FeatureLabelsTest runs this). */
    static void declareSwitches(Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface config, org.bukkit.plugin.Plugin plugin, Vystorm.vystorm_core.lang.Lang lang) {
        if (lang != null) config.feature(plugin,"native-instant-travel",lang.ref("feature-names.native-instant-travel"),lang.ref("features.native-instant-travel"));
        for (String path : PortalSwitches.all()) {
            String description = lang == null ? null : lang.ref(PortalSwitches.descriptionKey(path));
            String label = lang == null ? null : lang.ref(PortalSwitches.labelKey(path));
            if (PortalSwitches.DECLARED.contains(path)) config.feature(plugin, path, label, description);
            else if (description != null) config.label(plugin, path, label, description);
        }
        for (String key : PortalSwitches.RESTART) config.activation(plugin, key, Vystorm.vystorm_core._uiMethods.settings.SettingPolicy.Activation.RESTART);
    }

    /**
     * The reload hook (1.24.0): reads config.yml again and applies every switch at once. Views and gates read their
     * switches every tick and close when one is off, so open views are safe; instant travel restores or sets the
     * gamerules; entity travel starts fresh. Only travel-gates.short-commands and tutorial.enabled need a restart.
     */
    void reloadSettings() {
        // a config.yml with a YAML error is left as it is and the last good settings stay (reported in the console)
        List<Boolean> listed = listing();
        if (YamlCheck.readConfig(owner, true) != null) return;
        validateSettings();
        flags = PortalFlags.register(core, owner, lang);
        // tab completion asks the switches live; a changed switch only needs the players' command lists sent again
        if (core != null && !listed.equals(listing())) core.command().refresh();
        trust = Trust.read(getConfig());
        applyInstantTravel();
        if (entityTravel != null) entityTravel.close();
        entityTravel = new EntityTravel(this, EntityTravel.Options.read(getConfig()));
        if (gates != null) gates.reload();
        if (!PortalSwitches.on(getConfig(), PortalSwitches.MANUAL)) {
            pending.clear();
            for (UUID id : List.copyOf(views.keySet())) stopView(id);
        }
        applyRankings();
    }

    // ---- rankings portals:travels and portals:built (1.26.0) ---------------------------------------------------------

    private PlayerCounts counts;

    private boolean rankingsOn() { return PortalSwitches.on(getConfig(), PortalSwitches.RANKINGS); }

    /**
     * Declares the rankings on a Core with the capability {@code placeholder-rankings} (0.67.0); on an older Core
     * nothing happens. At start and after every reload, so {@code rankings.enabled} and
     * {@code manual-portals.enabled} apply without a restart.
     */
    private void applyRankings() {
        if (core == null) return;
        boolean has;
        try { has = CoreApi.has("placeholder-rankings"); } catch (RuntimeException | LinkageError old) { has = false; }
        PortalsPlaceholders.rankings(core.placeholders(), owner, has, rankingsOn(), PortalSwitches.manual(getConfig()), counts,
                () -> portals, id -> counts.nameOf(id), lang, getLogger());
    }

    /** One trip through a manual portal or a travel gate, for portals:travels (counted while rankings.enabled is on). */
    void travelled(Player player) {
        if (counts != null && player != null && rankingsOn()) counts.travelled(player.getUniqueId(), player.getName());
    }

    /** Names for portals:built: owners not yet in players.yml are looked up once at start, never inside the ranking. */
    private void ownerNames() {
        if (counts == null || !rankingsOn()) return;
        for (Portal portal : portals.values()) {
            if (counts.nameOf(portal.owner()) != null) continue;
            String name = getServer().getOfflinePlayer(portal.owner()).getName();
            if (name != null) counts.name(portal.owner(), name);
        }
    }

    @EventHandler public void rememberName(PlayerJoinEvent event) {
        if (counts != null && rankingsOn()) counts.name(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    /** At most once a minute: writes players.yml off the server thread when something changed. */
    private void saveCounts() {
        PlayerCounts store = counts;
        PlayerCounts.Snapshot changes = store == null ? null : store.takeChanges();
        if (changes == null) return;
        tasks.async(() -> {
            try { store.write(changes); }
            catch (java.io.IOException failure) {
                getLogger().warning("Could not save players.yml: " + failure.getMessage());
                tasks.later(1, store::failed);
            }
        });
    }
    /** instant-travel: sets the native dwell time to zero while on, restores the gamerules when it goes off. */
    private void applyInstantTravel() {
        boolean wanted = getConfig().getBoolean("native-instant-travel", getConfig().getBoolean("instant-travel", true));
        // Folia (2026-12): gamerules change on the global thread only (at once on Paper, as before)
        if (wanted && instantTravel == null) {
            InstantPortalTravel travel = instantTravel = new InstantPortalTravel(world -> !getConfig().getStringList("native-delay-worlds").contains(world.getName()));
            regions().global(() -> getServer().getWorlds().forEach(travel::apply));
            getServer().getPluginManager().registerEvents(instantTravel, owner);
        } else if (wanted) {
            InstantPortalTravel travel = instantTravel;
            regions().global(() -> getServer().getWorlds().forEach(travel::apply));
        } else if (instantTravel != null) {
            org.bukkit.event.HandlerList.unregisterAll(instantTravel);
            regions().global(instantTravel::close);
            instantTravel = null;
        }
    }
    boolean manualOn() { return PortalSwitches.manual(getConfig()); }

    // ---- flat and door portals (1.28.0) -------------------------------------------------------------------------------

    private record HoleState(long tick, boolean open) {}
    private final Map<String, HoleState> holes = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Whether a portal works now: upright always; a flat portal while flat-portals.enabled is on and every cell of its
     * hole is still open (read at most once a second); a door portal while doors.enabled is on and its door is there
     * and open (read every time, after the cheap checks).
     */
    boolean active(Portal portal) {
        if (portal.shape() != Portal.Shape.UPRIGHT && unlit != null && unlit.out(portal.id())) return false;
        return switch (portal.shape()) {
            case UPRIGHT -> true;
            case FLOOR, CEILING -> PortalSwitches.flat(getConfig()) && holeOpen(portal);
            case DOOR -> PortalSwitches.doors(getConfig()) && doorOpen(portal);
        };
    }

    private boolean holeOpen(Portal portal) {
        HoleState seen = holes.get(portal.id());
        if (seen != null && tick - seen.tick() < 20) return seen.open();
        World world = getServer().getWorld(portal.frame().world());
        if (world != null && !Regions.owns(place(world, portal))) return elsewhere("hole:" + portal.id(), portal, world, () -> holeRead(portal, world));
        boolean open = holeRead(portal, world);
        holes.put(portal.id(), new HoleState(tick, open));
        return open;
    }

    /** Whether every frame block of the flat portal stands and every cell of its hole is open (world null: no). */
    private boolean holeRead(Portal portal, World world) {
        boolean open = world != null;
        if (open) {
            FlatPortals.Probe probe = frameProbe(world);
            FlatPortals.Hole hole = FlatPortals.Hole.of(portal.frame());
            for (BlockPosition side : hole.sides()) if (!probe.solid(side.x(), side.y(), side.z())) { open = false; break; }
            for (BlockPosition p : hole.cells()) if (!probe.open(p.x(), p.y(), p.z())) { open = false; break; }
        }
        return open;
    }

    private boolean doorOpen(Portal portal) {
        World world = getServer().getWorld(portal.frame().world());
        if (world != null && !Regions.owns(place(world, portal))) return elsewhere("door:" + portal.id(), portal, world, () -> DoorPortals.open(portal.frame(), doorProbe(world)));
        return world != null && DoorPortals.open(portal.frame(), doorProbe(world));
    }

    /** Folia (2026-12): states of portals in other regions, read on their own threads (never used on Paper). */
    private final Map<String, HoleState> elsewhere = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Folia (2026-12): the state of a portal whose blocks another region owns. The answer is the one read there last
     * (no until the first read); it is read again on that region's thread at most once a second.
     */
    private boolean elsewhere(String key, Portal portal, World world, java.util.function.BooleanSupplier read) {
        HoleState seen = elsewhere.get(key);
        if (seen == null || tick - seen.tick() >= 20) {
            elsewhere.put(key, new HoleState(tick, seen != null && seen.open()));
            regions().at(place(world, portal), () -> elsewhere.put(key, new HoleState(tick, read.getAsBoolean())));
        }
        return seen != null && seen.open();
    }

    /** Whether the player gets the window of this portal: flat ones only from above, doors while open and doors.view is on. */
    private boolean viewable(Portal portal, Point3 eye) {
        if (portal.shape() == Portal.Shape.UPRIGHT) return true;
        if (portal.shape() == Portal.Shape.DOOR) return getConfig().getBoolean("doors.view", true) && active(portal);
        return eye.y() > portal.frame().origin().y() + FlatPortals.PLANE && active(portal);
    }

    /** The destination plane a flat opening looks down into: the other flat hole, or the foot of an upright portal. */
    static HorizontalFrame flatTarget(Portal entrance, Portal destination) {
        HorizontalFrame entry = entrance.horizontal();
        Point3 at;
        if (destination.flat()) at = destination.horizontal().origin();
        else {
            Point3 foot = destination.frame().global(new Point3(0, .05, .8));
            at = new Point3(foot.x(), Math.floor(foot.y()) + FlatPortals.PLANE, foot.z());
        }
        return new HorizontalFrame(destination.frame().world(), at, entry.halfWidth(), entry.halfDepth());
    }

    /** The window counterpart when an upright opening leads into a flat portal: what the player sees after arriving. */
    static ViewFrame uprightTarget(Portal destination, ViewFrame entry) {
        int q = Math.floorMod(entry.quarterTurns() + 2, 4);
        FlatPortals.Hole hole = FlatPortals.Hole.of(destination.frame());
        Point3 at = destination.shape() == Portal.Shape.FLOOR ? FlatPortals.floorSpots(hole, q).getFirst().at()
                : new Point3(hole.centre().x(), hole.y() - 2, hole.centre().z());
        int[] f = TravelGate.forward(q);
        return new ViewFrame(destination.frame().world(), new Point3(at.x() - f[0] * .8, at.y(), at.z() - f[1] * .8), q, entry.halfWidth(), entry.height());
    }

    static FlatPortals.Probe flatProbe(World world) {
        return new FlatPortals.Probe() {
            private org.bukkit.block.Block at(int x, int y, int z) {
                if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return null;
                return world.getBlockAt(x, y, z);
            }
            @Override public boolean open(int x, int y, int z) {
                var b = at(x, y, z);
                return b != null && b.isPassable() && !b.isLiquid() && b.getType() != Material.FIRE && b.getType() != Material.SOUL_FIRE;
            }
            @Override public boolean solid(int x, int y, int z) {
                var b = at(x, y, z);
                return b != null && b.getType().isSolid();
            }
        };
    }

    static DoorPortals.Probe doorProbe(World world) {
        return (x, y, z) -> {
            if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return null;
            if (!(world.getBlockAt(x, y, z).getBlockData() instanceof org.bukkit.block.data.type.Door door)) return null;
            int lower = door.getHalf() == org.bukkit.block.data.Bisected.Half.TOP ? y - 1 : y;
            return new DoorPortals.Door(x, lower, z, quarter(door.getFacing()), door.getHinge() == org.bukkit.block.data.type.Door.Hinge.RIGHT, door.isOpen());
        };
    }

    static int quarter(org.bukkit.block.BlockFace face) {
        return switch (face) { case WEST -> 1; case NORTH -> 2; case EAST -> 3; default -> 0; };
    }

    /** Cells of lit flat portals, per world; rebuilt once a second by {@link #checkFrames}. Fluids do not flow in. */
    private volatile Map<UUID, Set<BlockPosition>> litCells = Map.of();

    /**
     * T-325, vanilla parity: once a second every flat and door portal whose frame lies in loaded chunks is checked. A
     * missing frame block or a filled cell (by hand, explosion, piston, fire, fluid, anything) puts the portal out for
     * good, like a Nether portal; putting the block back does not light it again, flint and steel (or /vportal door)
     * does, and it keeps its name and link.
     */
    void checkFrames() {
        if (unlit == null) return;
        // Folia (2026-12): each frame is read on its region's thread; the lit cells of every portal are kept apart and
        // joined after each check (on Paper all checks run here at once, so the join below sees all of them, as before)
        Map<String, Lit> before = litByPortal;
        Map<String, Lit> next = new java.util.concurrent.ConcurrentHashMap<>();
        litByPortal = next;
        for (Portal portal : portals.values()) {
            if (portal.shape() == Portal.Shape.UPRIGHT || unlit.out(portal.id())) continue;
            if (portal.flat() ? !PortalSwitches.flat(getConfig()) : !PortalSwitches.doors(getConfig())) continue;
            World world = getServer().getWorld(portal.frame().world());
            if (world == null) continue;
            if (portal.flat() && before != null && before.containsKey(portal.id())) next.put(portal.id(), before.get(portal.id()));
            regions().at(place(world, portal), () -> checkFrame(portal, world, next));
        }
        publishLit(next);
    }

    private record Lit(UUID world, Set<BlockPosition> cells) {}
    /** The lit cells of each flat portal, from the last check of its frame. */
    private volatile Map<String, Lit> litByPortal = new java.util.concurrent.ConcurrentHashMap<>();

    /** Checks one flat or door frame on the thread of its region. */
    private void checkFrame(Portal portal, World world, Map<String, Lit> lit) {
        if (unlit.out(portal.id())) { lit.remove(portal.id()); return; }
        PortalIntegrity.Loaded loaded = (x, z) -> world.isChunkLoaded(x >> 4, z >> 4);
        PortalIntegrity.State state = portal.flat()
                ? PortalIntegrity.flat(FlatPortals.Hole.of(portal.frame()), frameProbe(world), loaded)
                : PortalIntegrity.door(portal.frame(), doorProbe(world), loaded);
        if (state == PortalIntegrity.State.BROKEN) {
            lit.remove(portal.id());
            unlit.put(portal.id(), true);
            holes.remove(portal.id());
            if (shown != null && portal.flat()) shown.surface(portal, false);
            for (UUID id : List.copyOf(views.keySet())) {
                ActiveView view = views.get(id);
                if (view == null) continue;
                String source = view.portal();
                Portal from = portals.get(source);
                if (source.equals(portal.id()) || from != null && portal.id().equals(from.target())) stopView(id);
            }
        } else if (portal.flat()) lit.put(portal.id(), new Lit(world.getUID(), FlatPortals.Hole.of(portal.frame()).cells()));
        publishLit(lit);
    }

    /** Joins the lit cells of all flat portals per world, for the fluid check. */
    private void publishLit(Map<String, Lit> lit) {
        if (lit != litByPortal) return;
        Map<UUID, Set<BlockPosition>> cells = new HashMap<>();
        for (Lit l : lit.values()) cells.computeIfAbsent(l.world(), w -> new HashSet<>()).addAll(l.cells());
        litCells = cells;
    }

    /** The place of a portal (its frame origin) for region work. */
    static Location place(World world, Portal portal) {
        Point3 o = portal.frame().origin();
        return new Location(world, o.x(), o.y(), o.z());
    }

    /** The block reader of {@link #checkFrames} (a seam for tests). */
    FlatPortals.Probe frameProbe(World world) { return flatProbe(world); }

    /** A lit flat portal stops water and lava like the blocks of a Nether portal do (T-325). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void fluid(org.bukkit.event.block.BlockFromToEvent event) {
        if (litCells.isEmpty()) return;
        org.bukkit.block.Block to = event.getToBlock();
        Set<BlockPosition> cells = litCells.get(to.getWorld().getUID());
        if (cells != null && cells.contains(new BlockPosition(to.getX(), to.getY(), to.getZ()))) event.setCancelled(true);
    }

    /** Blast radius of primed explosives, kept from prime to explosion (T-325). */
    private final Map<UUID, Float> blastRadius = new java.util.concurrent.ConcurrentHashMap<>();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void primed(org.bukkit.event.entity.ExplosionPrimeEvent event) {
        if (blastRadius.size() > 4096) blastRadius.clear();
        blastRadius.put(event.getEntity().getUniqueId(), event.getRadius());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void exploded(org.bukkit.event.entity.EntityExplodeEvent event) {
        Float radius = blastRadius.remove(event.getEntity().getUniqueId());
        blast(event.getLocation(), radius == null ? 4 : radius);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void exploded(org.bukkit.event.block.BlockExplodeEvent event) {
        blast(event.getBlock().getLocation().add(.5, .5, .5), 5);   // beds and respawn anchors
    }

    /** An explosion that reaches a lit flat portal puts it out, as it destroys the blocks of a Nether portal (T-325). */
    private void blast(Location at, double radius) {
        if (unlit == null || at.getWorld() == null || litCells.get(at.getWorld().getUID()) == null) return;
        for (Portal portal : portals.values()) {
            if (!portal.flat() || unlit.out(portal.id()) || !portal.frame().world().equals(at.getWorld().getUID())) continue;
            if (!PortalIntegrity.inBlast(FlatPortals.Hole.of(portal.frame()), at.getX(), at.getY(), at.getZ(), radius)) continue;
            unlit.put(portal.id(), true);
            holes.remove(portal.id());
            if (shown != null) shown.surface(portal, false);
        }
    }

    /** Lights the out flat portal of this hole again, keeping its name and link; true when there was one (T-325). */
    private boolean relight(World world, FlatPortals.Hole hole) {
        if (unlit == null) return false;
        for (Portal other : portals.values()) {
            if (!other.flat() || !other.frame().world().equals(world.getUID()) || !FlatPortals.Hole.of(other.frame()).equals(hole)) continue;
            if (!unlit.out(other.id())) return false;
            unlit.put(other.id(), false);
            holes.remove(other.id());
            return true;
        }
        return false;
    }

    /**
     * Once a second: the lying surface of every flat portal that works and is linked, open and watched (a player within
     * 48 blocks in its world); every other surface goes. With manual portals off nothing is looked at.
     */
    private void syncSurfaces() {
        if (shown == null) return;
        if (!PortalSwitches.flat(getConfig())) { shown.retainSurfaces(Set.of()); return; }
        // every flat portal that is not shown is removed by its own surface(portal, false) below, so only the surfaces
        // of portals that are gone or no longer flat are left for retainSurfaces (Folia: each portal on its region)
        Set<String> keep = new HashSet<>();
        long tick = this.tick;
        for (Portal portal : portals.values()) {
            if (!portal.flat()) continue;
            keep.add(portal.id());
            World world = getServer().getWorld(portal.frame().world());
            if (world == null) { shown.surface(portal, false); continue; }
            regions().at(place(world, portal), () -> syncSurface(portal, world, tick));
        }
        shown.retainSurfaces(keep);
    }

    /** The lying surface of one flat portal, on the thread of its region. */
    private void syncSurface(Portal portal, World world, long tick) {
        Point3 c = portal.frame().origin();
        boolean show = world.isChunkLoaded((int) Math.floor(c.x()) >> 4, (int) Math.floor(c.z()) >> 4)
                && routeOpen(portal, target(portal)) && active(portal) && watched(world, c, 48);
        if (show) {
            Location at = new Location(world, c.x(), c.y() + FlatPortals.PLANE, c.z());
            for (Player viewer : world.getPlayers()) regions().with(viewer, () -> {
                if (viewer.getWorld() != world || viewer.getLocation().distanceSquared(at) > 48 * 48) return;
                if (effect(viewer, "particles")) viewer.spawnParticle(Particle.PORTAL, at, 6, portal.frame().halfWidth() / 2, .1, portal.frame().height() / 4, .2);
                if (tick % 80 == 0 && effect(viewer, "sound")) viewer.playSound(at, "minecraft:block.portal.ambient", 0.25f, 1.0f);
            });
        }
        shown.surface(portal, show);
    }

    /** The closed hole the player looks into: at the top face of its bottom block (looking down) or the bottom face of the block above (looking up). */
    private FlatPortals.Hole lookedAtHole(Player player) {
        org.bukkit.util.RayTraceResult hit;
        try { hit = player.rayTraceBlocks(6); } catch (RuntimeException noTrace) { return null; }
        if (hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() == null) return null;
        org.bukkit.block.BlockFace face = hit.getHitBlockFace();
        if (face != org.bukkit.block.BlockFace.UP && face != org.bukkit.block.BlockFace.DOWN) return null;
        org.bukkit.block.Block cell = hit.getHitBlock().getRelative(face);
        FlatPortals.Probe probe = flatProbe(player.getWorld());
        FlatPortals.Hole hole = FlatPortals.detect(cell.getX(), cell.getY(), cell.getZ(), probe);
        if (hole == null || !FlatPortals.standalone(hole, face == org.bukkit.block.BlockFace.UP, probe)) return null;
        Location feet = player.getLocation();
        if (feet.getBlockY() == hole.y() && hole.inside(feet.getX(), feet.getZ())) return null;   // never a hole you stand in
        if (!mayBuild(player, hit.getHitBlock())) throw new PortalInputException("protected", "You may not build here");
        return hole;
    }

    /**
     * Review fix: whether the player may build at a block, asked the way protection plugins answer it: a right click on
     * the block (claims and regions deny it there). The test event is handed to the other plugins only; nothing in the
     * world changes.
     */
    boolean mayBuild(Player player, org.bukkit.block.Block block) {
        if (player.hasPermission("vystormportals.admin")) return true;
        PlayerInteractEvent probe = new PlayerInteractEvent(player, org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, block, org.bukkit.block.BlockFace.UP);
        try { getServer().getPluginManager().callEvent(probe); }
        catch (RuntimeException failure) { getLogger().fine("Build check failed: " + failure); return false; }
        return probe.useInteractedBlock() != Event.Result.DENY;
    }

    /**
     * Whether a portal can be arrived at now: flat and door portals need their part switched on, a flat portal its
     * hole open, a door portal its door still there (open or closed: you come out beside it).
     */
    boolean reachable(Portal portal) {
        if (portal.shape() != Portal.Shape.UPRIGHT && unlit != null && unlit.out(portal.id())) return false;
        return switch (portal.shape()) {
            case UPRIGHT -> true;
            case FLOOR, CEILING -> active(portal);
            case DOOR -> {
                World world = PortalSwitches.doors(getConfig()) ? getServer().getWorld(portal.frame().world()) : null;
                if (world != null && !Regions.owns(place(world, portal)))
                    yield elsewhere("intact:" + portal.id(), portal, world, () -> DoorPortals.intact(portal.frame(), doorProbe(world)));
                yield world != null && DoorPortals.intact(portal.frame(), doorProbe(world));
            }
        };
    }

    /** A new flat portal of the hole: a floor portal when looked into from above, a ceiling portal from below. */
    private Portal flatPortal(String id, Player player, FlatPortals.Hole hole) {
        for (Portal other : portals.values())
            if (other.flat() && other.frame().world().equals(player.getWorld().getUID()) && FlatPortals.Hole.of(other.frame()).equals(hole))
                throw new PortalInputException("flat-taken", "That hole is already portal " + other.id(), other.id());
        boolean floor = player.getEyeLocation().getY() > hole.y() + FlatPortals.PLANE;
        return new Portal(id, player.getUniqueId(), hole.frame(player.getWorld().getUID()), null, true, 0, Set.of(), false,
                floor ? Portal.Shape.FLOOR : Portal.Shape.CEILING);
    }

    /** {@code prefix} with the lowest free number (flat-1, door-2 ...). */
    static String freeName(Map<String, Portal> portals, String prefix) {
        for (int n = 1; ; n++) if (!portals.containsKey(prefix + n)) return prefix + n;
    }

    /** The player's last new unlinked flat or door portal of the last ten minutes, to link a new one with. */
    private record Pairing(String id, long until) {}
    private final Map<UUID, Pairing> pairing = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Pairs a new flat or door portal: when the player made another one of the same kind in the last ten minutes that
     * is still unlinked, returns its id. The caller records the pairing after saving.
     */
    private String partner(Player player, boolean door) {
        Pairing last = pairing.get(player.getUniqueId());
        Portal other = last == null ? null : portals.get(last.id());
        if (other != null && System.currentTimeMillis() < last.until() && other.target() == null
                && other.owner().equals(player.getUniqueId()) && (other.shape() == Portal.Shape.DOOR) == door) return other.id();
        return null;
    }

    private void rememberPair(Player player, String id, String partner) {
        if (partner == null) pairing.put(player.getUniqueId(), new Pairing(id, System.currentTimeMillis() + 600_000));
        else pairing.remove(player.getUniqueId());
    }

    private boolean mayCreate(Player player, ViewFrame frame) {
        if (flags == PortalFlags.NONE) return true;
        World world = getServer().getWorld(frame.world());
        return flags.allowed(PortalFlags.Key.CREATE, player, PortalFlags.origin(world, frame), true);
    }

    boolean mayDepart(Player player, Portal source, boolean tell) {
        return flags.allowed(PortalFlags.Key.USE, player, PortalFlags.origin(player.getWorld(), source.frame()), tell);
    }

    /**
     * 1.28.0: flint and steel on the inside of a flat obsidian frame (the four sides of a closed 2..8 hole are
     * obsidian) lights a flat portal instead of a fire: floor or ceiling by the clicked face, named flat-N, owned by
     * the player. A second frame lit by the same player within ten minutes is linked with the first. Stage ACT: a click
     * that a protection plugin refused never gets here. Needs flat-portals.enabled, vystormportals.flat and room under
     * flat-portals.max-per-player.
     */
    public void light(PlayerInteractEvent event) {
        if (store == null || !PortalSwitches.flat(getConfig())) return;   // switched off: not even the event is looked at
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || event.getItem() == null || event.getItem().getType() != Material.FLINT_AND_STEEL
                || event.getClickedBlock() == null || event.useInteractedBlock() == Event.Result.DENY || event.useItemInHand() == Event.Result.DENY
                || event.getHand() == org.bukkit.inventory.EquipmentSlot.OFF_HAND) return;
        org.bukkit.block.BlockFace face = event.getBlockFace();
        if (face != org.bukkit.block.BlockFace.UP && face != org.bukkit.block.BlockFace.DOWN) return;
        org.bukkit.block.Block cell = event.getClickedBlock().getRelative(face);
        Player player = event.getPlayer();
        World world = player.getWorld();
        FlatPortals.Probe probe = flatProbe(world);
        FlatPortals.Hole hole = FlatPortals.detect(cell.getX(), cell.getY(), cell.getZ(), probe);
        if (hole == null || !FlatPortals.standalone(hole, face == org.bukkit.block.BlockFace.UP, probe)) return;
        for (BlockPosition side : hole.sides()) if (world.getBlockAt(side.x(), side.y(), side.z()).getType() != Material.OBSIDIAN) return;
        String partner = partner(player, false);
        if (!mayCreate(player, hole.frame(world.getUID())) || partner != null && !mayCreate(player, portals.get(partner).frame())) return;
        event.setCancelled(true);   // no fire inside the frame
        if (!player.hasPermission("vystormportals.flat") || !player.hasPermission("vystormportals.use")) { say(player, "denied"); return; }
        if (relight(world, hole)) {   // T-325: like a Nether portal lit again, with its old counterpart
            if (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE) wear(event.getItem(), player, event.getHand());
            Point3 c = hole.centre();
            Location at = new Location(world, c.x(), c.y() + FlatPortals.PLANE, c.z());
            world.playSound(at, "minecraft:block.portal.trigger", 0.4f, 1.4f);
            world.spawnParticle(Particle.PORTAL, at, 40, hole.width() / 3.0, .2, hole.depth() / 3.0, .3);
            return;
        }
        int max = Math.clamp(getConfig().getInt("flat-portals.max-per-player", 4), 0, 64);
        long mine = portals.values().stream().filter(p -> p.flat() && p.owner().equals(player.getUniqueId())).count();
        if (mine >= max && !player.hasPermission("vystormportals.admin")) { say(player, "flat-limit", max); return; }
        try {
            Map<String, Portal> next = new TreeMap<>(portals);
            String id = freeName(next, "flat-");
            Portal made = flatPortal(id, player, hole);
            made = new Portal(id, made.owner(), made.frame(), null, true, 0, Set.of(), false, face == org.bukkit.block.BlockFace.UP ? Portal.Shape.FLOOR : Portal.Shape.CEILING);
            next.put(id, made);
            if (partner != null) next = linked(next, id, partner);
            commit(next);
            rememberPair(player, id, partner);
            if (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE) wear(event.getItem(), player, event.getHand());
            Point3 c = hole.centre();
            Location at = new Location(world, c.x(), c.y() + FlatPortals.PLANE, c.z());
            world.playSound(at, "minecraft:block.portal.trigger", 0.4f, 1.4f);
            world.spawnParticle(Particle.PORTAL, at, 40, hole.width() / 3.0, .2, hole.depth() / 3.0, .3);
            if (partner != null) say(player, "flat-linked", id, partner);
            else say(player, "flat-lit", id);
        } catch (IllegalArgumentException refused) {
            say(player, "invalid", refused instanceof PortalInputException input ? input.translated(lang, player) : refused.getMessage());
        } catch (Exception failure) {
            getLogger().severe("Portal update failed; runtime state retained: " + failure);
            say(player, "failed");
        }
    }

    /** One use of durability, as vanilla lighting costs. */
    private static void wear(org.bukkit.inventory.ItemStack item, Player player, org.bukkit.inventory.EquipmentSlot slot) {
        if (!(item.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable meta)) return;
        if (meta.isUnbreakable()) return;
        try {
            player.damageItemStack(slot, 1);
            return;
        } catch (LinkageError olderServer) {
            int unbreaking = item.getEnchantments().entrySet().stream().filter(e -> Set.of("unbreaking","durability").contains(e.getKey().getKey().getKey())).mapToInt(Map.Entry::getValue).max().orElse(0);
            if (java.util.concurrent.ThreadLocalRandom.current().nextDouble() * (unbreaking + 1.0) >= 1) return;
            var event = new PlayerItemDamageEvent(player,item,1);
            player.getServer().getPluginManager().callEvent(event);
            if (event.isCancelled() || event.getDamage() <= 0) return;
            applyWear(item,player,meta,event.getDamage());
        }
    }

    private static void applyWear(org.bukkit.inventory.ItemStack item, Player player, org.bukkit.inventory.meta.Damageable meta, int amount) {
        int damage = meta.getDamage() + amount;
        if (damage >= item.getType().getMaxDurability()) { item.setAmount(0); player.playSound(player.getLocation(), "minecraft:entity.item.break", 1f, 1f); return; }
        meta.setDamage(damage);
        item.setItemMeta(meta);
    }

    private static boolean watched(World world, Point3 c, double range) {
        for (Player p : world.getPlayers()) {
            Location l = p.getLocation();
            double dx = l.getX() - c.x(), dy = l.getY() - c.y(), dz = l.getZ() - c.z();
            if (dx * dx + dy * dy + dz * dz <= range * range) return true;
        }
        return false;
    }
    /** What the portals placeholders read, looked up at call time (gates is null while the plugin is off). */
    PortalsPlaceholders.Source placeholderSource() {
        return new PortalsPlaceholders.Source() {
            public boolean gatesOn() { return gates != null && gates.enabled(); }
            public boolean energyOn() { return gates != null && gates.energyRules().enabled(); }
            public boolean homesOn() { return PortalSwitches.on(getConfig(), PortalSwitches.HOMES); }
            public boolean warpsOn() { return PortalSwitches.on(getConfig(), PortalSwitches.WARPS); }
            public boolean manualOn() { return PortalSwitches.manual(getConfig()); }
            public double energy(UUID player) { return gates.energyNow(player); }
            public double energyMax() { return gates.energyRules().max(); }
            public long secondsUntilFull(UUID player) {
                var rules = gates.energyRules();
                return rules.secondsUntil(gates.energyNow(player), rules.max());
            }
            public int homes(UUID player) { return gates.points().homes(player).size(); }
            public int maxHomes(Player player) { return gates.maxHomes(player); }
            public int warps() { return gates.points().warps().size(); }
            public Map<String, Portal> portals() { return portals; }
            public boolean open(Portal portal) { return (!PortalSwitches.maintenance(getConfig()) || !portal.paused()) && hoursOpen(portal); }
        };
    }
    /** The portal menu lists and edits manual portals, so it needs menu.enabled and manual-portals.enabled. */
    boolean menuOn() { return PortalSwitches.menu(getConfig()); }
    boolean designerOn() { return PortalSwitches.designer(getConfig()); }
    boolean maintenanceOn() { return PortalSwitches.maintenance(getConfig()); }
    /** Not paused (maintenance.enabled false ignores the pause flags) and both ends exist. */
    boolean routeOpenNow(Portal portal, Portal destination) {
        return PortalSwitches.maintenance(getConfig()) ? portal.routeOpen(destination) : destination != null;
    }
    private void openMenu(Player player) {
        if (menu == null || !isEnabled() || !PortalSwitches.menu(getConfig()) || !player.hasPermission("vystormportals.menu") || !player.hasPermission("vystormportals.use")) return;
        if (panelMenus != null) {
            try {
                if (panelMenus.open(player)) return;
            } catch (RuntimeException unavailable) {
                getLogger().fine("Portal panel unavailable: " + unavailable);
            }
        }
        menu.open(player);
    }
    boolean creatingFlat(Player player) {
        return PortalSwitches.flat(getConfig()) && lookedAtHole(player)!=null;
    }
    boolean openChoices(Player player,String title,List<PortalMenu.Choice> rows,int page,Runnable back) {
        return panelMenus!=null && panelMenus.choices(player,title,rows,page,back);
    }
    PortalTrips trips() { return trips; }
    boolean tripsAvailable(Player player) {
        return trips != null && PortalSwitches.menu(getConfig()) && PortalSwitches.on(getConfig(),PortalSwitches.TRIPS)
                && player.hasPermission("vystormportals.menu") && player.hasPermission("vystormportals.use");
    }
    TravelGates travelGates() { return gates; }
    TravelMenu travelMenu() { return travel; }

    private static Arg<String> upgradeTrack() {
        return Arg.word("track").suggests((ctx, prefix) -> java.util.Arrays.stream(GateUpgrades.Track.values()).map(t -> t.key).filter(k -> k.startsWith(prefix.toLowerCase(Locale.ROOT))).toList());
    }

    /** {@code /vportal upgrades}: the upgrades (menu, or the list in chat); with a track: buys its next level (1.29.0). */
    void upgradeCommand(Player player, String word) {
        if (gates == null) { say(player, PortalSwitches.OFF); return; }
        TravelGates.Msg refused = gates.upgradeRefusal(player);
        if (refused != null) { say(player, refused.key(), refused.args()); return; }
        if (word != null) {
            GateUpgrades.Track track = GateUpgrades.Track.of(word);
            if (track == null) say(player, "upgrade.unknown", word); else gates.upgrade(player, track);
            return;
        }
        if (travel != null && getConfig().getBoolean("menu.enabled", true)) { UpgradeChest.open(travel, player); return; }
        for (TravelMenu.Offer offer : TravelMenu.offers(gates, player)) say(player, offer.next() == null ? "upgrade.line-max" : "upgrade.line",
                plain(player, "upgrade.track-" + offer.track().key), offer.now(), offer.next(), offer.cost());
    }
    /**
     * Opens the homes and warps menu (1.27.0): as a screen when the player can get one, else as the chest. False when
     * the player may not open it (menu.enabled off, travel gates off, no permission).
     */
    boolean openTravel(Player player) {
        if (travel == null || !travel.access(player)) return false;
        if (panelMenus != null) {
            try {
                if (panelMenus.openTravel(player)) return true;
            } catch (RuntimeException unavailable) {
                getLogger().fine("Travel panel unavailable: " + unavailable);
            }
        }
        TravelChest.open(travel, player);
        return true;
    }
    /** Plain {@code /homes} and {@code /warps} (1.27.0): the menu for players who may open it, else the chat list as before. */
    void travelList(Player player, TravelGates.Kind kind) {
        gates(g -> {
            boolean part = travel != null && (kind == TravelGates.Kind.HOME ? travel.homes(player) : travel.warps(player));
            if (part) {
                travel.browse(player,kind,"",0);
                if(openTravel(player)) return;
            }
            if (kind == TravelGates.Kind.HOME) g.homes(player); else g.warps(player);
        }, player);
    }
    void openTrust(Player viewer, Player target) {
        if (!isEnabled() || !trust.playerMenu() || !target.isOnline() || !TrustMenuEntries.visible(this, viewer, target)) return;
        if (panelMenus != null) {
            try {
                if (panelMenus.openTrust(viewer, target)) return;
            } catch (RuntimeException unavailable) {
                getLogger().fine("Trust panel unavailable: " + unavailable);
            }
        }
        TrustMenuEntries.picker(this, lang, viewer, target);
    }
    private static Point3 point(Location p) {
        return new Point3(p.getX(), p.getY(), p.getZ());
    }
    boolean allowed(Player player, Portal p) {
        return player.hasPermission("vystormportals.use") && (p.publicAccess() || p.owner().equals(player.getUniqueId())
                || (trust.enabled() && p.trusted().contains(player.getUniqueId())) || player.hasPermission("vystormportals.admin"));
    }
    /** Owner or admin, and allowed to run editing commands at all. */
    boolean canEdit(Player player, Portal p) {
        return (player.hasPermission("vystormportals.create") || player.hasPermission("vystormportals.admin") || p.flat() && player.hasPermission("vystormportals.flat"))
                && (p.owner().equals(player.getUniqueId()) || player.hasPermission("vystormportals.admin"));
    }
    Map<String, Portal> portals() {
        return portals;
    }
    PortalStyles styles() {
        return styles;
    }
    PortalHours hours() {
        return hours;
    }
    /** Local time for opening hours: setting opening-hours.timezone, else the server's zone. */
    void validateSettings() {
        var links = getConfig().getConfigurationSection("world-links");
        if (links != null) for (String source : links.getKeys(false)) {
            var routes = links.getConfigurationSection(source);
            if (routes == null) { getLogger().warning("Invalid world-links entry: " + source); continue; }
            for (String key : routes.getKeys(false)) {
                String name = routes.getString(key,"");
                World target = getServer().getWorld(name);
                boolean known = getServer().getWorlds().stream().anyMatch(w -> w.getUID().toString().equals(source));
                String type = target == null ? "" : switch(target.getEnvironment()) {
                    case NORMAL -> "overworld"; case NETHER -> "nether"; case THE_END -> "end"; default -> "";
                };
                if (!known || !key.equals(type)) getLogger().warning("Invalid world mapping " + source + "." + key + " -> " + name);
            }
        }
        String zone = getConfig().getString("opening-hours.timezone", "");
        if (zone != null && !zone.isBlank()) try { java.time.ZoneId.of(zone.strip()); }
        catch (java.time.DateTimeException invalid) { getLogger().warning("Invalid opening-hours.timezone " + zone + ". Using " + java.time.ZoneId.systemDefault()); }
    }
    java.time.ZoneId zone() {
        String zone = getConfig().getString("opening-hours.timezone", "");
        try {
            return zone == null || zone.isBlank() ? java.time.ZoneId.systemDefault() : java.time.ZoneId.of(zone.strip());
        } catch (java.time.DateTimeException invalid) {
            return java.time.ZoneId.systemDefault();
        }
    }
    java.time.LocalDateTime localNow() { return java.time.LocalDateTime.now(zone()); }
    /** Inside its opening hours (or without any); timed portals off = always. */
    boolean hoursOpen(Portal portal) {
        return portal == null || hours == null || !getConfig().getBoolean("opening-hours.enabled", true) || hours.openAt(portal.id(), localNow());
    }
    /** Not paused and both ends inside their opening hours. */
    boolean routeOpen(Portal portal, Portal destination) {
        return routeOpenNow(portal, destination) && hoursOpen(portal) && hoursOpen(destination);
    }
    /** "opens in 3 h 05 min" for a closed portal, or empty. */
    private String nextOpening(Portal portal) {
        if (hours == null) return "";
        return hours.of(portal.id()).flatMap(s -> s.untilChange(localNow())).map(PortalHours::duration).orElse("-");
    }
    /** Action bar countdown for players within 6 blocks of a portal with opening hours, every second. */
    private void hoursBar() {
        if (hours == null || !getConfig().getBoolean("opening-hours.enabled", true) || !PortalSwitches.manual(getConfig()) || lang == null) {
            hourStates.clear();
            return;
        }
        java.time.LocalDateTime now = localNow();
        for (Player player : getServer().getOnlinePlayers()) regions().with(player, () -> hoursBar(player, now));
    }

    /** The opening-hours bar of one player, on his thread. */
    private void hoursBar(Player player, java.time.LocalDateTime now) {
        {
            if (!player.isOnline()) return;
            Portal shown = null;
            double best = 36;
            for (Portal portal : portals.values()) {
                Portal partner = target(portal);
                if (partner == null || !allowed(player, portal) || !allowed(player, partner)) continue;
                if (hours.of(portal.id()).isEmpty() && hours.of(partner.id()).isEmpty() || !portal.frame().world().equals(player.getWorld().getUID())) continue;
                Point3 o = portal.frame().origin();
                double d = player.getLocation().distanceSquared(new Location(player.getWorld(), o.x(), o.y(), o.z()));
                if (d < best) {
                    best = d;
                    shown = portal;
                }
            }
            if (shown == null) { hourStates.remove(player.getUniqueId()); return; }
            Portal partner = target(shown);
            Portal blocking = maintenanceOn() && shown.paused() ? shown : maintenanceOn() && partner.paused() ? partner
                    : hoursOpen(shown) ? partner : shown;
            boolean usable = routeOpen(shown,partner);
            boolean paused = maintenanceOn() && blocking.paused();
            String state = shown.id() + "/" + partner.id() + "/" + usable + "/" + blocking.id() + "/" + paused;
            if (state.equals(hourStates.put(player.getUniqueId(), state)) && !getConfig().getBoolean("opening-hours.continuous-countdown",false)) return;
            PortalHours.Schedule schedule = hours.of(shown.id()).orElse(null);
            boolean open = usable;
            String change = open ? java.util.stream.Stream.of(schedule, hours.of(partner.id()).orElse(null))
                    .filter(Objects::nonNull).flatMap(s -> s.untilChange(now).stream()).min(java.time.Duration::compareTo).map(PortalHours::duration).orElse(null)
                    : routeOpenNow(shown, partner) ? hours.of(blocking.id()).flatMap(s -> s.untilChange(now)).map(PortalHours::duration).orElse(null) : null;
            String key = paused ? "hours.bar-paused" : open ? (change == null ? "hours.bar-always" : "hours.bar-open") : (change == null ? "hours.bar-never" : "hours.bar-closed");
            core.compat().platform().sendActionBar(player, lang.component(player, key, "name", open ? shown.id() : blocking.id(), "time", change == null ? "" : change));
        }
    }
    /** Style particles every half second and the ambient sound every four seconds, only where a player is within 32 blocks. */
    private void ambient() {
        if (!PortalSwitches.designer(getConfig())) return;   // designer.enabled / manual-portals.enabled (1.24.0)
        long tick = this.tick;
        for (Portal portal : portals.values()) {
            PortalStyles.Style style = styles.of(portal.id());
            if (style.plain() || !routeOpen(portal,target(portal))) continue;
            World world = getServer().getWorld(portal.frame().world());
            if (world == null) continue;
            // Folia (2026-12): the frame is read on its region's thread, each viewer gets the effect on his own
            regions().at(place(world, portal), () -> {
                if (!active(portal)) return;
                Point3 o = portal.frame().origin();
                if (!world.isChunkLoaded((int)Math.floor(o.x())>>4, (int)Math.floor(o.z())>>4)) return;
                for (Player viewer : world.getPlayers()) regions().with(viewer, () -> {
                    if (viewer.getWorld() != world || viewer.getLocation().distanceSquared(new Location(world, o.x(), o.y(), o.z())) > 32 * 32) return;
                    if (effect(viewer, "particles")) PortalStyles.ambient(core.particle().paths(), viewer, portal, style);
                    if (tick % 80 == 0 && effect(viewer, "sound")) PortalStyles.ambientSound(viewer, portal, style);
                });
            });
        }
    }
    void tripCooldown(Player player) {
        cooldown.put(player.getUniqueId(), tick + 40);
    }
    Trust trust() {
        return trust;
    }
    private Portal target(Portal portal) {
        return portal.target() == null ? null : portals.get(portal.target());
    }
    Portal destination(Portal portal) {
        return target(portal);
    }
    private boolean firstApproach(Player player, Portal portal, String reason, Location from) {
        Approach old = approaches.get(player.getUniqueId());
        if (old != null && old.portal().equals(portal.id()) && old.reason().equals(reason) && old.near(from)) return false;
        approaches.put(player.getUniqueId(), new Approach(portal.id(), reason, from.clone()));
        return true;
    }
    static boolean nearArrival(Portal portal, Point3 feet) {
        ViewFrame frame = portal.frame();
        Point3 local = frame.local(feet);
        if (portal.flat()) return Math.abs(feet.y() - frame.origin().y()) <= 3
                && Math.abs(feet.x() - frame.origin().x()) <= frame.halfWidth() + 1
                && Math.abs(feet.z() - frame.origin().z()) <= frame.height() / 2 + 1;
        return Math.abs(local.z()) <= 1.5 && Math.abs(local.x()) <= frame.halfWidth() + .5
                && local.y() >= -1 && local.y() <= frame.height() + 1;
    }
    static boolean effect(Player player, String kind) {
        return !player.getScoreboardTags().contains("vportal.mute." + kind);
    }
    private void stopView(UUID player) {
        ActiveView old = views.remove(player);
        if (old != null) old.view.close();
    }
    /**
     * The global timer (Folia 2026-12: the global region thread). It keeps the global bookkeeping and hands out the
     * rest: the warmups and views of each player run on that player's thread, the checks of each portal on its region's
     * thread. On Paper, Purpur and Spigot all of it runs at once on the main thread in the same order as before.
     */
    private void update() {
        long tick = ++this.tick;
        if (trips != null) trips.tick(tick);
        if (gates != null) gates.tick(tick);
        corrections.clear(); // admission corrections run synchronously after the move event
        for (var item : List.copyOf(pending.entrySet())) {
            Player player = getServer().getPlayer(item.getKey());
            Passage passage = item.getValue();
            if (player == null) { pending.remove(item.getKey(), passage); continue; }
            regions().with(player, () -> warmup(player, passage, tick));
        }
        if (nativeViews) netherViews.tick(tick);
        boolean manual = PortalSwitches.manual(getConfig());
        if (!manual) pending.clear();
        if (entityTravel != null && manual && retry("Manual entity travel",tick)) try {
            entityTravel.tick(tick, portals.values());
            recovered("Manual entity travel");
        } catch (RuntimeException failure) {
            failed("Manual entity travel",tick,failure);
        }
        destinationChunks.expire(tick);
        if (styles != null && tick % 10 == 0) ambient();
        if (tick % 20 == 0) hoursBar();
        if (tick % 20 == 0) checkFrames();
        if (tick % 20 == 0) syncSurfaces();
        viewers.set(0);
        List<Player> online = new ArrayList<>(getServer().getOnlinePlayers());
        if (online.size() > 32) Collections.rotate(online, -(int)((tick / 100 * 32) % online.size()));
        for (Player player : online) regions().with(player, () -> view(player, manual, tick));
        if (tick % 200 == 0) cooldown.entrySet().removeIf(e -> tick >= e.getValue());
    }

    /** One warmup tick of a player waiting at a portal (his own thread). */
    private void warmup(Player player, Passage passage, long tick) {
        if (pending.get(player.getUniqueId()) != passage) return;
        if (!player.isOnline() || player.isDead() || passage.admission.isCancelled() || !player.getWorld().equals(passage.start.getWorld())
                || player.getLocation().distanceSquared(passage.start) > .8 * .8) {
            if (player.isOnline() && !player.isDead() && !passage.admission.isCancelled()
                    && player.getWorld().equals(passage.start.getWorld())) actionBar(player,"warmup-moved");
            pending.remove(player.getUniqueId(), passage);
            return;
        }
        if (tick >= passage.due) {
            if (!pending.remove(player.getUniqueId(), passage)) return;
            Portal source = portals.get(passage.portal);
            if (source != null && manualOn() && mayDepart(player, source, true)) travel(player, passage);
        }
    }

    /** The views of one player in this tick (his own thread): a manual portal, a travel gate or a native portal. */
    private void view(Player player, boolean manual, long tick) {
        {
            if (!player.isOnline()) return;
            Portal nearest = null;
            double best = 144;
            Point3 eye = point(player.getEyeLocation());
            // manual-portals.enabled false (1.24.0): no manual portal is looked for, so its view closes below
            if (manual) for (Portal portal : portals.values()) {
                Portal destination = target(portal);
                if (!routeOpen(portal, destination) || !portal.frame().world().equals(player.getWorld().getUID()) || !allowed(player, portal) || !allowed(player, destination)) continue;
                double d = eye.distanceSquared(portal.frame().origin());
                if (d < best && PortalShapes.beside(portal, eye) && viewable(portal, eye)) {
                    best = d;
                    nearest = portal;
                }
            }
            TravelGates.Side gate = gates == null ? null : gates.nearest(player, eye);
            if (viewers.get() >= 32) {
                if ((nearest != null || gate != null) && tick % 100 == 0) actionBar(player,"view-busy");
                stopView(player.getUniqueId());
                endViews.close(player.getUniqueId());
                gatewayViews.close(player.getUniqueId());
                netherViews.close(player.getUniqueId());
                if (gates != null) gates.release(player.getUniqueId());
                return;
            }
            String operation = nearest == null ? "Native preview " + player.getWorld().getName() : "Manual preview " + nearest.id();
            if (gate != null) {
                stopView(player.getUniqueId());
                endViews.close(player.getUniqueId());
                gatewayViews.close(player.getUniqueId());
                netherViews.close(player.getUniqueId());
                viewers.incrementAndGet();
                gates.show(player, gate, eye, tick);
                return;
            }
            if (gates != null) gates.release(player.getUniqueId());
            if (!retry(operation,tick)) { stopView(player.getUniqueId()); return; }
            if (nearest == null) {
                stopView(player.getUniqueId());
                try {
                    if (!nativeViews) { /* Folia: off, see onEnable */ }
                    else if (netherViews.update(player, tick)) {
                        endViews.close(player.getUniqueId());
                        gatewayViews.close(player.getUniqueId());
                        viewers.incrementAndGet();
                    } else if (endViews.update(player, tick)) {
                        gatewayViews.close(player.getUniqueId());
                        viewers.incrementAndGet();
                    } else if (gatewayViews.update(player, tick)) viewers.incrementAndGet();
                    recovered(operation);
                }
                catch (RuntimeException failure) {
                    endViews.close(player.getUniqueId());
                    gatewayViews.close(player.getUniqueId());
                    netherViews.close(player.getUniqueId());
                    failed(operation,tick,failure);
                }
                return;
            }
            endViews.close(player.getUniqueId());
            gatewayViews.close(player.getUniqueId());
            netherViews.close(player.getUniqueId());
            viewers.incrementAndGet();
            destinationChunks.touch(target(nearest).frame(), tick);
            ActiveView view = views.get(player.getUniqueId());
            boolean opened = false;
            if (view == null || view.view.isClosed() || !view.portal.equals(nearest.id())) {
                opened = true;
                stopView(player.getUniqueId());
                try {
                    // flat and door portals draw no client-only rim: their own frame or door is the rim
                    view = new ActiveView(nearest.id(), shown.window(player, nearest.shape() == Portal.Shape.UPRIGHT ? Material.BLACK_CONCRETE : null));
                    views.put(player.getUniqueId(), view);
                } catch (IllegalStateException busy) {
                    return;
                }
            }
            try {
                Portal destination = target(nearest);
                if (nearest.flat()) {
                    if (!view.view.horizontal(nearest.horizontal(), flatTarget(nearest, destination), eye, FlatPortals.Hole.of(nearest.frame()).cells(), tick)) {
                        stopView(player.getUniqueId());
                        return;
                    }
                } else {
                    ViewFrame entryFrame = oriented(nearest.frame(), eye);
                    ViewFrame exitFrame = entryFrame.quarterTurns() == nearest.frame().quarterTurns() ? destination.frame() : reverse(destination.frame());
                    if (destination.flat()) exitFrame = uprightTarget(destination, entryFrame);
                    if (nearest.shape() == Portal.Shape.DOOR) view.view.doorway(entryFrame, exitFrame, eye, Set.copyOf(DoorPortals.cells(nearest.frame())), tick);
                    else view.view.upright(entryFrame, exitFrame, eye, Set.of(), tick);
                }
                moreDestinationsHint(player, nearest, opened, tick);
                if (tick % 20 == 0 && effect(player, "particles") && nearest.shape() != Portal.Shape.DOOR)
                    core.particle().visuals().particles(player, Particle.END_ROD, PortalShapes.outline(core.particle().paths(), nearest, 8), null);
                recovered(operation);
            } catch (RuntimeException failure) {
                stopView(player.getUniqueId());
                failed(operation,tick,failure);
            }
        }
    }
    /**
     * 1.33.0: riders. A player in a boat or cart sends no moves of his own, so the vehicle's moves are checked: when a
     * ridden vehicle crosses a portal it goes through with everybody on it (entity-travel.riders), else the riders see
     * why in the action bar.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void vehicleMove(org.bukkit.event.vehicle.VehicleMoveEvent event) {
        org.bukkit.entity.Vehicle vehicle = event.getVehicle();
        Player player = null;
        for (org.bukkit.entity.Entity passenger : vehicle.getPassengers()) if (passenger instanceof Player rider) { player = rider; break; }
        if (player == null || !PortalSwitches.manual(getConfig()) || vehicle.getWorld() != event.getTo().getWorld()) return;
        UUID playerId = player.getUniqueId();
        Portal arrived = arrivals.get(playerId);
        if (arrived != null && (!vehicle.getWorld().getUID().equals(arrived.frame().world()) || !nearArrival(arrived, point(event.getTo())))) arrivals.remove(playerId);
        if (trips != null && trips.active(player)) return;
        UUID worldId = vehicle.getWorld().getUID();
        double tx = event.getTo().getX(), ty = event.getTo().getY(), tz = event.getTo().getZ();
        for (Portal portal : portals.values()) {
            var frame = portal.frame();
            if (!frame.world().equals(worldId)) continue;
            double dx = tx - frame.origin().x(), dy = ty - frame.origin().y(), dz = tz - frame.origin().z(), reach = frame.halfWidth() + frame.height() + 3;
            if (dx * dx + dy * dy + dz * dz > reach * reach) continue;
            Portal destination = target(portal);
            if (destination == null || !PortalShapes.crosses(portal, point(event.getFrom()), point(event.getTo()), .3, vehicle.getHeight() + player.getHeight())) continue;
            if (!active(portal) || portal.equals(arrivals.get(playerId))) continue;
            destination = pickDestination(player, portal, destination);
            if (ridersOn() && rideThrough(player, portal, destination, event.getFrom())) return;
            if (firstApproach(player, portal, "vehicle", event.getFrom())) actionBar(player, "gate.vehicle");
            return;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void move(PlayerMoveEvent event) {
        if (event.getTo() == null || event instanceof PlayerTeleportEvent) return;
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        Approach last = approaches.get(playerId);
        if (last != null && !last.near(event.getTo())) approaches.remove(playerId);
        Approach projection = projections.get(playerId);
        if (projection != null && !projection.near(event.getTo())) projections.remove(playerId);
        Portal arrived = arrivals.get(playerId);
        if (arrived != null && (!player.getWorld().getUID().equals(arrived.frame().world())
                || !nearArrival(arrived,point(event.getTo())))) arrivals.remove(playerId);
        if (trips != null && trips.active(player)) return;
        if (gates != null && !player.isInsideVehicle() && gates.enter(player, event.getTo())) return;
        if (!player.getPassengers().isEmpty() || tick < cooldown.getOrDefault(player.getUniqueId(), 0L) || pending.containsKey(player.getUniqueId())) return;
        if (!PortalSwitches.manual(getConfig())) return;
        // Runs for every move of every player: cheap world and distance checks first (1.19.1).
        java.util.UUID worldId = player.getWorld().getUID();
        double tx = event.getTo().getX(), ty = event.getTo().getY(), tz = event.getTo().getZ();
        for (Portal portal : portals.values()) {
            var frame = portal.frame();
            if (!frame.world().equals(worldId)) continue;
            double dx = tx - frame.origin().x(), dy = ty - frame.origin().y(), dz = tz - frame.origin().z(), reach = frame.halfWidth() + frame.height() + 3;
            if (dx * dx + dy * dy + dz * dz > reach * reach) continue;
            Portal destination = target(portal);
            if (destination == null) continue;
            if (!PortalShapes.crosses(portal, point(event.getFrom()), point(event.getTo()), .3, player.getHeight())) continue;
            if (!active(portal)) continue;   // 1.28.0: a closed door is a door, a filled hole or a switched-off part is no portal
            // A falling or jumping player cannot be held at a flat opening, and a door refuses nobody: they pass on.
            if (portal.equals(arrivals.get(playerId))) continue;
            destination = pickDestination(player, portal, destination);
            if (player.isInsideVehicle()) {
                // 1.33.0: a ridden boat, cart, horse or pig goes through with everybody on it (entity-travel.riders)
                if (ridersOn() && rideThrough(player, portal, destination, event.getFrom())) return;
                if (firstApproach(player, portal, "vehicle", event.getFrom())) actionBar(player, "gate.vehicle");
                return;
            }
            if (!mayDepart(player, portal, false)) {
                if (firstApproach(player, portal, "area", event.getFrom())) actionBar(player, "area-blocked", "portals-use");
                continue;
            }
            boolean holdBack = portal.shape() == Portal.Shape.UPRIGHT;
            if (!allowed(player, portal) || !allowed(player, destination)) {
                if (portal.shape() == Portal.Shape.DOOR) continue;
                if (holdBack) event.setTo(event.getFrom()); else tripCooldown(player);
                if (firstApproach(player, portal, "denied", event.getFrom())) say(player, "denied");
                return;
            }
            if (!routeOpenNow(portal, destination)) {
                if (portal.shape() == Portal.Shape.DOOR) continue;
                if (holdBack) event.setTo(event.getFrom()); else tripCooldown(player);
                if (firstApproach(player, portal, "route-paused", event.getFrom())) say(player, "route-paused");
                return;
            }
            if (!hoursOpen(portal) || !hoursOpen(destination)) {
                if (holdBack) event.setTo(event.getFrom());
                Portal closed = hoursOpen(portal) ? destination : portal;
                if (lang != null) lang.send(player, "hours.closed", "name", closed.id(), "time", nextOpening(closed));
                tripCooldown(player);
                return;
            }
            // flat and door portals travel at once: nobody can wait inside a hole or a doorway
            if (getConfig().getBoolean("instant-travel", true) || !holdBack) {
                if (!travel(player, new Passage(portal.id(), destination.id(), event.getFrom().clone(), tick, event))) {
                    if (holdBack) event.setTo(event.getFrom()); else tripCooldown(player);
                }
                return;
            }
            event.setTo(event.getFrom());
            corrections.put(player.getUniqueId(), new AdmissionCorrection(event.getFrom().clone()));
            pending.put(player.getUniqueId(), new Passage(portal.id(), destination.id(), event.getFrom().clone(), tick + Math.max(1, portal.warmupTicks()), event));
            if (portal.warmupTicks() > 0) actionBar(player, "warming", portal.warmupTicks() / 20.0);
            return;
        }
    }
    private boolean travel(Player player, Passage passage) {
        Portal entrance = portals.get(passage.portal), destination = portals.get(passage.target);
        if (entrance == null || !PortalSwitches.manual(getConfig()) || !routeOpenNow(entrance, destination) || !leadsTo(entrance, destination) || !allowed(player, entrance) || !allowed(player, destination)
                || !active(entrance)) return false;
        World world = getServer().getWorld(destination.frame().world());
        if (world == null) {
            if (!reachable(destination)) return false;
            say(player, "unavailable");
            return false;
        }
        // Folia (2026-12): the destination is read on its region's thread, the player travels from his own
        float yaw = player.getLocation().getYaw();
        double height = player.getHeight();
        Point3 start = point(passage.start);
        // 1.28.0: where to come out depends on how both openings lie (PortalShapes.exits); upright to upright as before
        return regions().via(place(world, destination), player,
                () -> !reachable(destination) ? null : PortalShapes.exits(entrance, destination, start, yaw, height,
                        (p, h) -> safe(new Location(world, p.x(), p.y(), p.z()), h)),
                exits -> exits != null && travel(player, passage, entrance, destination, world, exits));
    }

    /** The second half of {@link #travel(Player, Passage)}, on the player's thread with the exits read at the destination. */
    private boolean travel(Player player, Passage passage, Portal entrance, Portal destination, World world, List<PortalShapes.Exit> exits) {
        if (exits.isEmpty()) {
            if (firstApproach(player, entrance, "unsafe", passage.start)) say(player, "unsafe");
            return false;
        }
        PortalShapes.Exit exit = exits.getFirst();
        Location location = new Location(world, exit.position().x(), exit.position().y(), exit.position().z(), exit.yaw(), player.getLocation().getPitch());
        Point3 momentum = new Point3(0, 0, 0);
        if (exit.keepsMomentum()) {
            Vector currentDirection = player.getLocation().getDirection();
            Point3 direction = exit.entry().directionTo(exit.exit(), new Point3(currentDirection.getX(), currentDirection.getY(), currentDirection.getZ()));
            location.setDirection(new Vector(direction.x(), direction.y(), direction.z()));
            Vector velocity = player.getVelocity();
            momentum = exit.entry().directionTo(exit.exit(), new Point3(velocity.getX(), velocity.getY(), velocity.getZ()));
        }
        stopView(player.getUniqueId());
        // 1.29.0: mobs that hunt the player follow him through, animals on his lead come along
        List<org.bukkit.entity.Mob> hunters = entityTravel == null || (!(entrance.publicAccess() && destination.publicAccess()) && !PortalSwitches.on(getConfig(), "entity-travel.private-hunters")) ? List.of() : entityTravel.hunters(player);
        List<org.bukkit.entity.LivingEntity> leashed = entityTravel == null ? List.of() : entityTravel.leashed(player);
        Point3 push = momentum;
        return regions().teleport(player, location, moved -> {
            if (!moved) {
                say(player, "cancelled");
                return;
            }
            EntityTravel along = entityTravel;
            if (along != null) along.chase(hunters, player, entrance, tick);
            GateCompany.bring(regions(), leashed, player, location, id -> { if (along != null) along.arrived(id, tick); });
            arrivals.put(player.getUniqueId(), destination);
            approaches.remove(player.getUniqueId());
            travelled(player);
            player.setVelocity(new Vector(push.x(), push.y(), push.z()));
            player.setFallDistance(0);
            runEntryCommands(player, entrance, destination, location);
            if (styles != null && PortalSwitches.designer(getConfig())) PortalStyles.arrival(location, styles.of(destination.id()), null);
        });
    }
    /**
     * 1.33.0: the destination of one passage. A portal with more destinations (portal menu) picks one of those the
     * player may use and that are open now, at random or in turn; without them, or with the part off, its link.
     */
    private Portal pickDestination(Player player, Portal portal, Portal link) {
        if (extras == null || !PortalSwitches.on(getConfig(), PortalSwitches.MORE_DESTINATIONS) || extras.of(portal.id()).destinations().isEmpty()) return link;
        String chosen = extras.pick(portal.id(), link.id(), id -> {
            Portal d = portals.get(id);
            return d != null && allowed(player, d) && routeOpenNow(portal, d) && hoursOpen(d) && reachable(d);
        });
        Portal picked = chosen == null ? null : portals.get(chosen);
        return picked == null ? link : picked;
    }

    /**
     * The view of a portal shows its link. With more destinations (1.33.0) the player is told in the action bar, when the
     * view opens and every three seconds while it stays open, that the passage picks one of them at random or in turn.
     */
    private void moreDestinationsHint(Player player, Portal portal, boolean opened, long tick) {
        if (!opened && tick % 60 != 0) return;
        if (extras == null || !PortalSwitches.on(getConfig(), PortalSwitches.MORE_DESTINATIONS)) return;
        PortalExtras.Extra extra = extras.of(portal.id());
        if (extra.destinations().isEmpty()) return;
        actionBar(player, "extras.view-hint", plain(player, modeKey(extra.mode())), extra.destinations().size() + 1, target(portal).id());
    }

    /** Language key of how a portal with more destinations picks one. */
    static String modeKey(PortalExtras.Mode mode) {
        return mode == PortalExtras.Mode.ROTATE ? "extras.mode-rotate" : "extras.mode-random";
    }

    /** The link of {@code entrance}, or (1.33.0, with the part on) one of its extra destinations. */
    private boolean leadsTo(Portal entrance, Portal destination) {
        if (destination == null) return false;
        if (Objects.equals(entrance.target(), destination.id())) return true;
        return extras != null && PortalSwitches.on(getConfig(), PortalSwitches.MORE_DESTINATIONS)
                && extras.leadsTo(entrance.id(), entrance.target(), destination.id());
    }

    PortalExtras extras() { return extras; }

    /**
     * 1.33.0, for the console and scripts (players use the portal menu; hidden from help and tab completion):
     * {@code /vportal extras NAME [dest add|remove PORTAL | mode random|rotate | cmd add console|player LINE | cmd remove N | cmd clear]}.
     */
    void extrasCommand(org.bukkit.command.CommandSender sender, String name, String change) {
        Portal portal = name == null ? null : portals.get(name.toLowerCase(Locale.ROOT));
        if (portal == null || extras == null) { lang.send(sender, "extras.cli-usage"); return; }
        PortalExtras.Extra e = extras.of(portal.id());
        if (change == null || change.isBlank()) {
            sender.sendMessage(portal.id() + " -> " + Objects.toString(portal.target(), "-") + " + " + e.destinations() + " (" + e.mode().name().toLowerCase(Locale.ROOT) + ")");
            for (int i = 0; i < e.commands().size(); i++) sender.sendMessage((i + 1) + ". " + e.commands().get(i).stored());
            return;
        }
        String[] w = change.strip().split("\\s+", 3);
        List<String> destinations = new ArrayList<>(e.destinations());
        List<PortalExtras.Command> commands = new ArrayList<>(e.commands());
        PortalExtras.Mode mode = e.mode();
        try {
            switch (w[0].toLowerCase(Locale.ROOT)) {
                case "dest" -> {
                    String id = w.length > 2 ? w[2].toLowerCase(Locale.ROOT) : "";
                    if (w.length < 3 || !portals.containsKey(id) || id.equals(portal.id())) throw new IllegalArgumentException();
                    if (w[1].equalsIgnoreCase("add") && !destinations.contains(id) && destinations.size() < PortalExtras.MAX_DESTINATIONS) destinations.add(id);
                    else if (w[1].equalsIgnoreCase("remove")) destinations.remove(id);
                    else throw new IllegalArgumentException();
                }
                case "mode" -> mode = w.length > 1 && w[1].equalsIgnoreCase("rotate") ? PortalExtras.Mode.ROTATE : PortalExtras.Mode.RANDOM;
                case "cmd" -> {
                    if (w.length >= 2 && w[1].equalsIgnoreCase("clear")) commands.clear();
                    else if (w.length == 3 && w[1].equalsIgnoreCase("remove")) commands.remove(Integer.parseInt(w[2].strip()) - 1);
                    else if (w.length == 3 && w[1].equalsIgnoreCase("add") && commands.size() < PortalExtras.MAX_COMMANDS) {
                        String[] kind = w[2].split("\\s+", 2);
                        if (kind.length < 2 || !(kind[0].equalsIgnoreCase("console") || kind[0].equalsIgnoreCase("player"))) throw new IllegalArgumentException();
                        commands.add(new PortalExtras.Command(kind[0].equalsIgnoreCase("console"), kind[1]));
                    } else throw new IllegalArgumentException();
                }
                default -> throw new IllegalArgumentException();
            }
            extras.set(portal.id(), new PortalExtras.Extra(destinations, mode, commands));
            lang.send(sender, "extras.cli-done", "name", portal.id());
        } catch (IllegalArgumentException | IndexOutOfBoundsException wrong) {
            lang.send(sender, "extras.cli-usage");
        } catch (java.io.IOException failure) {
            say(sender, "failed");
            getLogger().warning("Cannot save portal-extras.yml: " + failure);
        }
    }

    /**
     * 1.33.0: the commands of the entrance run once the player has arrived: "console:" lines as the server console,
     * "player:" lines as the player with his own permissions. Only holders of vystormportals.commands can set them.
     */
    void runEntryCommands(Player player, Portal entrance, Portal destination, Location at) {
        if (extras == null || !PortalSwitches.on(getConfig(), PortalSwitches.ENTRY_COMMANDS)) return;
        List<PortalExtras.Command> commands = extras.of(entrance.id()).commands();
        if (commands.isEmpty()) return;
        Map<String, String> values = new LinkedHashMap<>();
        values.put("player", player.getName());
        values.put("uuid", player.getUniqueId().toString());
        values.put("portal", entrance.id());
        values.put("destination", destination.id());
        values.put("world", at.getWorld() == null ? "" : at.getWorld().getName());
        values.put("x", Integer.toString(at.getBlockX()));
        values.put("y", Integer.toString(at.getBlockY()));
        values.put("z", Integer.toString(at.getBlockZ()));
        for (PortalExtras.Command command : commands) {
            String line = PortalExtras.fill(command.line(), values);
            // Folia (2026-12): console lines on the global thread, player lines on his (Paper: at once, as before)
            try {
                (command.console() ? regions().console(line) : regions().command(player, line)).whenComplete((ok, failure) -> {
                    if (failure != null) getLogger().warning("Portal " + entrance.id() + ": command '" + line + "' failed: " + failure);
                });
            } catch (RuntimeException failure) {
                getLogger().warning("Portal " + entrance.id() + ": command '" + line + "' failed: " + failure);
            }
        }
    }

    boolean ridersOn() {
        return PortalSwitches.on(getConfig(), "entity-travel.enabled") && PortalSwitches.on(getConfig(), RIDERS);
    }

    static final String RIDERS = "entity-travel.riders";

    /**
     * 1.33.0 (Multiverse-Portals #267/#611): the vehicle the player rides goes through the portal with all its riders.
     * Every player on it must be allowed through both portals; mobs on it come along. False (nothing happens) when a
     * rider may not travel, the route is closed or there is no safe room for the vehicle on the other side.
     */
    private boolean rideThrough(Player player, Portal entrance, Portal destination, Location from) {
        org.bukkit.entity.Entity vehicle = player.getVehicle();
        if (vehicle == null || vehicle.getVehicle() != null || GateCompany.leashed(vehicle)) return false;
        List<Player> riders = new ArrayList<>();
        for (org.bukkit.entity.Entity passenger : vehicle.getPassengers()) {
            if (!passenger.getPassengers().isEmpty()) return false;
            if (passenger instanceof Player rider) riders.add(rider);
        }
        if (!active(entrance) || !routeOpenNow(entrance, destination) || !hoursOpen(entrance) || !hoursOpen(destination)) return false;
        for (Player rider : riders) if (!mayDepart(rider, entrance, false) || !allowed(rider, entrance) || !allowed(rider, destination)) return false;
        World world = getServer().getWorld(destination.frame().world());
        if (world == null) return false;
        double height = vehicle.getHeight() + player.getHeight();
        float yaw = vehicle.getLocation().getYaw();
        Point3 start = point(from);
        // Folia (2026-12): the destination is read on its region's thread, the vehicle travels from its own
        return regions().via(place(world, destination), vehicle,
                () -> !reachable(destination) ? null : PortalShapes.exits(entrance, destination, start, yaw, height,
                        (p, h) -> safe(new Location(world, p.x(), p.y(), p.z()), h)),
                exits -> exits != null && rideThrough(player, vehicle, riders, entrance, destination, from, world, exits));
    }

    /** The second half of {@link #rideThrough(Player, Portal, Portal, Location)}, on the vehicle's thread. */
    private boolean rideThrough(Player player, org.bukkit.entity.Entity vehicle, List<Player> riders, Portal entrance, Portal destination, Location from,
            World world, List<PortalShapes.Exit> exits) {
        if (exits.isEmpty()) {
            if (firstApproach(player, entrance, "unsafe", from)) say(player, "unsafe");
            return true;
        }
        PortalShapes.Exit exit = exits.getFirst();
        Location location = new Location(world, exit.position().x(), exit.position().y(), exit.position().z(), exit.yaw(), vehicle.getLocation().getPitch());
        Vector velocity = vehicle.getVelocity();
        Point3 momentum = exit.keepsMomentum() ? exit.entry().directionTo(exit.exit(), new Point3(velocity.getX(), velocity.getY(), velocity.getZ())) : new Point3(0, 0, 0);
        for (Player rider : riders) stopView(rider.getUniqueId());
        if (!core.compat().passengers().teleportRetainingPassengers(vehicle, location)) {
            say(player, "cancelled");
            return true;
        }
        vehicle.setVelocity(new Vector(momentum.x(), momentum.y(), momentum.z()));
        vehicle.setFallDistance(0);
        if (entityTravel != null) entityTravel.arrived(vehicle.getUniqueId(), tick);
        for (Player rider : riders) {
            arrivals.put(rider.getUniqueId(), destination);
            approaches.remove(rider.getUniqueId());
            travelled(rider);
            rider.setFallDistance(0);
            runEntryCommands(rider, entrance, destination, location);
        }
        if (styles != null && PortalSwitches.designer(getConfig())) PortalStyles.arrival(location, styles.of(destination.id()), null);
        return true;
    }

    static ViewFrame reverse(ViewFrame f) {
        return new ViewFrame(f.world(), f.origin(), f.quarterTurns() + 2, f.halfWidth(), f.height());
    }
    static ViewFrame oriented(ViewFrame f, Point3 eye) {
        return f.local(eye).z() < 0 ? reverse(f) : f;
    }
    boolean safe(Location location, double height) {
        World w = location.getWorld();
        if (!w.getWorldBorder().isInside(location) || location.getY() < w.getMinHeight() + 1 || location.getY() + height >= w.getMaxHeight()) return false;
        int minX = (int)Math.floor(location.getX() - .3), maxX = (int)Math.floor(location.getX() + .3);
        int minZ = (int)Math.floor(location.getZ() - .3), maxZ = (int)Math.floor(location.getZ() + .3);
        int minY = location.getBlockY(), maxY = (int)Math.floor(location.getY() + height);
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            if (!w.isChunkLoaded(x>>4, z>>4)) return false;
            Material floor = w.getBlockAt(x, minY - 1, z).getType();
            if (!floor.isSolid() || floor == Material.MAGMA_BLOCK || floor == Material.CAMPFIRE || floor == Material.SOUL_CAMPFIRE || floor == Material.CACTUS) return false;
            for (int y = minY; y <= maxY; y++) {
                var block = w.getBlockAt(x, y, z);
                if (!block.isPassable() || block.isLiquid() || block.getType() == Material.FIRE || block.getType() == Material.SOUL_FIRE) return false;
            }
        }
        return true;
    }
    /**
     * Precise arrival (1.28.0) at a stored point of spawn, first spawn, homes and warps: the exact point when it is safe
     * (PreciseArrival), else the first safe point up to three blocks straight above it (the caller says so with
     * "gate.moved"), else null. Loads the chunk of the point first; yaw and pitch stay as stored.
     */
    TravelGates.Msg standingRoom(TravelPoints.Point point, double height) {
        World world = getServer().getWorld(point.world());
        if (world == null) return new TravelGates.Msg(false, "unavailable");
        Location at = new Location(world, point.x(), point.y(), point.z());
        Location arrival = settle(at, height);
        return arrival != null && arrival.getY() == point.y() ? null : new TravelGates.Msg(false, "gate.unsafe-save");
    }

    Location settle(Location exact, double height) {
        World world = exact.getWorld();
        if (world == null || !world.getWorldBorder().isInside(exact) || exact.getY() < world.getMinHeight() + 1 || exact.getY() + height >= world.getMaxHeight()) return null;
        world.getChunkAt(exact.getBlockX() >> 4, exact.getBlockZ() >> 4);
        double y = PreciseArrival.settle(exact.getX(), exact.getY(), exact.getZ(), height, arrivalProbe(world));
        if (Double.isNaN(y)) return null;
        Location at = exact.clone();
        at.setY(y);
        return at;
    }

    static PreciseArrival.Probe arrivalProbe(World world) {
        return (x, y, z) -> {
            if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return PreciseArrival.Cell.UNLOADED;
            org.bukkit.block.Block b = world.getBlockAt(x, y, z);
            Material type = b.getType();
            boolean inside = type == Material.FIRE || type == Material.SOUL_FIRE || type == Material.POWDER_SNOW || type == Material.SWEET_BERRY_BUSH;
            boolean floor = type == Material.MAGMA_BLOCK || type == Material.CAMPFIRE || type == Material.SOUL_CAMPFIRE || type == Material.CACTUS;
            double top = -1;
            if (!b.isPassable()) for (org.bukkit.util.BoundingBox box : b.getCollisionShape().getBoundingBoxes()) top = Math.max(top, box.getMaxY());
            return new PreciseArrival.Cell(true, b.isLiquid(), inside, floor, top);
        };
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        if (gates != null) gates.close(event.getPlayer().getUniqueId(), true);
        cleanup(event.getPlayer());
        if (travel != null) travel.forget(event.getPlayer());
        if (panelMenus != null) panelMenus.forget(event.getPlayer().getUniqueId());
    }
    @EventHandler public void world(PlayerChangedWorldEvent event) {
        cleanup(event.getPlayer());
    }
    @EventHandler public void respawn(PlayerRespawnEvent event) {
        cleanup(event.getPlayer());
    }
    /** spawn.on-respawn (1.28.0, off by default): a player without a bed or anchor respawns at the spawn of /setspawn. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void respawnAtSpawn(PlayerRespawnEvent event) {
        if (gates == null) return;
        Location to = gates.respawnSpawn(event.getRespawnLocation().getWorld(), event.isBedSpawn() || event.isAnchorSpawn());
        if (to == null) return;
        Location exact = to.clone();
        if (Float.isNaN(exact.getYaw())) exact.setYaw(event.getRespawnLocation().getYaw());
        if (Float.isNaN(exact.getPitch())) exact.setPitch(event.getRespawnLocation().getPitch());
        // Folia (2026-12): the respawn place must be chosen now, and a spawn in another region cannot be checked from here
        if (!Regions.owns(exact)) {
            TaskGroup.unsupported(owner, TaskGroup.ServerFeature.MAIN_THREAD, "spawn.on-respawn to a spawn in another region");
            return;
        }
        Location at = settle(exact, event.getPlayer().getHeight());
        if (at == null) { getLogger().warning("spawn.on-respawn: the spawn is not safe, " + event.getPlayer().getName() + " respawns where Minecraft chose"); return; }
        event.setRespawnLocation(at);   // a plugin respawn location is used as it is: no vanilla spawn radius
    }
    /** spawn.on-first-join and spawn.on-join (1.28.0, off by default): one tick after the join, without gate or energy. */
    @EventHandler public void joinAtSpawn(PlayerJoinEvent event) {
        if (gates == null) return;
        Player player = event.getPlayer();
        Location to = gates.joinSpawn(player, !player.hasPlayedBefore());
        if (to == null) return;
        // Folia (2026-12): on the player's next tick; the spawn is read on its region's thread
        regions().nextFor(player, () -> {
            if (!player.isOnline()) return;
            Location exact = to.clone();
            if (Float.isNaN(exact.getYaw())) exact.setYaw(player.getLocation().getYaw());
            if (Float.isNaN(exact.getPitch())) exact.setPitch(player.getLocation().getPitch());
            double height = player.getHeight();
            regions().via(exact, player, () -> settle(exact, height), at -> {
                if (at == null) { say(player, "unsafe"); return false; }
                if (at.getY() != exact.getY()) say(player, "gate.moved", (int) Math.round(at.getY() - exact.getY()));
                return regions().teleport(player, at, moved -> { });
            });
        });
    }
    /**
     * Clicks and teleports go through Core's stages, so Core decides when they run among all Vystorm plugins.
     * A click on a block that is only shown to the player is denied in PROTECT, like breaking and placing there.
     * A teleport is read in OBSERVE: only one that really happens (no plugin cancelled it) closes the player's views,
     * releases the gate and drops the pending passage; the handler never changes the teleport. It is registered
     * before the itineraries' handler, as before.
     */
    void handleSharedEvents(EventStages stages) {
        stages.handle(owner, PlayerInteractEvent.class, EventStage.PROTECT, this::interact);
        stages.handle(owner, PlayerInteractEvent.class, EventStage.ACT, this::light);   // 1.28.0 flat obsidian frames
        stages.handle(owner, PlayerTeleportEvent.class, EventStage.OBSERVE, this::teleport);
    }
    /** Stage OBSERVE, registered in {@link #handleSharedEvents}. */
    public void teleport(PlayerTeleportEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        AdmissionCorrection correction = corrections.remove(id);
        // Paper translates our move-event setTo(from) into a PLUGIN teleport. It must
        // not cancel the passage that requested that exact, one-shot correction.
        if (correction != null && correction.matches(event)) return;
        stopView(id);
        if (endViews != null) endViews.close(id);
        if (gatewayViews != null) gatewayViews.close(id);
        if (netherViews != null) netherViews.close(id);
        if (gates != null) gates.release(id);
        pending.remove(id);
    }
    private void cleanup(Player p) {
        if (gates != null) gates.release(p.getUniqueId());
        stopView(p.getUniqueId());
        if (endViews != null) endViews.close(p.getUniqueId());
        if (gatewayViews != null) gatewayViews.close(p.getUniqueId());
        if (netherViews != null) netherViews.close(p.getUniqueId());
        pending.remove(p.getUniqueId());
        corrections.remove(p.getUniqueId());
        cooldown.remove(p.getUniqueId());
        approaches.remove(p.getUniqueId());
        projections.remove(p.getUniqueId());
        arrivals.remove(p.getUniqueId());
        hourStates.remove(p.getUniqueId());
    }
    // Illusions must never let a player accidentally interact with the real blocks behind them.
    /** Stage PROTECT, registered in {@link #handleSharedEvents}; a click Bukkit already denies for the block is skipped, as before. */
    public void interact(PlayerInteractEvent e) {
        if (e.getClickedBlock() != null && illusion(e.getPlayer(), e.getClickedBlock())) e.setCancelled(true);
    }
    /**
     * Block break and place go through Core's stages, so Core decides when they run among all Vystorm plugins. Both
     * only deny (PROTECT): no feature of another plugin acts on a block that is merely shown to the player.
     */
    void handleBlockEvents(EventStages stages) {
        stages.handle(owner, BlockBreakEvent.class, EventStage.PROTECT, this::breaking);
        stages.handle(owner, BlockPlaceEvent.class, EventStage.PROTECT, this::placing);
        stages.handle(owner, BlockBreakEvent.class, EventStage.OBSERVE, event -> frameChanged(event.getBlock()));
        stages.handle(owner, BlockPlaceEvent.class, EventStage.OBSERVE, event -> frameChanged(event.getBlock()));
    }
    private void frameChanged(org.bukkit.block.Block block) {
        for (Portal portal : portals.values()) {
            if (!portal.flat() || !portal.frame().world().equals(block.getWorld().getUID())) continue;
            var hole = FlatPortals.Hole.of(portal.frame());
            if (block.getY() != hole.y() || block.getX() < hole.minX() - 1 || block.getX() > hole.minX() + hole.width()
                    || block.getZ() < hole.minZ() - 1 || block.getZ() > hole.minZ() + hole.depth()) continue;
            holes.remove(portal.id());
            if (tasks != null) regions().laterAt(block.getLocation(), 1, () -> {
                holes.remove(portal.id());
                Portal current = portals.get(portal.id());
                if (current != null && current.flat() && !active(current)) shown.surface(current,false);
            });
        }
    }
    /** Stage PROTECT, registered in {@link #handleBlockEvents}. */
    public void breaking(BlockBreakEvent e) {
        if (illusion(e.getPlayer(), e.getBlock())) e.setCancelled(true);
    }
    /** Stage PROTECT, registered in {@link #handleBlockEvents}. */
    public void placing(BlockPlaceEvent e) {
        if (illusion(e.getPlayer(), e.getBlock())) e.setCancelled(true);
    }
    private boolean illusion(Player player, org.bukkit.block.Block block) {
        ActiveView view = views.get(player.getUniqueId());
        BlockPosition position = new BlockPosition(block.getX(), block.getY(), block.getZ());
        boolean covered = (view != null && view.view.covers(position)) || (endViews != null && endViews.covers(player.getUniqueId(), position))
                || (gatewayViews != null && gatewayViews.covers(player.getUniqueId(), position))
                || (netherViews != null && netherViews.covers(player.getUniqueId(), position))
                || (gates != null && gates.covers(player.getUniqueId(), position));
        if (covered && lang != null && !projections.containsKey(player.getUniqueId())) {
            projections.put(player.getUniqueId(), new Approach("", "", player.getLocation().clone()));
            actionBar(player, "view-hint");
        }
        return covered;
    }
    private synchronized void commit(Map<String, Portal> next) throws Exception {   // Folia: players in two regions may edit at once
        if (store == null) throw new java.io.IOException("Repair portals.yml and restart before editing portals");
        Set<String> changed = new HashSet<>(portals.keySet());
        changed.addAll(next.keySet());
        changed.removeIf(id -> Objects.equals(portals.get(id), next.get(id)));
        store.save(next);
        portals = Collections.unmodifiableMap(new TreeMap<>(next));
        if (portals.values().stream().noneMatch(p -> !changed.contains(p.id()) && p.target() != null && !changed.contains(p.target()))) {
            pending.clear();
            corrections.clear();
        } else pending.entrySet().removeIf(entry -> {
            Passage pass = entry.getValue();
            if (!changed.contains(pass.portal()) && !changed.contains(pass.target())) return false;
            corrections.remove(entry.getKey());
            return true;
        });
        if (styles != null) styles.retain(portals.keySet());
        if (hours != null) hours.retain(portals.keySet());
        if (unlit != null) unlit.retain(portals.keySet());
        if (extras != null) extras.retain(portals.keySet());
        approaches.values().removeIf(a -> changed.contains(a.portal()) || next.containsKey(a.portal()) && changed.contains(next.get(a.portal()).target()));
        changed.forEach(holes::remove);
        changed.forEach(id -> failures.remove("Manual preview " + id));
        if (shown != null) shown.retainSurfaces(portals.keySet());
        for (UUID id : List.copyOf(views.keySet())) {
            String source = views.get(id).portal();
            if (changed.contains(source) || portals.containsKey(source) && changed.contains(portals.get(source).target())) stopView(id);
        }
    }
    private Portal editable(Player p, String id) {
        Portal portal = portals.get(id.toLowerCase(Locale.ROOT));
        if (portal == null) throw new PortalInputException("unknown-portal", "Unknown portal: " + id, id);
        if (!canEdit(p, portal)) throw new PortalInputException("not-owner", "Not your portal");
        return portal;
    }
    /** Runs a /vportal action (English ids, e.g. {@code "link", "a", "b"}) as the player, with all checks and messages of the command. */
    void run(Player player, String... args) {
        execute(player, args);
    }
    void confirm(Player player, String title, String message, Runnable yes, Runnable cancel) {
        core.dialogs().confirm(owner, player, lang.plain(player,title), message, yes, cancel, Player::isOnline);
    }
    private boolean execute(Player player, String[] args) {
        return execute(player,args,null);
    }
    private boolean execute(Player player, String[] args, Map<String,Portal> approved) {
        CommandSender sender = player;
        if (args.length == 0 && menu != null && PortalSwitches.menu(getConfig()) && player.hasPermission("vystormportals.menu") && player.hasPermission("vystormportals.use")) {
            openMenu(player);
            return true;
        }
        String action = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        String off = switchOf(action);
        if (off != null) {
            say(sender, PortalSwitches.OFF);
            return true;
        }
        try {
            if (action.equals("nearby")) {
                if (args.length != 1) {
                    say(sender, "usage");
                    return true;
                }
                List<Portal> nearby = nearby(player);
                if (nearby.isEmpty()) say(sender, "nearby-empty");
                else {
                    say(sender, "nearby-title");
                    Point3 position = new Point3(player.getLocation().getX(), player.getLocation().getY(), player.getLocation().getZ());
                    for (Portal p : nearby) say(sender, "nearby-entry", p.id(), (long)Math.ceil(Math.sqrt(p.frame().origin().distanceSquared(position))), Objects.toString(p.target(), "-"));
                }
                return true;
            }
            if (action.equals("list")) {
                say(sender, "list", portals.values().stream().filter(p -> allowed(player, p)).map(p -> p.id() + " -> " + Objects.toString(p.target(), "-")).toList());
                return true;
            }
            if (action.equals("info")) {
                if (args.length != 2) {
                    say(sender, "usage");
                    return true;
                }
                Portal p = portals.get(args[1].toLowerCase(Locale.ROOT));
                if (p == null || !allowed(player, p)) throw new PortalInputException("unknown-portal", "Unknown portal: " + args[1], args[1]);
                World world = getServer().getWorld(p.frame().world());
                Object[] details = info(p, world == null ? p.frame().world().toString() : world.getName(), getServer().getOfflinePlayer(p.owner()).getName());
                Portal linked = target(p);
                if (linked != null && !allowed(player,linked)) details[6] = "-";
                if (lang != null) details[4] = lang.plain(player, p.publicAccess() ? "menu.public" : "menu.private");
                say(sender, "info", details);
                Portal partner = target(p);
                if (partner == null || !allowed(player, partner)) say(sender,"route-unavailable",p.id());
                else if (routeOpen(p, partner)) say(sender,"status-open",p.id());
                else {
                    Portal blocking = maintenanceOn() && p.paused() || !hoursOpen(p) ? p : partner;
                    if (maintenanceOn() && blocking.paused()) say(sender,"status-paused",blocking.id());
                    else if (lang != null) lang.send(player,"hours.closed","name",blocking.id(),"time",nextOpening(blocking));
                }
                return true;
            }
            if (action.equals("menu")) {
                if (args.length != 1) {
                    say(sender, "usage");
                    return true;
                }
                if (menu != null && getConfig().getBoolean("menu.enabled", true) && !PortalSwitches.manual(getConfig())) {
                    needs(sender, PortalSwitches.MANUAL);
                    return true;
                }
                if (menu == null || !PortalSwitches.menu(getConfig())) {
                    say(sender, PortalSwitches.OFF);
                    return true;
                }
                if (!player.hasPermission("vystormportals.menu") || !player.hasPermission("vystormportals.use")) {
                    say(sender, "denied");
                    return true;
                }
                openMenu(player);
                return true;
            }
            if (!player.hasPermission("vystormportals.create") && !player.hasPermission("vystormportals.admin")
                    && !(player.hasPermission("vystormportals.flat") && Set.of("link","unlink","delete","access","trust","untrust","rename","pause","resume","warmup").contains(action))) {
                say(sender, "denied");
                return true;
            }
            Map<String, Portal> next = new TreeMap<>(portals);
            switch (action) {
                case "create" -> {
                    if (args.length < 2 || args.length > 4) {
                        say(sender, "usage");
                        break;
                    }
                    String id = args[1].toLowerCase(Locale.ROOT);
                    if (next.containsKey(id)) throw new PortalInputException("name-exists", "Name already exists");
                    // 1.28.0: looking down at the bottom of a closed hole (or up into one) makes a flat portal of that hole
                    FlatPortals.Hole hole = PortalSwitches.flat(getConfig()) ? lookedAtHole(player) : null;
                    if (hole != null) {
                        if (!mayCreate(player, hole.frame(player.getWorld().getUID()))) break;
                        Portal flat = flatPortal(id, player, hole);
                        next.put(id, flat);
                        commit(next);
                        say(sender, "flat-created", id, hole.width() + "x" + hole.depth());
                        core.particle().visuals().particles(player, Particle.END_ROD, FlatPortals.outline(hole, 12), null);
                        break;
                    }
                    int width = args.length > 2 ? number(args[2], "width") : 3, height = args.length > 3 ? number(args[3], "height") : 3;
                    if (width < 2 || width > 8 || height < 2 || height > 8) throw new PortalInputException("dimensions", "Dimensions must be 2..8");
                    int facing = Math.floorMod(Math.round(player.getLocation().getYaw() / 90f) + 2, 4);
                    Location at = player.getLocation();
                    ViewFrame frame = new ViewFrame(player.getWorld().getUID(), PortalShapes.uprightOrigin(at.getBlockX(), at.getBlockY(), at.getBlockZ(), facing, width), facing, width / 2.0, height);
                    if (!mayCreate(player, frame)) break;
                    for (double x = -frame.halfWidth() + .5; x < frame.halfWidth(); x++) for (int y = 0; y < height; y++) {
                        BlockPosition p = BlockPosition.containing(frame.global(new Point3(x, y + .5, 0)));
                        if (!player.getWorld().isChunkLoaded(p.x()>>4, p.z()>>4) || !player.getWorld().getBlockAt(p.x(), p.y(), p.z()).isPassable()) throw new PortalInputException("aperture", "Aperture must be clear and loaded");
                    }
                    next.put(id, new Portal(id, player.getUniqueId(), frame, null, true, 0));
                    commit(next);
                    say(sender, "created", id);
                    core.particle().visuals().particles(player, Particle.END_ROD, core.particle().paths().outline(frame, 12), null);
                }
                case "door" -> {
                    if (args.length > 2) {
                        say(sender, "usage");
                        break;
                    }
                    org.bukkit.block.Block looked = player.getTargetBlockExact(5);
                    ViewFrame frame = looked == null ? null : DoorPortals.frame(player.getWorld().getUID(), looked.getX(), looked.getY(), looked.getZ(), doorProbe(player.getWorld()));
                    if (frame == null) throw new PortalInputException("door-none", "Look at a door");
                    String partner = partner(player, true);
                    if (!mayCreate(player, frame) || partner != null && !mayCreate(player, portals.get(partner).frame())) break;
                    if (!mayBuild(player, looked)) throw new PortalInputException("protected", "You may not build here");
                    for (Portal other : next.values())
                        if (other.shape() == Portal.Shape.DOOR && other.frame().world().equals(frame.world()) && other.frame().origin().distanceSquared(frame.origin()) < .25) {
                            // T-325: a door portal whose door was broken is lit again by marking the new door
                            if (unlit != null && unlit.out(other.id()) && canEdit(player, other)) {
                                if (!other.frame().equals(frame)) {
                                    next.put(other.id(), new Portal(other.id(), other.owner(), frame, other.target(), other.publicAccess(), other.warmupTicks(), other.trusted(), other.paused(), Portal.Shape.DOOR));
                                    commit(next);
                                }
                                unlit.put(other.id(), false);
                                say(sender, "door-created", other.id());
                                return true;
                            }
                            throw new PortalInputException("door-taken", "That door is already portal " + other.id(), other.id());
                        }
                    String id = args.length == 2 ? args[1].toLowerCase(Locale.ROOT) : freeName(next, "door-");
                    if (next.containsKey(id)) throw new PortalInputException("name-exists", "Name already exists");
                    next.put(id, new Portal(id, player.getUniqueId(), frame, null, true, 0, Set.of(), false, Portal.Shape.DOOR));
                    if (partner != null) next = linked(next, id, partner);
                    commit(next);
                    rememberPair(player, id, partner);
                    if (partner != null) say(sender, "door-linked", id, partner);
                    else say(sender, "door-created", id);
                }
                case "link" -> {
                    if (args.length != 3) {
                        say(sender, "usage");
                        break;
                    }
                    Portal a = editable(player, args[1]), b = editable(player, args[2]);
                    if (!mayCreate(player, a.frame()) || !mayCreate(player, b.frame())) break;
                    Map<String,Portal> linked = linked(next,a.id(),b.id());
                    List<String> displaced = next.values().stream().filter(p -> p.target()!=null && !Objects.equals(p.target(),linked.get(p.id()).target())).map(Portal::id).toList();
                    if ((!displaced.isEmpty() || approved!=null) && approved != portals) {
                        var snapshot = portals;
                        confirm(player,"menu.link",lang.plain(player,"panel.link-confirm","name",a.id(),"target",b.id())+"\n"+String.join(", ",displaced),
                                () -> execute(player,args,snapshot), () -> {});
                        break;
                    }
                    commit(linked);
                    say(sender, "linked", a.id(), b.id());
                }
                case "unlink" -> {
                    if (args.length != 2) {
                        say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    if (next.equals(unlinked(next, p.id()))) throw new PortalInputException("not-linked", "Portal " + p.id() + " is not linked", p.id());
                    commit(unlinked(next, p.id()));
                    say(sender, "unlinked", p.id());
                }
                case "delete" -> {
                    if (args.length != 2) {
                        say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    if (approved != portals) {
                        var snapshot = portals;
                        List<String> affected = next.values().stream().filter(other -> p.id().equals(other.target())).map(Portal::id).toList();
                        confirm(player,"menu.delete",lang.plain(player,"panel.delete-confirm","name",p.id())+"\n"+String.join(", ",affected),
                                () -> execute(player,args,snapshot), () -> {});
                        break;
                    }
                    next.remove(p.id());
                    next.replaceAll((id, value) -> Objects.equals(value.target(), p.id()) ? value.link(null) : value);
                    commit(next);
                    say(sender, "deleted", p.id());
                }
                case "access" -> {
                    if (args.length != 3 || !(args[2].equalsIgnoreCase("public") || args[2].equalsIgnoreCase("private"))) {
                        say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    next.put(p.id(), p.access(args[2].equalsIgnoreCase("public")));
                    commit(next);
                    say(sender, "updated", p.id());
                }
                case "warmup" -> {
                    if (args.length != 3) {
                        say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    next.put(p.id(), p.warmup(number(args[2], "warmup")));
                    commit(next);
                    say(sender, "updated", p.id());
                }
                case "pause", "resume" -> {
                    if (args.length != 2) {
                        say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    next.put(p.id(), p.pause(action.equals("pause")));
                    commit(next);
                    say(sender, action.equals("pause") ? "status-paused" : "status-open", p.id());
                }
                case "rename" -> {
                    if (args.length != 3) {
                        say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    String newId = args[2].toLowerCase(Locale.ROOT);
                    Map<String,Portal> updated = renamed(next, p.id(), newId);
                    if (tripStoreFailed)
                        throw new java.io.IOException("Repair trips.yml before renaming a portal");
                    Map<String,PortalTrip> before = Map.of();
                    try {
                        if (hours != null && hours.of(p.id()).isPresent()) hours.set(newId, hours.of(p.id()).get());
                        if (styles != null && !styles.of(p.id()).plain()) styles.set(newId, styles.of(p.id()));
                        if (trips != null) before = trips.renameStop(p.id(),newId);
                        if (extras != null) extras.rename(p.id(), newId);
                        commit(updated);
                    } catch (Exception failure) {
                        if (trips != null) trips.restoreStops(before);
                        if (hours != null) hours.retain(portals.keySet());
                        if (styles != null) styles.retain(portals.keySet());
                        throw failure;
                    }
                    say(sender, "renamed", p.id(), newId);
                }
                case "trust", "untrust" -> {
                    if (!trust.enabled()) {
                        say(sender, PortalSwitches.OFF);
                        break;
                    }
                    if (args.length == 2 && action.equals("trust")) {
                        Portal p = editable(player, args[1]);
                        say(sender, "trusted-list", p.id(), p.trusted().isEmpty() ? "-" : String.join(", ", p.trusted().stream().map(this::playerName).toList()));
                        break;
                    }
                    if (args.length != 3) {
                        say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    OfflinePlayer who = findPlayer(args[2], p);
                    boolean add = action.equals("trust");
                    commit(trusted(next, p.id(), who.getUniqueId(), add, trust.maxPerPortal()));
                    String name = Objects.requireNonNullElse(who.getName(), args[2]);
                    say(sender, add ? "trusted" : "untrusted", p.id(), name);
                    Player online = who.getPlayer();
                    if (online != null && !online.equals(player)) say(online, add ? "trusted-notify" : "untrusted-notify", player.getName(), p.id());
                }
                default -> say(sender, "usage");
            }
        } catch (IllegalArgumentException error) {
            say(sender, "invalid", error instanceof PortalInputException input ? input.translated(lang, sender) : error.getMessage());
        } catch (Exception failure) {
            getLogger().severe("Portal update failed; runtime state retained: " + failure);
            say(sender, "failed");
        }
        return true;
    }
    /**
     * The switch a /vportal action needs that is off now, or null (1.24.0). Every action of manual portals needs
     * manual-portals.enabled; pause and resume also need maintenance.enabled. The menu has its own check.
     */
    String switchOf(String action) {
        if (Set.of("list", "nearby", "info", "create", "link", "unlink", "delete", "access", "warmup", "trust", "untrust", "rename", "pause", "resume", "door").contains(action) && !PortalSwitches.manual(getConfig()))
            return PortalSwitches.MANUAL;
        if ((action.equals("pause") || action.equals("resume")) && !PortalSwitches.maintenance(getConfig())) return PortalSwitches.MAINTENANCE;
        if (action.equals("door") && !PortalSwitches.doors(getConfig())) return PortalSwitches.DOORS;
        return null;
    }
    /** Links a and b both ways; former partners of either side lose their now one-way link back. */
    static Map<String, Portal> linked(Map<String, Portal> portals, String a, String b) {
        if (a.equals(b)) throw new PortalInputException("self-link", "A portal cannot target itself");
        Map<String, Portal> next = unlinked(unlinked(portals, a), b);
        next.put(a, next.get(a).link(b));
        next.put(b, next.get(b).link(a));
        return next;
    }
    /** Clears the link of id and every link pointing at it; both portals stay. */
    static Map<String, Portal> unlinked(Map<String, Portal> portals, String id) {
        Map<String, Portal> next = new TreeMap<>(portals);
        next.replaceAll((key, value) -> key.equals(id) || id.equals(value.target()) ? value.link(null) : value);
        return next;
    }
    /** Renames portal id to newId; its partner's link follows, owner, frame, access, warmup and trusted players stay. */
    static Map<String, Portal> renamed(Map<String, Portal> portals, String id, String newId) {
        Portal p = portals.get(id);
        if (p == null) throw new PortalInputException("unknown-portal", "Unknown portal: " + id, id);
        if (!newId.matches("[a-z0-9_-]{1,40}")) throw new PortalInputException("invalid-name", "Invalid portal name: " + newId);
        if (id.equals(newId)) throw new PortalInputException("same-name", "Portal " + id + " already has that name", id);
        if (portals.containsKey(newId)) throw new PortalInputException("name-exists", "Name already exists");
        Map<String, Portal> next = new TreeMap<>(portals);
        next.remove(id);
        next.replaceAll((key, value) -> id.equals(value.target()) ? value.link(newId) : value);
        next.put(newId, p.rename(newId));
        return next;
    }
    /** Adds or removes one trusted player of portal id; rejects the owner, duplicates, unknown entries and a full list. */
    static Map<String, Portal> trusted(Map<String, Portal> portals, String id, UUID player, boolean add, int max) {
        Portal p = portals.get(id);
        if (p == null) throw new PortalInputException("unknown-portal", "Unknown portal: " + id, id);
        if (add) {
            if (p.owner().equals(player)) throw new PortalInputException("owner-access", "The owner can always use " + id, id);
            if (p.trusted().contains(player)) throw new PortalInputException("already-trusted", "Already trusted on " + id, id);
            if (p.trusted().size() >= max) throw new PortalInputException("trust-limit", "At most " + max + " trusted players per portal", max);
        } else if (!p.trusted().contains(player)) throw new PortalInputException("not-trusted", "Not trusted on " + id, id);
        Map<String, Portal> next = new TreeMap<>(portals);
        next.put(id, add ? p.trust(player) : p.untrust(player));
        return next;
    }
    /** Online player, a known offline player, or (for untrust) a trusted entry by its last known name. */
    private OfflinePlayer findPlayer(String name, Portal portal) {
        Player online = getServer().getPlayerExact(name);
        if (online != null) return online;
        for (UUID id : portal.trusted()) {
            OfflinePlayer known = getServer().getOfflinePlayer(id);
            if (name.equals(id.toString()) || name.equalsIgnoreCase(known.getName())) return known;
        }
        OfflinePlayer cached = core.compat().platform().getOfflinePlayerIfCached(name);
        if (cached == null || !cached.hasPlayedBefore()) throw new PortalInputException("unknown-player", "Unknown player: " + name, name);
        return cached;
    }
    String playerName(UUID id) {
        return Objects.requireNonNullElse(getServer().getOfflinePlayer(id).getName(), id.toString());
    }
    /** At most ten accessible manual portals within 256 blocks, without touching chunks. */
    List<Portal> nearby(Player player) {
        Location location = player.getLocation();
        Point3 position = new Point3(location.getX(), location.getY(), location.getZ());
        return portals.values().stream()
                .filter(p -> p.frame().world().equals(location.getWorld().getUID()) && allowed(player, p))
                .filter(p -> p.frame().origin().distanceSquared(position) <= 256d * 256d)
                .sorted(Comparator.comparingDouble((Portal p) -> p.frame().origin().distanceSquared(position)).thenComparing(Portal::id))
                .limit(10).toList();
    }
    /** Placeholder values {0}..{7} of the "info" text. */
    static Object[] info(Portal p, String worldName, String ownerName) {
        Point3 o = p.frame().origin();
        return new Object[]{p.id(), worldName, (int)Math.floor(o.x()) + " " + (int)Math.floor(o.y()) + " " + (int)Math.floor(o.z()),
                Math.round(p.frame().halfWidth() * 2) + "x" + Math.round(p.frame().height()), p.publicAccess() ? "public" : "private",
                p.warmupTicks(), Objects.toString(p.target(), "-"), ownerName == null ? p.owner().toString() : ownerName};
    }
    /** Whole number argument with a readable error instead of the raw Java parser message. */
    static int number(String text, String name) {
        try {
            return Integer.parseInt(text.strip());
        } catch (NumberFormatException invalid) {
            throw new PortalInputException("whole-number", name + " must be a whole number, got \"" + text + "\"", text);
        }
    }
    /** German texts that 1.4.0 and older shipped in config.yml; only texts changed by the admin still override the language files. */
    static final Map<String, String> OLD_DEFAULTS = Map.ofEntries(
            Map.entry("denied", "Dafür fehlt dir die Berechtigung."),
            Map.entry("player-only", "Diesen Befehl im Spiel ausführen."),
            Map.entry("list", "Portale: {0}"),
            Map.entry("created", "Portal {0} angelegt. Mit /vportal link <Name> <Ziel> verbinden."),
            Map.entry("linked", "{0} und {1} sind in beide Richtungen verbunden."),
            Map.entry("deleted", "Portal {0} entfernt."),
            Map.entry("updated", "Portal {0} aktualisiert."),
            Map.entry("invalid", "Ungültige Eingabe: {0}"),
            Map.entry("failed", "Speichern fehlgeschlagen. Bisheriger Stand bleibt erhalten; siehe Serverlog."),
            Map.entry("warming", "Portal öffnet in {0} Sekunden. Zum Abbrechen weggehen."),
            Map.entry("unavailable", "Die Zielwelt ist nicht geladen."),
            Map.entry("unsafe", "Der Ausgang ist nicht geladen oder nicht sicher begehbar."),
            Map.entry("cancelled", "Die Teleportation wurde von einem anderen Plugin abgebrochen."),
            Map.entry("usage", "/vportal create <Name> [Breite Höhe] | link <Name> <Ziel> | delete <Name> | access <Name> public/private | warmup <Name> <Ticks> | list")
    );
    private Vystorm.vystorm_core.lang.Lang lang;
    void say(CommandSender sender, String key, Object... args) {
        String custom = getConfig().getString("messages." + key);
        if (custom != null && !custom.equals(OLD_DEFAULTS.get(key)) || lang == null) {
            String text = custom == null ? key : custom;
            for (int i = 0; i < args.length; i++) text = text.replace("{" + i + "}", String.valueOf(args[i]));
            core.compat().platform().sendMessage(sender, "[VystormPortals] " + text);
            return;
        }
        Object[] pairs = new Object[args.length * 2];
        for (int i = 0; i < args.length; i++) {
            pairs[2 * i] = Integer.toString(i);
            pairs[2 * i + 1] = args[i];
        }
        core.compat().platform().sendMessage(sender, net.kyori.adventure.text.Component.text("[VystormPortals] ", net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY).append(lang.component(sender, key, pairs)));
    }
    /** The text {@link #say} sends, as plain text without the prefix (1.27.0: the status line of the homes and warps screen). */
    String sayText(CommandSender sender, String key, Object... args) {
        String custom = getConfig().getString("messages." + key);
        if (custom != null && !custom.equals(OLD_DEFAULTS.get(key)) || lang == null) {
            String text = custom == null ? key : custom;
            for (int i = 0; i < args.length; i++) text = text.replace("{" + i + "}", String.valueOf(args[i]));
            return text;
        }
        Object[] pairs = new Object[args.length * 2];
        for (int i = 0; i < args.length; i++) {
            pairs[2 * i] = Integer.toString(i);
            pairs[2 * i + 1] = args[i];
        }
        return lang.plain(sender, key, pairs);
    }
    /** "This needs <name> (<path>), which is switched off on this server." for a feature that depends on {@code path} (1.24.1). */
    void needs(CommandSender sender, String path) {
        say(sender, PortalSwitches.NEEDS, plain(sender, PortalSwitches.labelKey(path)), path);
    }
    /** A language text as plain string (key itself without the language system). */
    String plain(CommandSender sender, String key) {
        return lang == null ? key : lang.plain(sender, key);
    }
    /** A language text in the action bar; {0}, {1}… are the arguments. */
    void actionBar(Player player, String key, Object... args) {
        if (lang == null) return;
        Object[] pairs = new Object[args.length * 2];
        for (int i = 0; i < args.length; i++) {
            pairs[2 * i] = Integer.toString(i);
            pairs[2 * i + 1] = args[i];
        }
        core.compat().platform().sendActionBar(player, lang.component(player, key, pairs));
    }
    /** Old tab completion for English ids (e.g. {@code "link", "a", ""}); feeds the argument suggestions of the Core tree. */
    List<String> complete(Player player, String... args) {
        List<String> editableIds = portals.values().stream()
                .filter(p -> canEdit(player, p))
                .map(Portal::id).sorted().toList();
        List<String> visibleIds = portals.values().stream().filter(p -> allowed(player, p)).map(Portal::id).sorted().toList();
        List<String> playerNames = List.of();
        if (args.length == 3 && trust.enabled()) {
            Portal portal = portals.get(args[1].toLowerCase(Locale.ROOT));
            if (args[0].equalsIgnoreCase("trust")) playerNames = getServer().getOnlinePlayers().stream()
                    .filter(p -> portal == null || !(portal.owner().equals(p.getUniqueId()) || portal.trusted().contains(p.getUniqueId())))
                    .map(Player::getName).sorted().toList();
            else if (args[0].equalsIgnoreCase("untrust") && portal != null && editableIds.contains(portal.id()))
                playerNames = portal.trusted().stream().map(this::playerName).sorted().toList();
        }
        return suggestions(args, editableIds, visibleIds, playerNames);
    }
    static List<String> suggestions(String[] args, List<String> editableIds, List<String> visibleIds) {
        return suggestions(args, editableIds, visibleIds, List.of());
    }
    static List<String> suggestions(String[] args, List<String> editableIds, List<String> visibleIds, List<String> playerNames) {
        if (args.length == 0) return List.of();
        String action = args[0].toLowerCase(Locale.ROOT);
        List<String> candidates;
        if (args.length == 1) candidates = List.of("list", "nearby", "menu", "info", "create", "link", "unlink", "delete", "access", "warmup", "trust", "untrust", "rename", "pause", "resume");
        else if (args.length == 2 && action.equals("info")) candidates = visibleIds;
        else if (args.length == 2 && Set.of("link", "unlink", "delete", "access", "warmup", "trust", "untrust", "rename", "pause", "resume").contains(action)) candidates = editableIds;
        else if (args.length == 3 && (action.equals("trust") || action.equals("untrust"))) candidates = playerNames;
        else if (args.length == 3 && action.equals("link")) candidates = editableIds.stream()
                .filter(id -> !id.equalsIgnoreCase(args[1])).toList();
        else if (args.length == 3 && action.equals("access")) candidates = List.of("public", "private");
        else return List.of();
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return candidates.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
    /**
     * {@code /vportal} as a Vystorm Core command tree: names, aliases, usage and help come from {@code commands.vportal.*}
     * in the language files ({@code /portale verbinden a b}, {@code /传送门 连接 a b}); English always works. Every node
     * hands the English ids to {@link #run}, so checks and messages are those of the menu and of earlier versions.
     */
    /**
     * Lists a subcommand (or a short gate command) in tab completion and help only while its feature is on (1.24.0).
     * Core asks {@link #offNow} at every completion and the reload hook replaces the config, so a switch applies at
     * once; the command still answers the off message. Without a plugin (tests) the node is unchanged.
     */
    private static CommandSpec.Builder hide(PortalsPlugin p, String sub, CommandSpec.Builder builder) {
        return p == null ? builder : builder.visibleWhen(() -> !p.offNow(sub));
    }
    /** Every node whose listing follows a switch. */
    static final List<String> SWITCHED = List.of("list", "nearby", "info", "create", "link", "unlink", "delete", "access",
            "warmup", "trust", "untrust", "rename", "pause", "resume", "menu", "trip", "home", "sethome", "delhome", "homes",
            "warp", "setwarp", "delwarp", "warps", "energy", "upgrades", "import", "spawn", "setspawn", "door");
    /** What tab completion lists now; a reload that changes it sends the players their command lists again. */
    List<Boolean> listing() {
        return SWITCHED.stream().map(this::offNow).toList();
    }
    /** Whether a subcommand's feature is switched off NOW (read from the current config). */
    boolean offNow(String sub) {
        var c = getConfig();
        if (switchOf(sub) != null) return true;
        return switch (sub) {
            case "menu" -> !PortalSwitches.menu(getConfig());
            case "trip" -> !PortalSwitches.on(c, PortalSwitches.TRIPS) || !PortalSwitches.manual(getConfig());
            case "home", "sethome", "delhome", "homes" -> !c.getBoolean("travel-gates.enabled", true) || !PortalSwitches.on(c, PortalSwitches.HOMES);
            case "warp", "setwarp", "delwarp", "warps" -> !c.getBoolean("travel-gates.enabled", true) || !PortalSwitches.on(c, PortalSwitches.WARPS);
            case "energy" -> !c.getBoolean("travel-gates.enabled", true) || !c.getBoolean("travel-gates.energy.enabled", false);
            case "upgrades" -> !PortalSwitches.on(c, PortalSwitches.UPGRADES) || !(c.getBoolean("travel-gates.enabled", true) || PortalSwitches.spawn(c));
            case "import" -> !PortalSwitches.on(c, PortalSwitches.IMPORT);
            case "spawn", "setspawn" -> !PortalSwitches.spawn(c);
            default -> false;
        };
    }
    private static Arg<String> newPortalName(PortalsPlugin plugin,String argument,String stem) {
        return Arg.word(argument).suggests((ctx,prefix)->{
            Player player=ctx.player();
            if(!player.hasPermission("vystormportals.create") && !player.hasPermission("vystormportals.admin")) return List.of();
            String name=prefix.toLowerCase(Locale.ROOT);
            if(name.isEmpty()) return List.of(freeName(plugin.portals(),stem));
            if(!name.matches("[a-z0-9_-]{1,40}")) return List.of();
            if(!plugin.portals().containsKey(name)) return List.of(name);
            String next=freeName(plugin.portals(),name+"-");
            return next.length()<=40?List.of(next):List.of();
        });
    }

    private static Arg<Integer> dimension(String name) {
        return Arg.integer(name,2,8).optional().suggests((ctx,prefix)->java.util.stream.IntStream.rangeClosed(2,8)
                .mapToObj(Integer::toString).filter(value->value.startsWith(prefix)).toList());
    }

    /** {@code /vportal menu defaulthome NAME | effects particles|sound on|off | worlds}: a player preference, answered in the player's language. */
    void preference(Player player, String input) {
        String[] parts = input.strip().split("\\s+");
        if (!player.hasPermission("vystormportals.use")) { say(player,"denied"); return; }
        if (parts.length == 1 && parts[0].equals("worlds")) {
            if (menu == null || !player.hasPermission("vystormportals.admin")) { say(player,"denied"); return; }
            menu.worlds(player,null);
        } else if (parts.length == 2 && parts[0].equals("defaulthome")) {
            if (gates == null || !player.hasPermission("vystormportals.home")) { say(player,"denied"); return; }
            String name = parts[1].toLowerCase(Locale.ROOT);
            if (!gates.points().homes(player.getUniqueId()).containsKey(name)) { say(player,"gate.unknown-home",name); return; }
            for (String tag : Set.copyOf(player.getScoreboardTags())) if (tag.startsWith("vportal.home.")) player.removeScoreboardTag(tag);
            player.addScoreboardTag("vportal.home." + name);
            say(player, "gate.default-home", name);
        } else if (parts.length == 3 && parts[0].equals("effects") && Set.of("particles","sound").contains(parts[1])
                && Set.of("on","off").contains(parts[2])) {
            String tag = "vportal.mute." + parts[1];
            if (parts[2].equals("on")) player.removeScoreboardTag(tag); else player.addScoreboardTag(tag);
            say(player, "effects-" + parts[1] + "-" + parts[2]);
        } else say(player,"usage");
    }

    static CommandSpec commandSpec(PortalsPlugin p) {
        return CommandSpec.command("vportal")
                .aliases("portal", "portals", "vportals")
                .playerOnly()
                .executes(ctx -> p.run(ctx.player()))
                .sub("list", s -> hide(p, "list", s).playerOnly().executes(ctx -> p.run(ctx.player(), "list")))
                .sub("nearby", s -> hide(p, "nearby", s).playerOnly().executes(ctx -> p.run(ctx.player(), "nearby")))
                .sub("trip", s -> hide(p, "trip", s).playerOnly().permission("vystormportals.use").arg(Arg.greedy("action").optional()
                        .suggests((ctx, prefix) -> p.trips == null ? List.of() : p.trips.suggest(ctx.player(), Arrays.copyOfRange(ctx.rawArgs(), 1, ctx.rawArgs().length)))).executes(ctx -> {
                    if (!PortalSwitches.on(p.getConfig(), PortalSwitches.TRIPS)) p.say(ctx.player(), PortalSwitches.OFF);
                    else if (!PortalSwitches.manual(p.getConfig())) p.needs(ctx.player(), PortalSwitches.MANUAL);
                    else if (p.trips == null) ctx.reply("failed");
                    else p.trips.command(ctx.player(), ctx.get("action"));
                }))
                .sub("menu", s -> hide(p, "menu", s).playerOnly().arg(Arg.greedy("action").optional()
                        .suggests((ctx,prefix) -> List.of("effects particles on","effects particles off","effects sound on","effects sound off","defaulthome","worlds")))
                        .executes(ctx -> {
                            String input = ctx.input("action");
                            if (input == null || input.isBlank()) p.run(ctx.player(),"menu");
                            else p.preference(ctx.player(),input);
                        }))
                .sub("info", s -> hide(p, "info", s).playerOnly().arg(portal(p, "info")).executes(ctx -> p.run(ctx.player(), "info", ctx.get("name"))))
                .sub("create", s -> hide(p, "create", s).playerOnly().arg(newPortalName(p,"name","portal-"))
                        .arg(dimension("width")).arg(dimension("height"))
                        .executes(ctx -> p.run(ctx.player(), args("create", ctx.get("name"), ctx.input("width"), ctx.input("height")))))
                .sub("link", s -> hide(p, "link", s).playerOnly().arg(portal(p, "link"))
                        .arg(Arg.word("target").suggests((ctx, prefix) -> p.complete(ctx.player(), "link", ctx.input("name"), prefix)))
                        .executes(ctx -> p.run(ctx.player(), "link", ctx.get("name"), ctx.get("target"))))
                .sub("unlink", s -> hide(p, "unlink", s).playerOnly().arg(portal(p, "unlink")).executes(ctx -> p.run(ctx.player(), "unlink", ctx.get("name"))))
                .sub("delete", s -> hide(p, "delete", s).playerOnly().arg(portal(p, "delete")).executes(ctx -> p.run(ctx.player(), "delete", ctx.get("name"))))
                .sub("access", s -> hide(p, "access", s).playerOnly().arg(portal(p, "access")).arg(Arg.choice("access", "public", "private"))
                        .executes(ctx -> p.run(ctx.player(), "access", ctx.get("name"), ctx.get("access"))))
                .sub("warmup", s -> hide(p, "warmup", s).playerOnly().arg(portal(p, "warmup")).arg(Arg.integer("ticks").suggests((ctx,prefix)->
                        List.of("0","10","20","40","60","100","200").stream().filter(n->n.startsWith(prefix)).toList()))
                        .executes(ctx -> p.run(ctx.player(), "warmup", ctx.get("name"), ctx.input("ticks"))))
                .sub("trust", s -> hide(p, "trust", s).playerOnly().arg(portal(p, "trust")).arg(trustee(p, "trust").optional())
                        .executes(ctx -> p.run(ctx.player(), args("trust", ctx.get("name"), ctx.get("player")))))
                .sub("untrust", s -> hide(p, "untrust", s).playerOnly().arg(portal(p, "untrust")).arg(trustee(p, "untrust"))
                        .executes(ctx -> p.run(ctx.player(), "untrust", ctx.get("name"), ctx.get("player"))))
                .sub("rename", s -> hide(p, "rename", s).playerOnly().arg(portal(p, "rename")).arg(newPortalName(p,"newname","portal-"))
                        .executes(ctx -> p.run(ctx.player(), "rename", ctx.get("name"), ctx.get("newname"))))
                .sub("pause", s -> hide(p, "pause", s).playerOnly().arg(portal(p, "pause")).executes(ctx -> p.run(ctx.player(), "pause", ctx.get("name"))))
                .sub("resume", s -> hide(p, "resume", s).playerOnly().arg(portal(p, "resume")).executes(ctx -> p.run(ctx.player(), "resume", ctx.get("name"))))
                .sub("home", s -> gateHome(p, hide(p, "home", s)))
                .sub("sethome", s -> gateSetHome(p, hide(p, "sethome", s)))
                .sub("delhome", s -> gateDelHome(p, hide(p, "delhome", s)))
                .sub("homes", s -> hide(p, "homes", s).playerOnly().executes(ctx -> p.travelList(ctx.player(), TravelGates.Kind.HOME)))
                .sub("warp", s -> gateWarp(p, hide(p, "warp", s)))
                .sub("setwarp", s -> gateSetWarp(p, hide(p, "setwarp", s)))
                .sub("delwarp", s -> gateDelWarp(p, hide(p, "delwarp", s)))
                .sub("warps", s -> hide(p, "warps", s).playerOnly().executes(ctx -> p.travelList(ctx.player(), TravelGates.Kind.WARP)))
                .sub("energy", s -> hide(p, "energy", s).playerOnly().executes(ctx -> p.gates(g -> g.energy(ctx.player()), ctx.player())))
                .sub("upgrades", s -> hide(p, "upgrades", s).playerOnly().arg(upgradeTrack().optional()).executes(ctx -> p.upgradeCommand(ctx.player(), ctx.input("track"))))
                .sub("spawn", s -> hide(p, "spawn", s).playerOnly().executes(ctx -> p.spawnCommand(ctx.player())))
                .sub("setspawn", s -> hide(p, "setspawn", s).playerOnly().arg(spawnPoint(p)).arg(spawnAction(p)).executes(ctx -> p.setSpawnCommand(ctx.player(), ctx.input("point"), ctx.input("action"))))
                .sub("door", s -> hide(p, "door", s).playerOnly().arg(newPortalName(p,"name","door-").optional())
                        .executes(ctx -> p.run(ctx.player(), args("door", ctx.get("name")))))
                .sub("extras", s -> s.permission("vystormportals.commands").visibleWhen(() -> false).arg(Arg.word("name"))
                        .arg(Arg.greedy("change").optional()).executes(ctx -> p.extrasCommand(ctx.sender(), ctx.get("name"), ctx.get("change"))))
                .sub("import", s -> hide(p, "import", s).permission("vystormportals.admin").arg(Arg.choice("source", "huskhomes"))
                        .executes(ctx -> p.importHuskHomes(ctx.sender())))
                .build();
    }
    /**
     * {@code /vportal import huskhomes} (1.22.0, players with vystormportals.admin and the console): copies HuskHomes
     * homes and warps into travel.yml. Existing homes and warps are kept. The database is read off the server thread.
     */
    /** Work for a command sender from an async task: next tick on the player's thread, else on the global thread. */
    private void toSender(CommandSender sender, Runnable work) {
        if (sender instanceof org.bukkit.entity.Entity entity) regions().nextFor(entity, work);
        else regions().next(work);
    }

    void importHuskHomes(CommandSender sender) {
        if (!PortalSwitches.on(getConfig(), PortalSwitches.IMPORT)) {
            say(sender, PortalSwitches.OFF);
            return;
        }
        if (gates == null) {
            say(sender, "gate.disabled");
            return;
        }
        java.nio.file.Path husk = getDataFolder().toPath().resolveSibling("HuskHomes");
        say(sender, "gate.import-started");
        tasks.async(() -> {
            List<HuskHomesImport.Row> rows;
            try {
                rows = HuskHomesImport.read(husk);
            } catch (Exception failure) {
                getLogger().warning("HuskHomes import failed: " + failure);
                String reason = String.valueOf(failure.getMessage());
                toSender(sender, () -> say(sender, "gate.import-failed", reason));
                return;
            }
            toSender(sender, () -> {
                if (gates == null) return;
                try {
                    List<String> report = new ArrayList<>();
                    var done = HuskHomesImport.apply(rows, gates.points(), (uuid, name) -> {
                        World world = null;
                        try {
                            if (uuid != null) world = Bukkit.getWorld(UUID.fromString(uuid));
                        } catch (IllegalArgumentException noUuid) { }
                        if (world == null && name != null) world = Bukkit.getWorld(name);
                        return world == null ? null : world.getUID();
                    }, report::add);
                    core.data().files().write(getDataFolder().toPath().resolve("huskhomes-import.txt"), String.join("\n",report).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    say(sender, "gate.import-done", done.homes(), done.warps(), done.existing(), done.noWorld());
                    getLogger().info("HuskHomes import: " + done + ". Details in huskhomes-import.txt");
                } catch (java.io.IOException failure) {
                    say(sender, "failed");
                    getLogger().warning("Cannot save travel.yml: " + failure.getMessage());
                }
            });
        });
    }
    /**
     * Runs a travel gate action; each action checks its own switch first and then names {@code travel-gates.enabled}
     * when only that one is off (1.24.1).
     */
    void gates(java.util.function.Consumer<TravelGates> action, Player player) {
        if (gates == null) say(player, PortalSwitches.OFF);
        else action.accept(gates);
    }
    private static Arg<String> homeName(PortalsPlugin p) {
        return Arg.word("home").suggests((ctx, prefix) -> p.gates == null ? List.of() : p.gates.homeNames(ctx.player()).stream().filter(n -> n.startsWith(prefix.toLowerCase(Locale.ROOT))).toList());
    }
    private static Arg<String> warpName(PortalsPlugin p) {
        return Arg.word("warp").suggests((ctx, prefix) -> p.gates == null ? List.of() : p.gates.warpNames(ctx.player()).stream().filter(n -> n.startsWith(prefix.toLowerCase(Locale.ROOT))).toList());
    }
    private static Arg<String> managedWarp(PortalsPlugin p) {
        return Arg.word("warp").suggests((ctx, prefix) -> p.gates == null || !ctx.player().hasPermission("vystormportals.warp.manage") ? List.of()
                : p.gates.points().warps().keySet().stream().filter(n -> n.startsWith(prefix.toLowerCase(Locale.ROOT))).toList());
    }
    private static CommandSpec.Builder gateHome(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(homeName(p).optional()).executes(ctx -> p.gates(g -> g.home(ctx.player(), ctx.input("home")), ctx.player()));
    }
    private static CommandSpec.Builder gateSetHome(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(homeName(p).optional()).executes(ctx -> p.gates(g -> g.setHome(ctx.player(), ctx.input("home")), ctx.player()));
    }
    private static CommandSpec.Builder gateDelHome(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(homeName(p)).executes(ctx -> p.gates(g -> g.deleteHome(ctx.player(), ctx.get("home")), ctx.player()));
    }
    private static CommandSpec.Builder gateWarp(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(warpName(p)).executes(ctx -> p.gates(g -> g.warp(ctx.player(), ctx.get("warp")), ctx.player()));
    }
    private static CommandSpec.Builder gateSetWarp(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(managedWarp(p)).executes(ctx -> p.gates(g -> g.setWarp(ctx.player(), ctx.get("warp")), ctx.player()));
    }
    private static CommandSpec.Builder gateDelWarp(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(managedWarp(p)).executes(ctx -> p.gates(g -> g.deleteWarp(ctx.player(), ctx.get("warp")), ctx.player()));
    }
    /**
     * The other plugin that names the root command {@code label} (or an alias of it) in its plugin.yml, or null. The
     * descriptions are read, not the command map: a plugin that enables after Portals has not registered its commands
     * yet, but its plugin.yml is known from load on (review fix).
     */
    String foreignOwner(String label) {
        for (org.bukkit.plugin.Plugin other : getServer().getPluginManager().getPlugins()) {
            if (other == owner) continue;
            Map<String, Map<String, Object>> commands = other.getDescription().getCommands();
            if (commands == null) continue;
            for (var entry : commands.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(label)) return other.getName();
                Object aliases = entry.getValue() == null ? null : entry.getValue().get("aliases");
                if (aliases instanceof String alias && alias.equalsIgnoreCase(label)) return other.getName();
                if (aliases instanceof List<?> list && list.stream().anyMatch(a -> label.equalsIgnoreCase(String.valueOf(a)))) return other.getName();
            }
        }
        return null;
    }
    /** {@code /spawn} and {@code /vportal spawn} (1.28.0). */
    void spawnCommand(Player player) {
        if (gates == null) say(player, PortalSwitches.OFF);
        else gates.spawn(player);
    }
    void setSpawnCommand(Player player) { setSpawnCommand(player, null, null); }
    /** {@code /setspawn [first [clear]]} (1.28.0): the spawn, or the first-join spawn, or clear the first-join spawn. */
    void setSpawnCommand(Player player, String point, String action) {
        if (gates == null) { say(player, PortalSwitches.OFF); return; }
        boolean first = point != null && point.equalsIgnoreCase("first");
        if (point != null && !first || action != null && !(first && action.equalsIgnoreCase("clear"))) { say(player, "gate.setspawn-usage"); return; }
        TravelGates.Msg msg = !first ? gates.setSpawnMsg(player) : action == null ? gates.setSpawnMsg(player, SpawnPoints.Kind.FIRST) : gates.clearFirstSpawnMsg(player);
        say(player, msg.key(), msg.args());
    }
    /** {@code first} for /setspawn (1.28.0). */
    private static Arg<String> spawnPoint(PortalsPlugin p) {
        return Arg.word("point").optional().suggests((ctx, prefix) -> "first".startsWith(prefix.toLowerCase(Locale.ROOT)) ? List.of("first") : List.of());
    }
    /** {@code clear} after /setspawn first (1.28.0). */
    private static Arg<String> spawnAction(PortalsPlugin p) {
        return Arg.word("action").optional().suggests((ctx, prefix) -> "clear".startsWith(prefix.toLowerCase(Locale.ROOT)) ? List.of("clear") : List.of());
    }
    /** Short root commands /spawn and /setspawn (spawn.short-commands, 1.28.0). */
    static List<CommandSpec> spawnCommands(PortalsPlugin p) {
        return List.of(
                hide(p, "spawn", CommandSpec.command("spawn")).playerOnly().executes(ctx -> p.spawnCommand(ctx.player())).build(),
                hide(p, "setspawn", CommandSpec.command("setspawn")).playerOnly().arg(spawnPoint(p)).arg(spawnAction(p)).executes(ctx -> p.setSpawnCommand(ctx.player(), ctx.input("point"), ctx.input("action"))).build());
    }
    /** Short root commands /home, /sethome, /delhome, /homes, /warp, /setwarp, /delwarp, /warps (travel-gates.short-commands). */
    static List<CommandSpec> gateCommands(PortalsPlugin p) {
        return List.of(
                gateHome(p, hide(p, "home", CommandSpec.command("home"))).build(),
                gateSetHome(p, hide(p, "sethome", CommandSpec.command("sethome"))).build(),
                gateDelHome(p, hide(p, "delhome", CommandSpec.command("delhome"))).build(),
                hide(p, "homes", CommandSpec.command("homes")).playerOnly().executes(ctx -> p.travelList(ctx.player(), TravelGates.Kind.HOME)).build(),
                gateWarp(p, hide(p, "warp", CommandSpec.command("warp"))).build(),
                gateSetWarp(p, hide(p, "setwarp", CommandSpec.command("setwarp"))).build(),
                gateDelWarp(p, hide(p, "delwarp", CommandSpec.command("delwarp"))).build(),
                hide(p, "warps", CommandSpec.command("warps")).playerOnly().executes(ctx -> p.travelList(ctx.player(), TravelGates.Kind.WARP)).build());
    }
    private static Arg<String> portal(PortalsPlugin p, String action) {
        return Arg.word("name").suggests((ctx, prefix) -> p.complete(ctx.player(), action, prefix));
    }
    private static Arg<String> trustee(PortalsPlugin p, String action) {
        return Arg.word("player").suggests((ctx, prefix) -> p.complete(ctx.player(), action, ctx.input("name"), prefix));
    }
    /** The English argument list without the optional values left out. */
    private static String[] args(String... values) {
        return Arrays.stream(values).filter(Objects::nonNull).toArray(String[]::new);
    }
}
