package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.DestinationChunks;
import at.esoren.vystormportals.portal.PortalFlags;
import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.portal.Regions;
import at.esoren.vystormportals.travel.internal.GateRules;
import at.esoren.vystormportals.travel.internal.TravelGate;
import at.esoren.vystormportals.travel.storage.GateUpgrades;
import at.esoren.vystormportals.travel.storage.PortalEnergy;
import at.esoren.vystormportals.travel.storage.SpawnPoints;
import at.esoren.vystormportals.travel.storage.TravelPoints;
import at.esoren.vystormportals.view.PortalView;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.io.IOException;
import java.util.*;
import java.util.function.LongSupplier;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

/**
 * Travel gates (1.21.0): {@code /home} and {@code /warp} open a door-sized 1x2x1 portal (in the wall ahead, else free standing) that shows
 * the destination through its near side. Walking into the space travels; after {@code lifetime-seconds} (default 10) the
 * gate breaks down. Home gates are only for their opener, warp gates also take everybody who may use the warp along.
 * Optional portal energy limits how often and how far players travel. Gates exist only in memory. Server thread. Internal, not API. */
public final class TravelGates {
    /** Internal, not API. */
    public enum Kind { HOME, WARP, SPAWN, RANDOM }

    /** travel-gates.* settings. Internal, not API. */
    public record Settings(boolean enabled, int lifetimeTicks, int maxHomes, boolean shareWarps, int cooldownTicks) {
        /** Internal, not API. */
        public static Settings read(ConfigurationSection c) {
            return new Settings(c.getBoolean("travel-gates.enabled", true),
                    Math.clamp(c.getInt("travel-gates.lifetime-seconds", 10), 3, 60) * 20,
                    Math.clamp(c.getInt("travel-gates.homes.max", 3), 0, 100),
                    c.getBoolean("travel-gates.warps.take-others-along", true),
                    Math.clamp(c.getInt("travel-gates.cooldown-seconds", 3), 0, 3600) * 20);
        }
    }

    /**
     * One end of a gate (1.29.0): its window ({@code shape}, null while the far end has no gate) and the place where
     * somebody who comes out at this end stands.
     */
    static final class End {
        volatile TravelGate shape; final TravelPoints.Point arrival;
        final Map<UUID, PortalView.Window> views = new java.util.concurrent.ConcurrentHashMap<>();
        End(TravelGate shape, TravelPoints.Point arrival) { this.shape = shape; this.arrival = arrival; }
    }

    /** A gate and one of its ends: 0 = where it was opened, 1 = at the home, warp or spawn. Internal, not API. */
    public record Side(Gate gate, int end) {
        End here() { return gate.ends[end]; }
        End other() { return gate.ends[1 - end]; }
    }

    /** A mob that hunted {@code player} when he walked into end {@code end} at tick {@code since}. */
    record Hunt(UUID player, int end, long since, boolean hunts) {}

