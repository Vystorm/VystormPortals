package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.integration.PlayerCounts;
import at.esoren.vystormportals.integration.PortalsPlaceholders;
import at.esoren.vystormportals.nativeportal.InstantPortalTravel;
import at.esoren.vystormportals.nativeportal.NativeEndViews;
import at.esoren.vystormportals.nativeportal.NativeGatewayViews;
import at.esoren.vystormportals.nativeportal.NativeNetherViews;
import at.esoren.vystormportals.portal.internal.FlatPortals;
import at.esoren.vystormportals.portal.storage.PortalExtras;
import at.esoren.vystormportals.portal.storage.PortalHours;
import at.esoren.vystormportals.portal.storage.PortalStore;
import at.esoren.vystormportals.portal.storage.PortalStyles;
import at.esoren.vystormportals.portal.storage.UnlitPortals;
import at.esoren.vystormportals.travel.TravelGates;
import at.esoren.vystormportals.travel.storage.TravelPoints;
import at.esoren.vystormportals.trips.PortalTrips;
import at.esoren.vystormportals.ui.PortalMenu;
import at.esoren.vystormportals.ui.PortalPanels;
import at.esoren.vystormportals.ui.TravelMenu;
import at.esoren.vystormportals.view.ChunkReads;
import at.esoren.vystormportals.view.CoreViews;
import at.esoren.vystormportals.view.PortalView;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.schedule.TaskGroup;
import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;

/** Portal-specific rules and persistence; all visual geometry lives in Vystorm Core. */
public final class PortalsPlugin {
    /** Internal, not API. */
    public final JavaPlugin owner;

    /** Internal, not API. */
    public PortalsPlugin(JavaPlugin owner) { this.owner = owner; }
    /** Internal, not API. */
    public org.bukkit.Server getServer() { return owner.getServer(); }
    /** Internal, not API. */
    public java.util.logging.Logger getLogger() { return owner.getLogger(); }
    /** Internal, not API. */
    public java.io.File getDataFolder() { return owner.getDataFolder(); }
    /** Internal, not API. */
    public org.bukkit.configuration.file.FileConfiguration getConfig() { return owner.getConfig(); }
    /** Internal, not API. */
    public boolean isEnabled() { return owner.isEnabled(); }

    // Folia (2026-12): state that player, region and global threads share is concurrent; on Paper all of it is used
    // by the main thread only, as before.
    volatile Map<String, Portal> portals = Map.of();
    private record Failure(long next, int attempts) {}
    private final Map<String, Failure> failures = new java.util.concurrent.ConcurrentHashMap<>();