    static final class Gate {
        final TravelGate shape; final UUID opener; final Kind kind; final String name; final TravelPoints.Point target;
        final ViewFrame exit; final long ready; volatile long expires; final double cost; volatile boolean used;
        /** 1.29.0: the gate where it was opened and its counterpart at the destination (placed once that is loaded). Internal, not API. */
        final End[] ends = new End[2];
        final TravelGate.Size size;
        volatile boolean farTried, announced;
        /** Folia (2026-12): the far end is being placed on its region's thread. */
        final java.util.concurrent.atomic.AtomicBoolean placing = new java.util.concurrent.atomic.AtomicBoolean();
        /** Ticks the gate took to form (for the growing outline). */
        int build;
        /** 1.35.0: the random teleport's model of the destination surface (empty for other gates) and its block displays. */
        volatile List<at.esoren.vystormportals.travel.internal.Diorama.Column> columns = List.of();
        final List<org.bukkit.entity.Entity> model = new java.util.concurrent.CopyOnWriteArrayList<>();
        /** Mobs that hunted a player when he walked in (mob -> the player and the end he took). */
        final Map<UUID, Hunt> hunters = new java.util.concurrent.ConcurrentHashMap<>();
        /** Players an area flag kept out of this gate, until this tick (area flags). */
        final Map<UUID, Long> deniedUntil = new java.util.concurrent.ConcurrentHashMap<>();
        /** Players and entities that went through end 0; only they (and the opener) may use the return end. */
        final Set<UUID> travellers = java.util.concurrent.ConcurrentHashMap.newKeySet();
        final Set<UUID> oneWayWarnings = java.util.concurrent.ConcurrentHashMap.newKeySet();
        Gate(TravelGate shape, UUID opener, Kind kind, String name, TravelPoints.Point target, long ready, long expires, double cost, TravelGate.Size size) {
            this.shape = shape; this.opener = opener; this.kind = kind; this.name = name; this.target = target;
            this.ready = ready; this.expires = expires; this.cost = cost; this.size = size;
            exit = TravelGate.exit(target.world(), target.x(), target.y(), target.z(), Float.isNaN(target.yaw()) ? 0 : target.yaw());
            Point3 front = shape.front();
            ends[0] = new End(shape, new TravelPoints.Point(shape.world(), front.x(), front.y(), front.z(), shape.frontYaw(), Float.NaN));
            ends[1] = new End(null, target);
        }
        Gate(TravelGate shape, UUID opener, Kind kind, String name, TravelPoints.Point target, long expires, double cost) {
            this(shape, opener, kind, name, target, 0, expires, cost, TravelGate.Size.DOOR);
        }
        /** What the window of end {@code end} looks at: a frame just behind the place where the way leads. Internal, not API. */
        ViewFrame exitFrame(int end) {
            TravelPoints.Point a = ends[1 - end].arrival;
            TravelGate s = ends[end].shape;
            boolean upright = s != null && !s.floor();
            return TravelGate.exit(a.world(), a.x(), a.y(), a.z(), Float.isNaN(a.yaw()) ? 0 : a.yaw(), upright ? s.width() / 2.0 : .5, upright ? s.height() : TravelGate.HEIGHT);
        }
    }

    static final double VIEW_RANGE = 12;
    /** Mobs that hunt a player within this many blocks follow him through his gate (1.29.0). */
    static final double HUNT_RANGE = 24;
    final PortalsPlugin plugin;
    final DestinationChunks chunks;
    final TravelPoints points;
    final PortalEnergy energy;
    final SpawnPoints spawns;
    final LongSupplier clock;
    volatile Settings settings;
    /** Open gates in the order they were opened; Folia (2026-12): changed under its lock, read through {@link #all()}. */
    final Map<UUID, Gate> gates = Collections.synchronizedMap(new LinkedHashMap<>());
    final Map<UUID, Long> cooldown = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<UUID, Long> blocked = new java.util.concurrent.ConcurrentHashMap<>();
    /** Players and entities that came out at a gate end and have not left it yet: they do not travel back at once. */
    final Map<UUID, End> inside = new java.util.concurrent.ConcurrentHashMap<>();
    /** Last tick an entity (not a player) was seen in a gate end; it is let out of {@link #inside} once it is gone. */
    final Map<UUID, Long> seenAt = new java.util.concurrent.ConcurrentHashMap<>();
    final GateUpgrades upgrades;
    volatile long tick;

    /** The open gates now, in the order they were opened (a copy). */
    List<Gate> all() { synchronized (gates) { return List.copyOf(gates.values()); } }

    /** Folia (2026-12): where work about a place or an entity runs (at once on Paper). */
    Regions regions() { return Regions.or(plugin.regions()); }

    /** Internal, not API. */
    public TravelGates(PortalsPlugin plugin, DestinationChunks chunks, LongSupplier clock) {
        this.plugin = plugin; this.chunks = chunks; this.clock = clock;
        settings = Settings.read(plugin.getConfig());
        upgrades = new GateUpgrades(plugin.getDataFolder().toPath().resolve("upgrades.yml"), GateUpgrades.Rules.read(plugin.getConfig()), plugin.core().data().files(), plugin.core().data().yaml());
        points = new TravelPoints(plugin.getDataFolder().toPath().resolve("travel.yml"), plugin.core().data().files(), plugin.core().data().yaml());
        energy = new PortalEnergy(plugin.getDataFolder().toPath().resolve("energy.yml"), PortalEnergy.Rules.read(plugin.getConfig()), plugin.core().data().files(), plugin.core().data().yaml());
        spawns = new SpawnPoints(plugin.getDataFolder().toPath().resolve("spawn.yml"), plugin.core().data().files(), plugin.core().data().yaml());
        random.reload();
    }

    /** Internal, not API. */
    public boolean enabled() { return settings.enabled(); }

    /** The reload hook (1.24.0): new settings and energy rules; open gates finish their lifetime. Internal, not API. */
    public void reload() {
        settings = Settings.read(plugin.getConfig());
        energy.rules(PortalEnergy.Rules.read(plugin.getConfig()));
        upgrades.rules(GateUpgrades.Rules.read(plugin.getConfig()));
        random.reload();
        for (Gate gate : all()) if (switchedOff(gate)) breakDown(gate, plugin.getServer().getWorld(gate.shape.world()));
    }
    /** Internal, not API. */
    public GateUpgrades upgrades() { return upgrades; }

    /** Why the player may not use gate upgrades now, or null. Internal, not API. */
    public Msg upgradeRefusal(Player player) {
        if (!upgrades.rules().enabled()) return new Msg(false, PortalSwitches.OFF);
        if (!settings.enabled() && !PortalSwitches.spawn(plugin.getConfig())) return new Msg(false, PortalSwitches.OFF);
        if (!player.hasPermission("vystormportals.upgrades")) return new Msg(false, "denied");
        return null;
    }

    /** Buys the next level of a track for experience levels (1.29.0); the answer is the chat line or the menu status. Internal, not API. */
    public Msg upgradeMsg(Player player, GateUpgrades.Track track) {
        Msg refused = upgradeRefusal(player);
        if (refused != null) return refused;
        if (track == GateUpgrades.Track.SIZE && doorLook()) return new Msg(false, PortalSwitches.OFF);
        GateUpgrades.Rules rules = upgrades.rules();
        int before = upgrades.level(player.getUniqueId(), track);
        boolean free = player.getGameMode() == GameMode.CREATIVE;
        GateUpgrades.Outcome outcome = upgrades.buy(player.getUniqueId(), track, free ? Integer.MAX_VALUE : player.getLevel(),
                cost -> { if (!free) player.giveExpLevels(-cost); });
        String label = plugin.plain(player, "upgrade.track-" + track.key);
        return switch (outcome) {
            case BOUGHT -> {
                player.playSound(player.getLocation(), "minecraft:entity.player.levelup", 0.6f, 1.4f);
                yield new Msg(true, "upgrade.bought", label, rules.value(track, before + 1), free ? 0 : rules.cost(track, before + 1));
            }
            case MAXED -> new Msg(false, "upgrade.maxed", label);
            case TOO_FEW_LEVELS -> new Msg(false, "upgrade.too-few", label, rules.cost(track, before + 1), player.getLevel());
            case OFF -> new Msg(false, PortalSwitches.OFF);
            case FAILED -> new Msg(false, "failed");
        };
    }
    /** Internal, not API. */
    public void upgrade(Player player, GateUpgrades.Track track) { say(player, upgradeMsg(player, track)); }

    /** Internal, not API. */
    public TravelPoints points() { return points; }
    /** Internal, not API. */
    public PortalEnergy.Rules energyRules() { return energy.rules(); }
    /** Current portal energy of a player (recharge computed on the fly). Server thread. Internal, not API. */
    public double energyNow(UUID player) { return energy.current(player, clock.getAsLong()); }
    /** Internal, not API. */
    public Collection<Gate> gates() { return all(); }