    /** Internal, not API. */
    public boolean retry(String operation, long now) {
        Failure failure = failures.get(operation);
        return failure == null || now >= failure.next();
    }
    /** Internal, not API. */
    public void failed(String operation, long now, RuntimeException cause) {
        Failure last = failures.get(operation);
        int attempts = last == null ? 1 : last.attempts() + 1;
        if (attempts == 1 || attempts % 10 == 0) getLogger().warning(operation + " failed (" + attempts + " attempts): " + cause);
        failures.put(operation,new Failure(now + Math.min(1200,20L << Math.min(6,attempts - 1)),attempts));
    }
    /** Internal, not API. */
    public void recovered(String operation) {
        Failure last = failures.remove(operation);
        if (last != null) getLogger().info(operation + " recovered after " + last.attempts() + " failed attempts");
    }
    final Map<UUID, ActiveView> views = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<UUID, Passage> pending = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<UUID, AdmissionCorrection> corrections = new java.util.concurrent.ConcurrentHashMap<>();
    record Approach(String portal, String reason, Location from) {
        boolean near(Location to) { return from.getWorld().equals(to.getWorld()) && from.distanceSquared(to) <= 9; }
    }
    final Map<UUID, Approach> approaches = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<UUID, Approach> projections = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<UUID, String> hourStates = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<UUID, Portal> arrivals = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<UUID, Long> cooldown = new java.util.concurrent.ConcurrentHashMap<>();
    /** Folia (2026-12): where work about a place or a player runs; at once on Paper. Replaced in onEnable. */
    private Regions regions = new Regions(null);
    /** Internal, not API. */
    public Regions regions() { return Regions.or(regions); }
    /** Views granted in the current tick (at most 32; on Folia the players' threads count together). */
    final java.util.concurrent.atomic.AtomicInteger viewers = new java.util.concurrent.atomic.AtomicInteger();
    /** Internal, not API. */
    public PortalFlags flags = PortalFlags.NONE;
    PortalStore store;
    PortalStyles styles;
    PortalHours hours;
    /** 1.33.0: more destinations and entry commands per portal (portal-extras.yml). */
    PortalExtras extras;
    UnlitPortals unlit;   // T-325: flat and door portals whose frame broke
    TaskGroup tasks;
    /** Folia (2026-12): destination blocks for views, read through their region. */
    private ChunkReads reads;
    DestinationChunks destinationChunks;
    NativeEndViews endViews;
    NativeNetherViews netherViews;
    NativeGatewayViews gatewayViews;
    /** False on Folia: the previews through vanilla portals are off there (see onEnable). */
    boolean nativeViews = true;
    private InstantPortalTravel instantTravel;
    EntityTravel entityTravel;
    PortalMenu menu;
    PortalPanels panelMenus;
    /** Internal, not API. */
    public PortalTrips trips;
    boolean tripStoreFailed;
    /** Internal, not API. */
    public TravelGates gates;
    /** The homes and warps menu (1.27.0); null without the language system. */
    TravelMenu travel;
    volatile Trust trust = new Trust(true, 16, true);
    /** Ticks of the global timer; written by the global thread only. */
    volatile long tick;
    /** trust.* config: trusted players may use a private portal. Disabled = saved lists are kept but ignored. Internal, not API. */
    public record Trust(boolean enabled, int maxPerPortal, boolean playerMenu) {
        /** Internal, not API. */
        public static Trust read(org.bukkit.configuration.ConfigurationSection c) {
            return new Trust(c.getBoolean("trust.enabled", true), Math.clamp(c.getInt("trust.max-per-portal", 16), 1, Portal.MAX_TRUSTED), c.getBoolean("trust.player-menu", true));
        }
    }
    record ActiveView(String portal, PortalView.Window view) {}
    /** Everything shown that is not a real block (1.28.0 seam, see {@link PortalView}). */
    PortalView shown;
    /** Internal, not API. */
    public PortalView views() { return shown; }
    record Passage(String portal, String target, Location start, long due, PlayerMoveEvent admission) {}
    /** The Core hub; set first thing in onEnable. */
    Vystorm.vystorm_core.API core;
    /** The Core hub for the classes of this plugin (they get the plugin in their constructor). Internal, not API. */
    public Vystorm.vystorm_core.API core() { return core; }
    /**
     * The first step of start AND reload, through Core's YAML part (0.91.0): every good read keeps
     * {@code config.last-good.yml}. A {@code config.yml} with a YAML error is left as it is and reported once: the start
     * uses {@code config.last-good.yml} (without one it fails), a reload keeps the settings in use. Returns null when
     * the settings are ready to use, else the problem. Internal, not API.
     */
    public static String readConfig(Vystorm.vystorm_core.config.YamlFilesInterface yaml, org.bukkit.plugin.java.JavaPlugin plugin, boolean reload) {
        java.io.File folder = plugin.getDataFolder();
        boolean broken = yaml.problem(new java.io.File(folder, "config.yml")) != null;
        java.io.File lastGood = new java.io.File(folder, "config.last-good.yml");
        boolean fallback = broken && !reload && lastGood.isFile() && yaml.problem(lastGood) == null;
        String problem = yaml.safeReload(plugin, !reload || !broken);
        return fallback ? null : problem;
    }