    /**
     * The answer of a set or delete action (1.27.0): the language key with its {0}, {1} values. The commands send it as
     * the chat line, the homes and warps menu shows it as its status, so both run the same checks. Internal, not API. */
    public record Msg(boolean ok, String key, Object... args) {}

    void say(Player player, Msg msg) { plugin.say(player, msg.key(), msg.args()); }

    /** Internal, not API. */
    public static TravelPoints.Point here(Player player) {
        Location l = player.getLocation();
        return new TravelPoints.Point(player.getWorld().getUID(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
    }

    // ---- spawn (1.28.0) ---------------------------------------------------------------------------------------------

    SpawnPoints spawns() { return spawns; }

    /** Why the player may not use the spawn part now, or null. Spawn does not need travel-gates.enabled. Internal, not API. */
    public Msg spawnRefusal(Player player, String permission) {
        if (!PortalSwitches.spawn(plugin.getConfig())) return new Msg(false, PortalSwitches.OFF);
        if (!player.hasPermission(permission)) return new Msg(false, "denied");
        return null;
    }

    /** {@code /spawn}: a gate (spawn.use-gate) or the teleport at once to the spawn of the player's scope. Internal, not API. */
    public void spawn(Player player) {
        Msg refused = spawnRefusal(player, "vystormportals.spawn");
        if (refused != null) { say(player, refused); return; }
        if (!mayStart(player)) return;
        TravelPoints.Point point = spawnPoint(player.getWorld());
        if (point == null) { plugin.say(player, "unavailable"); return; }
        var c = plugin.getConfig();
        opening.open(player, Kind.SPAWN, "spawn", point, c.getBoolean("spawn.use-gate", true), c.getBoolean("spawn.energy", true));
    }

    boolean mayStart(Player player) {
        return plugin.flags.allowed(PortalFlags.Key.COMMANDS, player, player.getLocation(), true);
    }

    /**
     * The join switches (all off by default): spawn.on-first-join for a player who never played here (first-join spawn
     * when set), spawn.on-join for every join. Returns the exact place, or null. No gate, no energy, no cooldown. Internal, not API. */
    public Location joinSpawn(Player player, boolean firstJoin) {
        var c = plugin.getConfig();
        if (!PortalSwitches.spawn(c)) return null;
        boolean onFirst = PortalSwitches.onOff(c, "spawn.on-first-join"), onJoin = PortalSwitches.onOff(c, "spawn.on-join");
        if (!(onJoin || firstJoin && onFirst)) return null;
        World world = player.getWorld();
        return location(GateRules.joinTarget(true, onFirst, onJoin, firstJoin, firstJoin && onFirst ? firstSpawnPoint(world) : java.util.Optional.empty(), () -> spawnPoint(world)));
    }

    /** spawn.on-respawn: where a player without a bed or respawn anchor respawns, or null to keep vanilla's place. Internal, not API. */
    public Location respawnSpawn(World respawnWorld, boolean bedOrAnchor) {
        var c = plugin.getConfig();
        if (bedOrAnchor || !PortalSwitches.spawn(c) || !PortalSwitches.onOff(c, "spawn.on-respawn") || respawnWorld == null) return null;
        return location(spawnPoint(respawnWorld));
    }

    /** The stored point; a NaN yaw or pitch stays NaN (the caller keeps the player's own view then). */
    private Location location(TravelPoints.Point p) {
        World world = p == null ? null : plugin.getServer().getWorld(p.world());
        return world == null ? null : new Location(world, p.x(), p.y(), p.z(), p.yaw(), p.pitch());
    }

    // ---- runtime --------------------------------------------------------------------------------------------------

    /** Every tick: forming, expiry, outline particles, destination chunks, entities and the energy file. Internal, not API. */
    public void tick(long now) {
        tick = now;
        for (Gate gate : all()) {
            World world = plugin.getServer().getWorld(gate.shape.world());
            if (world == null || now >= gate.expires || switchedOff(gate)) { breakDown(gate, world); continue; }
            chunks.touch(gate.exit, now);
            if (now < gate.ready) { windows.forming(gate, world, now); continue; }
            if (!gate.announced) opening.ready(gate, world);
            opening.placeFar(gate);
            if (gate.ends[1].shape != null) chunks.touch(gate.exitFrame(1), now);
            long left = gate.expires - now;
            if (now % 5 == 0 || (left < 60 && now % 2 == 0)) {
                Particle particle = left < 60 ? Particle.SMOKE : Particle.PORTAL;
                for (End end : gate.ends) windows.outline(gate, end, particle, end.shape == null ? List.of() : end.shape.edges(5));
            }
            if (left % 20 == 0) {
                Player opener = plugin.getServer().getPlayer(gate.opener);
                if (left <= 60) {
                    if (opener != null) regions().with(opener, () -> plugin.actionBar(opener, "gate.closing", left / 20));
                    for (UUID id : gate.travellers) {
                        if (id.equals(gate.opener)) continue;
                        Player visitor = plugin.getServer().getPlayer(id);
                        if (visitor != null) regions().with(visitor, () -> plugin.actionBar(visitor,"gate.closing",left / 20));
                    }
                }
            }
        }
        if (!gates.isEmpty() && plugin.getConfig().getBoolean("travel-gates.entities", true) && plugin.retry("Gate entity travel",now)) {
            try { entities.entities(now); plugin.recovered("Gate entity travel"); }
            catch (RuntimeException failure) { plugin.failed("Gate entity travel",now,failure); }
        }
        if (now % 200 == 0) {
            cooldown.entrySet().removeIf(e -> e.getValue() <= now); blocked.entrySet().removeIf(e -> e.getValue() <= now);
            random.prune(now);
            seenAt.entrySet().removeIf(e -> e.getValue() < now - 200);
            if (gates.isEmpty()) inside.clear();
        }
        if (now % 100 == 0 && energy.dirty()) {
            try { energy.flush(clock.getAsLong()); }
            catch (IOException failure) { plugin.getLogger().warning("Cannot save energy.yml: " + failure.getMessage()); }
        }
    }

    /** A switch turned off by a reload closes the gates it covers (spawn gates follow the spawn switch). */
    private boolean switchedOff(Gate gate) {
        if (gate.kind == Kind.RANDOM) return !PortalSwitches.on(plugin.getConfig(), PortalSwitches.RANDOM);
        return gate.kind == Kind.SPAWN ? !PortalSwitches.spawn(plugin.getConfig()) : !settings.enabled()
                || !PortalSwitches.on(plugin.getConfig(), gate.kind == Kind.HOME ? PortalSwitches.HOMES : PortalSwitches.WARPS);
    }

    private void breakDown(Gate gate, World world) {
        gates.remove(gate.opener, gate);
        plugin.recovered("Gate preview " + gate.opener);
        windows.closeViews(gate);
        models.remove(gate);
        for (End end : gate.ends) {
            if (end.shape == null) continue;
            World at = plugin.getServer().getWorld(end.shape.world());
            Point3 c = end.shape.centre();
            if (at == null || !at.isChunkLoaded((int) Math.floor(c.x()) >> 4, (int) Math.floor(c.z()) >> 4)) continue;
            Location where = new Location(at, c.x(), c.y(), c.z());
            int index = end == gate.ends[0] ? 0 : 1;
            for (Player viewer : at.getPlayers()) regions().with(viewer, () -> {
                if (viewer.getWorld() != at || !mayEnter(viewer,gate,index) || viewer.getLocation().distanceSquared(where) > 48 * 48) return;
                if (PortalsPlugin.effect(viewer,"particles")) {
                    viewer.spawnParticle(Particle.SMOKE, where, 40, 0.6, 0.6, 0.6, 0.02);
                    viewer.spawnParticle(Particle.REVERSE_PORTAL, where, 40, 0.5, 0.5, 0.5, 0.2);
                }
                if (PortalsPlugin.effect(viewer,"sound")) viewer.playSound(where, "minecraft:block.respawn_anchor.deplete", 0.7f, 1.2f);
            });
        }
        if (!gate.used && gate.cost > 0) {
            try { energy.refund(gate.opener, gate.cost, clock.getAsLong()); }
            catch (IOException failure) { plugin.getLogger().warning("Cannot save energy.yml: " + failure.getMessage()); }
            Player opener = plugin.getServer().getPlayer(gate.opener);
            if (opener != null) regions().with(opener, () -> plugin.say(opener, "gate.refunded", (long) gate.cost));
        }
    }

    /** Closes the player's own gate (on quit or a new gate). Internal, not API. */
    public void close(UUID opener, boolean effects) {
        random.cancel(opener);
        Gate gate = gates.get(opener);
        if (gate == null) return;
        if (effects) breakDown(gate, plugin.getServer().getWorld(gate.shape.world()));
        else { gates.remove(opener); windows.closeViews(gate); models.remove(gate); }
    }

    /**
     * Whether the player may use this end: end 0 as before; the return end only the opener and who came through end 0
     * (a stranger at the warp or spawn point must not end up at the opener's base).
     */
    boolean mayEnter(Player player, Gate gate, int end) {
        if (end == 1) return player.getUniqueId().equals(gate.opener) || gate.travellers.contains(player.getUniqueId());
        return mayEnter(player, gate);
    }

    boolean mayEnter(Player player, Gate gate) {
        if (player.getUniqueId().equals(gate.opener)) return true;
        if (gate.kind == Kind.SPAWN) return plugin.getConfig().getBoolean("spawn.take-others-along", true) && spawnRefusal(player, "vystormportals.spawn") == null;
        if (gate.kind == Kind.RANDOM) {
            // review fix: a follower needs the class's own permission too
            var spot = random.settings.classes().get(gate.name);
            return random.settings.takeOthersAlong() && player.hasPermission("vystormportals.rtp") && spot != null && RandomTeleport.permitted(player, spot);
        }
        return gate.kind == Kind.WARP && settings.shareWarps() && mayUseWarp(player, gate.name);
    }

    /** Internal, not API. */
    public void shutdown() {
        random.cancelAll();
        for (Gate gate : all()) {
            windows.closeViews(gate);
            models.remove(gate);
            if (!gate.used && gate.cost > 0) try { energy.refund(gate.opener, gate.cost, clock.getAsLong()); } catch (IOException ignored) { }
        }
        gates.clear();
        inside.clear();
        try { energy.flush(clock.getAsLong()); }
        catch (IOException failure) { plugin.getLogger().warning("Cannot save energy.yml: " + failure.getMessage()); }
    }

    final GateSpawn spawnLocations = new GateSpawn(this);
    final GateOpening opening = new GateOpening(this);
    final GateViews windows = new GateViews(this);
    final GateEntities entities = new GateEntities(this);
    final GatePassage passage = new GatePassage(this);
    final GateDestinations destinations = new GateDestinations(this);
    final RandomTeleport random = new RandomTeleport(this);
    final GateModels models = new GateModels(this);

    /** {@code /rtp [class]} (1.35.0). Internal, not API. */
    public void rtp(Player player, String className) { random.start(player, className); }
    /** The distance classes this player may use, for completion and the menu (1.35.0). Internal, not API. */
    public List<String> rtpClasses(Player player) { return random.classNames(player); }
    /** Why the player may not use the random teleport at all now, or null (1.35.0). Internal, not API. */
    public Msg rtpRefusal(Player player) { return random.partRefusal(player); }
    /** The distance class (1.35.0), or null. Internal, not API. */
    public at.esoren.vystormportals.travel.internal.RtpClasses.Spot rtpClass(String name) { return random.settings.classes().get(name); }

    /** Internal, not API. */
    public int maxHomes(Player player) { return destinations.maxHomes(player); }
    /** Internal, not API. */
    public void home(Player player, String name) { destinations.home(player, name); }
    /** Internal, not API. */
    public void setHome(Player player, String name) { destinations.setHome(player, name); }
    /** Internal, not API. */
    public Msg setHomeMsg(Player player, String name) { return destinations.setHomeMsg(player, name); }
    /** Internal, not API. */
    public void deleteHome(Player player, String name) { destinations.deleteHome(player, name); }
    /** Internal, not API. */
    public Msg deleteHomeMsg(Player player, String name) { return destinations.deleteHomeMsg(player, name); }
    /** Internal, not API. */
    public void homes(Player player) { destinations.homes(player); }
    /** Internal, not API. */
    public void warp(Player player, String name) { destinations.warp(player, name); }
    /** Internal, not API. */
    public boolean mayUseWarp(Player player, String name) { return destinations.mayUseWarp(player, name); }
    /** Internal, not API. */
    public void setWarp(Player player, String name) { destinations.setWarp(player, name); }
    /** Internal, not API. */
    public Msg setWarpMsg(Player player, String name) { return destinations.setWarpMsg(player, name); }
    /** Internal, not API. */
    public void deleteWarp(Player player, String name) { destinations.deleteWarp(player, name); }
    /** Internal, not API. */
    public Msg deleteWarpMsg(Player player, String name) { return destinations.deleteWarpMsg(player, name); }
    /** Internal, not API. */
    public void warps(Player player) { destinations.warps(player); }
    /** Internal, not API. */
    public void energy(Player player) { destinations.energy(player); }
    /** Internal, not API. */
    public List<String> homeNames(Player player) { return destinations.homeNames(player); }
    /** Internal, not API. */
    public List<String> warpNames(Player player) { return destinations.warpNames(player); }
    /** Internal, not API. */
    public String describe(TravelPoints.Point point) { return destinations.describe(point); }
    /** Internal, not API. */
    public void requestSet(Player player, Kind kind, String name, Runnable done) { destinations.requestSet(player, kind, name, done); }
    /** Internal, not API. */
    public Msg setSpawnMsg(Player player) { return spawnLocations.setSpawnMsg(player); }
    /** Internal, not API. */
    public Msg setSpawnMsg(Player player, SpawnPoints.Kind kind) { return spawnLocations.setSpawnMsg(player, kind); }
    /** Internal, not API. */
    public Msg clearFirstSpawnMsg(Player player) { return spawnLocations.clearFirstSpawnMsg(player); }
    /** Internal, not API. */
    public boolean firstSpawnSet(World world) { return spawnLocations.firstSpawnSet(world); }
    /** Internal, not API. */
    public TravelPoints.Point spawnPoint(World current) { return spawnLocations.spawnPoint(current); }
    /** Internal, not API. */
    public java.util.Optional<TravelPoints.Point> firstSpawnPoint(World current) { return spawnLocations.firstSpawnPoint(current); }
    /** Internal, not API. */
    public Side nearest(Player player, Point3 eye) { return windows.nearest(player, eye); }
    /** Internal, not API. */
    public void show(Player player, Side side, Point3 eye, long now) { windows.show(player, side, eye, now); }
    /** Internal, not API. */
    public boolean doorLook() { return windows.doorLook(); }
    /** Internal, not API. */
    public void release(UUID viewer) { windows.release(viewer); }
    /** Internal, not API. */
    public boolean covers(UUID viewer, BlockPosition position) { return windows.covers(viewer, position); }
    /** Internal, not API. */
    public boolean enter(Player player, Location to) { return passage.enter(player, to); }
}