    public void onEnable() {
        core = CoreApi.api().orElseThrow();
        tasks = core.tasks().of(owner, "portal-visuals");
        regions = new Regions(core.tasks(), core.compat().platform(), tasks);
        reads = new ChunkReads(regions);
        shown = new CoreViews(core, owner, reads, regions);
        core.admin().updates().spigot(owner, 139879);
        owner.saveDefaultConfig();
        if (readConfig(core.data().yaml(), owner, false) != null) {
            getLogger().severe("Startup requires a valid config.yml; the plugin is disabled until it is fixed.");
            getServer().getPluginManager().disablePlugin(owner);
            return;
        }
        try {
            lang = core.lang().register(owner);
        } catch (RuntimeException unavailable) {
            lang = null;
        }
        schedule.validateSettings();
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
        persistence.load();
        getServer().getPluginManager().registerEvents(listener, owner);
        handleBlockEvents(core.priority().stages());
        handleSharedEvents(core.priority().stages());
        commands.register();
        destinationChunks = new DestinationChunks(owner, core);
        if (regions().threaded()) destinationChunks.nextTick(regions()::next);   // Folia (2026-12): no main-thread scheduler
        getServer().getPluginManager().registerEvents(destinationChunks, owner);
        gates = new TravelGates(this, destinationChunks, System::currentTimeMillis);
        try {
            PortalsPlaceholders.register(core.placeholders(), owner, lang, rankings.placeholderSource());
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
        nativeViews = core.tasks().supports(TaskGroup.ServerFeature.MAIN_THREAD);
        if (nativeViews) getServer().getPluginManager().registerEvents(netherViews, owner);
        else core.tasks().unsupported(owner, TaskGroup.ServerFeature.MAIN_THREAD, "Previews through vanilla Nether, End and gateway portals");
        applyInstantTravel();
        entityTravel = new EntityTravel(this, EntityTravel.Options.read(getConfig()));
        tasks.timer(1, 1, ticker::update);
        tasks.timer(1200, 1200, rankings::saveCounts);
        rankings.ownerNames();
        rankings.applyRankings();
        trust = Trust.read(getConfig());
        menus.register();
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
    /** What Core receives for {@code /vadmin features}: every switch with its name and description (FeatureLabelsTest runs this). Internal, not API. */
    public static void declareSwitches(Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface config, org.bukkit.plugin.Plugin plugin, Vystorm.vystorm_core.lang.Lang lang) {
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
     * gamerules; entity travel starts fresh. Only travel-gates.short-commands and tutorial.enabled need a restart. Internal, not API. */
    public void reloadSettings() {
        // a config.yml with a YAML error is left as it is and the last good settings stay (reported in the console)
        List<Boolean> listed = commands.listing();
        if (readConfig(core.data().yaml(), owner, true) != null) return;
        schedule.validateSettings();
        flags = PortalFlags.register(core, owner, lang);
        // tab completion asks the switches live; a changed switch only needs the players' command lists sent again
        if (core != null && !listed.equals(commands.listing())) core.command().refresh();
        trust = Trust.read(getConfig());
        applyInstantTravel();
        if (entityTravel != null) entityTravel.close();
        entityTravel = new EntityTravel(this, EntityTravel.Options.read(getConfig()));
        if (gates != null) gates.reload();
        if (!PortalSwitches.on(getConfig(), PortalSwitches.MANUAL)) {
            pending.clear();
            for (UUID id : List.copyOf(views.keySet())) ticker.stopView(id);
        }
        rankings.applyRankings();
    }

    // ---- rankings portals:travels and portals:built (1.26.0) ---------------------------------------------------------

    PlayerCounts counts;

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

    /** Internal, not API. */
    public boolean mayDepart(Player player, Portal source, boolean tell) {
        return flags.allowed(PortalFlags.Key.USE, player, PortalFlags.origin(player.getWorld(), source.frame()), tell);
    }

    /** The portal menu lists and edits manual portals, so it needs menu.enabled and manual-portals.enabled. */
    boolean menuOn() { return PortalSwitches.menu(getConfig()); }
    boolean designerOn() { return PortalSwitches.designer(getConfig()); }
    boolean maintenanceOn() { return PortalSwitches.maintenance(getConfig()); }
    /** Not paused (maintenance.enabled false ignores the pause flags) and both ends exist. Internal, not API. */
    public boolean routeOpenNow(Portal portal, Portal destination) {
        return PortalSwitches.maintenance(getConfig()) ? portal.routeOpen(destination) : destination != null;
    }
    /** Internal, not API. */
    public PortalTrips trips() { return trips; }
    /** Internal, not API. */
    public boolean tripsAvailable(Player player) {
        return trips != null && PortalSwitches.menu(getConfig()) && PortalSwitches.on(getConfig(),PortalSwitches.TRIPS)
                && player.hasPermission("vystormportals.menu") && player.hasPermission("vystormportals.use");
    }
    /** Internal, not API. */
    public TravelGates travelGates() { return gates; }
    /** Internal, not API. */
    public TravelMenu travelMenu() { return travel; }

    static Point3 point(Location p) {
        return new Point3(p.getX(), p.getY(), p.getZ());
    }
    /** Internal, not API. */
    public boolean allowed(Player player, Portal p) {
        return player.hasPermission("vystormportals.use") && (p.publicAccess() || p.owner().equals(player.getUniqueId())
                || (trust.enabled() && p.trusted().contains(player.getUniqueId())) || player.hasPermission("vystormportals.admin"));
    }
    /** Owner or admin, and allowed to run editing commands at all. Internal, not API. */
    public boolean canEdit(Player player, Portal p) {
        return (player.hasPermission("vystormportals.create") || player.hasPermission("vystormportals.admin") || p.flat() && player.hasPermission("vystormportals.flat"))
                && (p.owner().equals(player.getUniqueId()) || player.hasPermission("vystormportals.admin"));
    }
    /** Internal, not API. */
    public Map<String, Portal> portals() {
        return portals;
    }
    /** Internal, not API. */
    public PortalStyles styles() {
        return styles;
    }
    /** Internal, not API. */
    public PortalHours hours() {
        return hours;
    }
    /** Internal, not API. */
    public void tripCooldown(Player player) {
        cooldown.put(player.getUniqueId(), tick + 40);
    }
    /** Internal, not API. */
    public Trust trust() {
        return trust;
    }
    Portal target(Portal portal) {
        return portal.target() == null ? null : portals.get(portal.target());
    }
    Portal destination(Portal portal) {
        return target(portal);
    }
    /** Internal, not API. */
    public static boolean effect(Player player, String kind) {
        return !player.getScoreboardTags().contains("vportal.mute." + kind);
    }
    /** Internal, not API. */
    public PortalExtras extras() { return extras; }

    boolean ridersOn() {
        return PortalSwitches.on(getConfig(), "entity-travel.enabled") && PortalSwitches.on(getConfig(), RIDERS);
    }

    /** Internal, not API. */
    public static final String RIDERS = "entity-travel.riders";

    synchronized void commit(Map<String, Portal> next) throws Exception {   // Folia: players in two regions may edit at once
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
        changed.forEach(frames.holes::remove);
        changed.forEach(id -> failures.remove("Manual preview " + id));
        if (shown != null) shown.retainSurfaces(portals.keySet());
        for (UUID id : List.copyOf(views.keySet())) {
            String source = views.get(id).portal();
            if (changed.contains(source) || portals.containsKey(source) && changed.contains(portals.get(source).target())) ticker.stopView(id);
        }
    }
    /** Runs a /vportal action (English ids, e.g. {@code "link", "a", "b"}) as the player, with all checks and messages of the command. Internal, not API. */
    public void run(Player player, String... args) {
        actions.execute(player, args);
    }
    /** Internal, not API. */
    public void confirm(Player player, String title, String message, Runnable yes, Runnable cancel) {
        core.dialogs().confirm(owner, player, lang.plain(player,title), message, yes, cancel, Player::isOnline);
    }
    /** Internal, not API. */
    public String playerName(UUID id) {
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
    Vystorm.vystorm_core.lang.Lang lang;

    final PortalPersistence persistence = new PortalPersistence(this);
    final PortalFrames frames = new PortalFrames(this);
    final PortalCreation creation = new PortalCreation(this);
    final PortalListener listener = new PortalListener(this);
    final PortalRankings rankings = new PortalRankings(this);
    final PortalMenus menus = new PortalMenus(this);
    final PortalSchedule schedule = new PortalSchedule(this);
    final PortalTicker ticker = new PortalTicker(this);
    final PortalPassage passage = new PortalPassage(this);
    final PortalLanding landing = new PortalLanding(this);
    final PortalActions actions = new PortalActions(this);
    final PortalMessages messages = new PortalMessages(this);
    final PortalCommandActions commands = new PortalCommandActions(this);

    /** Internal, not API. */
    public void travelled(Player player) { rankings.travelled(player); }
    boolean active(Portal portal) { return frames.active(portal); }
    void checkFrames() { frames.checkFrames(); }
    FlatPortals.Probe frameProbe(World world) { return frames.frameProbe(world); }
    boolean relight(World world, FlatPortals.Hole hole) { return frames.relight(world, hole); }
    void syncSurfaces() { frames.syncSurfaces(); }
    /** Internal, not API. */
    public boolean reachable(Portal portal) { return creation.reachable(portal); }
    public void light(PlayerInteractEvent event) { listener.light(event); }
    /** Internal, not API. */
    public boolean creatingFlat(Player player) { return menus.creatingFlat(player); }
    /** Internal, not API. */
    public boolean openChoices(Player player,String title,List<PortalMenu.Choice> rows,int page,Runnable back) { return menus.openChoices(player, title, rows, page, back); }
    /** Internal, not API. */
    public boolean openTravel(Player player) { return menus.openTravel(player); }
    /** Internal, not API. */
    public void openTrust(Player viewer, Player target) { menus.openTrust(viewer, target); }
    /** Internal, not API. */
    public java.time.ZoneId zone() { return schedule.zone(); }
    /** Internal, not API. */
    public boolean hoursOpen(Portal portal) { return schedule.hoursOpen(portal); }
    boolean routeOpen(Portal portal, Portal destination) { return schedule.routeOpen(portal, destination); }
    public void move(PlayerMoveEvent event) { listener.move(event); }
    /** Internal, not API. */
    public boolean safe(Location location, double height) { return landing.safe(location, height); }
    /** Internal, not API. */
    public TravelGates.Msg standingRoom(TravelPoints.Point point, double height) { return landing.standingRoom(point, height); }
    /** Internal, not API. */
    public Location settle(Location exact, double height) { return landing.settle(exact, height); }
    void handleSharedEvents(EventStages stages) { listener.handleSharedEvents(stages); }
    public void teleport(PlayerTeleportEvent event) { listener.teleport(event); }
    void handleBlockEvents(EventStages stages) { listener.handleBlockEvents(stages); }
    /** Internal, not API. */
    public String switchOf(String action) { return commands.switchOf(action); }
    /** Internal, not API. */
    public void say(CommandSender sender, String key, Object... args) { messages.say(sender, key, args); }
    /** Internal, not API. */
    public String sayText(CommandSender sender, String key, Object... args) { return messages.sayText(sender, key, args); }
    /** Internal, not API. */
    public void needs(CommandSender sender, String path) { messages.needs(sender, path); }
    /** Internal, not API. */
    public String plain(CommandSender sender, String key) { return messages.plain(sender, key); }
    /** A duration such as \"2m 5s\" in the viewer's language. Internal, not API. */
    public String duration(CommandSender viewer, long seconds) { return at.esoren.vystormportals.travel.internal.GateRules.time(seconds, lang, viewer); }
    /** Internal, not API. */
    public void actionBar(Player player, String key, Object... args) { messages.actionBar(player, key, args); }
    /** Internal, not API. */
    public List<String> complete(Player player, String... args) { return commands.complete(player, args); }
    /** Internal, not API. */
    public boolean offNow(String sub) { return commands.offNow(sub); }
    /** Internal, not API. */
    public void preference(Player player, String input) { commands.preference(player, input); }
    /** Internal, not API. */
    public void importHuskHomes(CommandSender sender) { commands.importHuskHomes(sender); }
    /** Internal, not API. */
    public void gates(java.util.function.Consumer<TravelGates> action, Player player) { commands.gates(action, player); }
    /** Internal, not API. */
    public void spawnCommand(Player player) { commands.spawnCommand(player); }
    /** {@code /rtp [class]} (1.35.0). Internal, not API. */
    public void rtpCommand(Player player, String className) { commands.rtpCommand(player, className); }
    /** The distance classes this player may use now (1.35.0). Internal, not API. */
    public List<String> rtpClasses(Player player) { return commands.rtpClasses(player); }
    /** Internal, not API. */
    public void setSpawnCommand(Player player, String point, String action) { commands.setSpawnCommand(player, point, action); }
    /** Internal, not API. */
    public void travelList(Player player, TravelGates.Kind kind) { menus.travelList(player, kind); }
    /** Internal, not API. */
    public void upgradeCommand(Player player, String word) { menus.upgradeCommand(player, word); }
    /** Internal, not API. */
    public void extrasCommand(CommandSender sender, String name, String change) { commands.extrasCommand(sender, name, change); }
}
