package at.esoren.vystormportals;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import Vystorm.vystorm_core.visual.Visuals;
import java.io.IOException;
import java.util.*;
import java.util.function.LongSupplier;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.Vector;

/**
 * Travel gates (1.21.0): {@code /home} and {@code /warp} open a door-sized 1x2x1 portal (in the wall ahead, else free standing) that shows
 * the destination through its near side. Walking into the space travels; after {@code lifetime-seconds} (default 10) the
 * gate breaks down. Home gates are only for their opener, warp gates also take everybody who may use the warp along.
 * Optional portal energy limits how often and how far players travel. Gates exist only in memory. Server thread.
 */
final class TravelGates {
    enum Kind { HOME, WARP, SPAWN }

    /** travel-gates.* settings. */
    record Settings(boolean enabled, int lifetimeTicks, int maxHomes, boolean shareWarps, int cooldownTicks) {
        static Settings read(ConfigurationSection c) {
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

    /** A gate and one of its ends: 0 = where it was opened, 1 = at the home, warp or spawn. */
    record Side(Gate gate, int end) {
        End here() { return gate.ends[end]; }
        End other() { return gate.ends[1 - end]; }
    }

    /** A mob that hunted {@code player} when he walked into end {@code end} at tick {@code since}. */
    record Hunt(UUID player, int end, long since, boolean hunts) {}

    static final class Gate {
        final TravelGate shape; final UUID opener; final Kind kind; final String name; final TravelPoints.Point target;
        final ViewFrame exit; final long ready; volatile long expires; final double cost; volatile boolean used;
        /** 1.29.0: the gate where it was opened and its counterpart at the destination (placed once that is loaded). */
        final End[] ends = new End[2];
        final TravelGate.Size size;
        volatile boolean farTried, announced;
        /** Folia (2026-12): the far end is being placed on its region's thread. */
        final java.util.concurrent.atomic.AtomicBoolean placing = new java.util.concurrent.atomic.AtomicBoolean();
        /** Ticks the gate took to form (for the growing outline). */
        int build;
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
        /** What the window of end {@code end} looks at: a frame just behind the place where the way leads. */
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
    private final PortalsPlugin plugin;
    private final DestinationChunks chunks;
    private final TravelPoints points;
    private final PortalEnergy energy;
    private final SpawnPoints spawns;
    private final LongSupplier clock;
    private volatile Settings settings;
    /** Open gates in the order they were opened; Folia (2026-12): changed under its lock, read through {@link #all()}. */
    private final Map<UUID, Gate> gates = Collections.synchronizedMap(new LinkedHashMap<>());
    private final Map<UUID, Long> cooldown = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> blocked = new java.util.concurrent.ConcurrentHashMap<>();
    /** Players and entities that came out at a gate end and have not left it yet: they do not travel back at once. */
    private final Map<UUID, End> inside = new java.util.concurrent.ConcurrentHashMap<>();
    /** Last tick an entity (not a player) was seen in a gate end; it is let out of {@link #inside} once it is gone. */
    private final Map<UUID, Long> seenAt = new java.util.concurrent.ConcurrentHashMap<>();
    private final GateUpgrades upgrades;
    private volatile long tick;

    /** The open gates now, in the order they were opened (a copy). */
    private List<Gate> all() { synchronized (gates) { return List.copyOf(gates.values()); } }

    /** Folia (2026-12): where work about a place or an entity runs (at once on Paper). */
    private Regions regions() { return Regions.or(plugin.regions()); }

    TravelGates(PortalsPlugin plugin, DestinationChunks chunks, LongSupplier clock) {
        this.plugin = plugin; this.chunks = chunks; this.clock = clock;
        settings = Settings.read(plugin.getConfig());
        upgrades = new GateUpgrades(plugin.getDataFolder().toPath().resolve("upgrades.yml"), GateUpgrades.Rules.read(plugin.getConfig()), plugin.core().data().files());
        points = new TravelPoints(plugin.getDataFolder().toPath().resolve("travel.yml"), plugin.core().data().files());
        energy = new PortalEnergy(plugin.getDataFolder().toPath().resolve("energy.yml"), PortalEnergy.Rules.read(plugin.getConfig()), plugin.core().data().files());
        spawns = new SpawnPoints(plugin.getDataFolder().toPath().resolve("spawn.yml"), plugin.core().data().files());
    }

    boolean enabled() { return settings.enabled(); }

    /** The reload hook (1.24.0): new settings and energy rules; open gates finish their lifetime. */
    void reload() {
        settings = Settings.read(plugin.getConfig());
        energy.rules(PortalEnergy.Rules.read(plugin.getConfig()));
        upgrades.rules(GateUpgrades.Rules.read(plugin.getConfig()));
        for (Gate gate : all()) if (switchedOff(gate)) breakDown(gate, plugin.getServer().getWorld(gate.shape.world()));
    }
    GateUpgrades upgrades() { return upgrades; }

    /** Why the player may not use gate upgrades now, or null. */
    Msg upgradeRefusal(Player player) {
        if (!upgrades.rules().enabled()) return new Msg(false, PortalSwitches.OFF);
        if (!settings.enabled() && !PortalSwitches.spawn(plugin.getConfig())) return new Msg(false, PortalSwitches.OFF);
        if (!player.hasPermission("vystormportals.upgrades")) return new Msg(false, "denied");
        return null;
    }

    /** Buys the next level of a track for experience levels (1.29.0); the answer is the chat line or the menu status. */
    Msg upgradeMsg(Player player, GateUpgrades.Track track) {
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
    void upgrade(Player player, GateUpgrades.Track track) { say(player, upgradeMsg(player, track)); }

    TravelPoints points() { return points; }
    PortalEnergy.Rules energyRules() { return energy.rules(); }
    /** Current portal energy of a player (recharge computed on the fly). Server thread. */
    double energyNow(UUID player) { return energy.current(player, clock.getAsLong()); }
    Collection<Gate> gates() { return all(); }

    /** Homes a player may have: the highest vystormportals.homes.N permission (1..100), else travel-gates.homes.max. */
    int maxHomes(Player player) {
        int best = settings.maxHomes();
        for (int n = 100; n > best; n--) if (player.hasPermission("vystormportals.homes." + n)) return n;
        return best;
    }

    // ---- commands -------------------------------------------------------------------------------------------------

    void home(Player player, String name) {
        if (!check(player, "vystormportals.home")) return;
        if (!mayStart(player)) return;
        SortedMap<String, TravelPoints.Point> mine = points.homes(player.getUniqueId());
        if (mine.isEmpty()) { plugin.say(player, "gate.no-homes"); return; }
        if (name == null) {
            for (String tag : player.getScoreboardTags()) {
                if (tag.startsWith("vportal.home.") && mine.containsKey(tag.substring("vportal.home.".length()))) {
                    name = tag.substring("vportal.home.".length());
                    break;
                }
            }
        }
        if (name == null && mine.size() > 1 && !mine.containsKey("home")) { homes(player); return; }
        String key = name == null ? (mine.containsKey("home") ? "home" : mine.firstKey()) : name.toLowerCase(Locale.ROOT);
        TravelPoints.Point point = mine.get(key);
        if (point == null) { plugin.say(player, "gate.unknown-home", key); return; }
        open(player, Kind.HOME, key, point);
    }

    /**
     * The answer of a set or delete action (1.27.0): the language key with its {0}, {1} values. The commands send it as
     * the chat line, the homes and warps menu shows it as its status, so both run the same checks.
     */
    record Msg(boolean ok, String key, Object... args) {}

    private void say(Player player, Msg msg) { plugin.say(player, msg.key(), msg.args()); }

    void setHome(Player player, String name) { requestSet(player,Kind.HOME,name,()->{}); }

    Msg setHomeMsg(Player player, String name) { return setHomeMsg(player,name,null); }
    private Msg setHomeMsg(Player player, String name, TravelPoints.Point proposed) {
        Msg refused = refusal(player, "vystormportals.home");
        if (refused != null) return refused;
        String key = name == null ? "home" : name.toLowerCase(Locale.ROOT);
        if (!TravelPoints.validName(key)) return new Msg(false, "gate.invalid-name");
        SortedMap<String, TravelPoints.Point> mine = points.homes(player.getUniqueId());
        int max = maxHomes(player);
        if (!mine.containsKey(key) && mine.size() >= max) return new Msg(false, "gate.home-limit", max);
        TravelPoints.Point destination = proposed == null ? here(player) : proposed;
        Msg unsafe = plugin.standingRoom(destination, player.getHeight());
        if (unsafe != null) return unsafe;
        try { points.setHome(player.getUniqueId(), key, destination); return new Msg(true, "gate.home-set", key); }
        catch (IOException failure) { plugin.getLogger().warning("Cannot save travel.yml: " + failure.getMessage()); return new Msg(false, "failed"); }
    }

    void deleteHome(Player player, String name) { say(player, deleteHomeMsg(player, name)); }

    Msg deleteHomeMsg(Player player, String name) {
        Msg refused = refusal(player, "vystormportals.home");
        if (refused != null) return refused;
        try {
            if (points.deleteHome(player.getUniqueId(), name.toLowerCase(Locale.ROOT))) return new Msg(true, "gate.home-deleted", name);
            return new Msg(false, "gate.unknown-home", name);
        } catch (IOException failure) { return new Msg(false, "failed"); }
    }

    void homes(Player player) {
        if (!check(player, "vystormportals.home")) return;
        Set<String> mine = points.homes(player.getUniqueId()).keySet();
        if (mine.isEmpty()) plugin.say(player, "gate.no-homes");
        else plugin.say(player, "gate.homes", String.join(", ", mine), mine.size(), maxHomes(player));
    }

    void warp(Player player, String name) {
        if (!check(player, "vystormportals.warp")) return;
        if (!mayStart(player)) return;
        String key = name.toLowerCase(Locale.ROOT);
        TravelPoints.Point point = points.warps().get(key);
        if (point == null || !mayUseWarp(player, key)) { plugin.say(player, "gate.unknown-warp", key); return; }
        open(player, Kind.WARP, key, point);
    }

    boolean mayUseWarp(Player player, String name) {
        return player.hasPermission("vystormportals.warp") && (player.hasPermission("vystormportals.warp.*")
                || player.hasPermission("vystormportals.warp." + name) || !permissionPerWarp());
    }

    private boolean permissionPerWarp() { return plugin.getConfig().getBoolean("travel-gates.warps.permission-per-warp", false); }

    void setWarp(Player player, String name) { requestSet(player,Kind.WARP,name,()->{}); }

    Msg setWarpMsg(Player player, String name) { return setWarpMsg(player,name,null); }
    private Msg setWarpMsg(Player player, String name, TravelPoints.Point proposed) {
        Msg refused = refusal(player, "vystormportals.warp.manage");
        if (refused != null) return refused;
        String key = name.toLowerCase(Locale.ROOT);
        if (!TravelPoints.validName(key)) return new Msg(false, "gate.invalid-name");
        TravelPoints.Point destination = proposed == null ? here(player) : proposed;
        Msg unsafe = plugin.standingRoom(destination, player.getHeight());
        if (unsafe != null) return unsafe;
        try { points.setWarp(key, destination); return new Msg(true, "gate.warp-set", key); }
        catch (IOException failure) { return new Msg(false, "failed"); }
    }

    void deleteWarp(Player player, String name) { say(player, deleteWarpMsg(player, name)); }

    Msg deleteWarpMsg(Player player, String name) {
        Msg refused = refusal(player, "vystormportals.warp.manage");
        if (refused != null) return refused;
        try {
            if (points.deleteWarp(name.toLowerCase(Locale.ROOT))) return new Msg(true, "gate.warp-deleted", name);
            return new Msg(false, "gate.unknown-warp", name);
        } catch (IOException failure) { return new Msg(false, "failed"); }
    }

    void warps(Player player) {
        if (!check(player, "vystormportals.warp")) return;
        List<String> list = points.warps().keySet().stream().filter(w -> mayUseWarp(player, w)).toList();
        if (list.isEmpty()) plugin.say(player, "gate.no-warps");
        else plugin.say(player, "gate.warps", String.join(", ", list));
    }

    void energy(Player player) {
        PortalEnergy.Rules rules = energy.rules();
        if (!rules.enabled()) { plugin.say(player, PortalSwitches.OFF); return; }
        if (!settings.enabled()) { plugin.needs(player, PortalSwitches.TRAVEL_GATES); return; }
        double value = energy.current(player.getUniqueId(), clock.getAsLong());
        long full = rules.secondsUntil(value, rules.max());
        plugin.say(player, "gate.energy", (long) Math.floor(value), (long) rules.max(), time(full));
    }

    List<String> homeNames(Player player) { return List.copyOf(points.homes(player.getUniqueId()).keySet()); }
    List<String> warpNames(Player player) { return points.warps().keySet().stream().filter(w -> mayUseWarp(player, w)).toList(); }

    private boolean check(Player player, String permission) {
        Msg refused = refusal(player, permission);
        if (refused != null) say(player, refused);
        return refused == null;
    }

    /** Why the player may not use the part of {@code permission} now, or null when they may. */
    private Msg refusal(Player player, String permission) {
        // travel-gates.homes.enabled / travel-gates.warps.enabled (1.24.0): homes and warps can be switched apart
        String part = permission.startsWith("vystormportals.home") ? PortalSwitches.HOMES : PortalSwitches.WARPS;
        if (!PortalSwitches.on(plugin.getConfig(), part)) return new Msg(false, PortalSwitches.OFF);
        if (!settings.enabled()) return new Msg(false, PortalSwitches.NEEDS,
                plugin.plain(player, PortalSwitches.labelKey(PortalSwitches.TRAVEL_GATES)), PortalSwitches.TRAVEL_GATES);
        if (!player.hasPermission(permission)) return new Msg(false, "denied");
        return null;
    }

    String describe(TravelPoints.Point point) {
        World world=plugin.getServer().getWorld(point.world());
        return String.format(Locale.ROOT,"%s (%.2f, %.2f, %.2f)",world==null?point.world():world.getName(),point.x(),point.y(),point.z());
    }

    private TravelPoints.Point saved(Player player, Kind kind, String key) {
        return kind==Kind.HOME ? points.homes(player.getUniqueId()).get(key) : points.warps().get(key);
    }

    void requestSet(Player player, Kind kind, String name, Runnable done) {
        String key=name==null?"home":name.toLowerCase(Locale.ROOT);
        Msg denied=refusal(player,kind==Kind.HOME?"vystormportals.home":"vystormportals.warp.manage");
        if(denied!=null) {say(player,denied);done.run();return;}
        TravelPoints.Point old=saved(player,kind,key);
        TravelPoints.Point proposed=here(player);
        Runnable save=()->{
            if(java.util.Objects.equals(old,saved(player,kind,key))) {
                say(player,kind==Kind.HOME?setHomeMsg(player,key,proposed):setWarpMsg(player,key,proposed));
            } else plugin.say(player,"qol.changed");
            done.run();
        };
        if(old==null) save.run();
        else plugin.confirm(player,kind==Kind.HOME?"travel.set-home":"travel.set-warp",key+"\n"+describe(old)+" → "+describe(proposed),save,done);
    }

    static TravelPoints.Point here(Player player) {
        Location l = player.getLocation();
        return new TravelPoints.Point(player.getWorld().getUID(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
    }

    static String time(long seconds) {
        if (seconds < 0) return "-";
        return seconds >= 60 ? (seconds / 60) + "m " + (seconds % 60) + "s" : seconds + "s";
    }

    // ---- opening --------------------------------------------------------------------------------------------------

    /** Opens a gate for the player; replaces their previous gate. */
    void open(Player player, Kind kind, String name, TravelPoints.Point target) { open(player, kind, name, target, true, true); }

    /**
     * Opens a gate for the player (replacing their previous gate), or with {@code gate = false} (spawn.use-gate off)
     * travels at once; both with the same cooldown and, when {@code charge}, the same portal energy.
     */
    void open(Player player, Kind kind, String name, TravelPoints.Point target, boolean gateWanted, boolean charge) {
        World destination = plugin.getServer().getWorld(target.world());
        if (destination == null) { plugin.say(player, "unavailable"); return; }
        if (player.isInsideVehicle()) { plugin.say(player, "gate.vehicle"); return; }
        long wait = cooldown.getOrDefault(player.getUniqueId(), 0L) - tick;
        if (wait > 0 && !player.hasPermission("vystormportals.energy.bypass")) { plugin.say(player, "gate.cooldown", (wait + 19) / 20); return; }
        if (!gateWanted) { direct(player, target, charge); return; }
        TravelGate shape = place(player);
        if (shape == null) { plugin.say(player, "gate.no-room"); return; }
        Gate previous = gates.get(player.getUniqueId());
        double credit = previous != null && !previous.used ? previous.cost : 0;
        double cost = 0;
        PortalEnergy.Rules rules = energy.rules();
        if (charge && rules.enabled() && !player.hasPermission("vystormportals.energy.bypass")) {
            double distance = destination.equals(player.getWorld())
                    ? Math.sqrt(shape.centre().distanceSquared(new Point3(target.x(), target.y(), target.z()))) : -1;
            cost = rules.cost(distance);
        }
        long now = clock.getAsLong();
        if (!energy.replace(player.getUniqueId(), credit, cost, now)) {
            double available = Math.min(rules.max(),energy.current(player.getUniqueId(),now) + credit);
            plugin.say(player, rules.perMinute() == 0 ? "gate.no-recharge" : "gate.no-energy",
                    (long) cost, (long) available, time(rules.secondsUntil(available,cost)));
            return;
        }
        close(player.getUniqueId(), false);
        if (cost > 0) showEnergy(player,cost);
        // 1.29.0: the gate forms for build-time seconds (upgrade), then stays open for the opener's open time
        int build = upgrades.buildTicks(player.getUniqueId()), open = upgrades.openTicks(player.getUniqueId());
        Gate gate = new Gate(shape, player.getUniqueId(), kind, name, target, tick + build, tick + build + open, cost,
                doorLook() ? TravelGate.Size.DOOR : upgrades.size(player.getUniqueId()));
        gate.build = build;
        gates.put(player.getUniqueId(), gate);
        cooldown.put(player.getUniqueId(), tick + settings.cooldownTicks());
        chunks.touch(gate.exit, tick);
        if (build <= 0) { ready(gate, player.getWorld()); return; }
        Point3 c = shape.centre();
        if (PortalsPlugin.effect(player,"sound")) player.playSound(new Location(player.getWorld(), c.x(), c.y(), c.z()), "minecraft:block.respawn_anchor.charge", 0.6f, 1.2f);
        plugin.actionBar(player, "gate.forming-bar", (build + 19) / 20);
    }

    /** The gate has formed: sound, particles and the line that names how long it stays open. */
    private void ready(Gate gate, World world) {
        gate.announced = true;
        Point3 c = gate.shape.centre();
        Location at = new Location(world, c.x(), c.y(), c.z());
        for (Player viewer : world.getPlayers()) regions().with(viewer, () -> {
            if (viewer.getWorld() != world || !mayEnter(viewer, gate) || viewer.getLocation().distanceSquared(at) > 48 * 48) return;
            if (PortalsPlugin.effect(viewer,"sound")) viewer.playSound(at, "minecraft:block.beacon.activate", 0.6f, 1.6f);
            if (PortalsPlugin.effect(viewer,"particles")) viewer.spawnParticle(Particle.REVERSE_PORTAL, at, 60, 0.6, 0.6, 0.6, 0.05);
        });
        Player opener = plugin.getServer().getPlayer(gate.opener);
        if (opener != null) regions().with(opener, () -> plugin.actionBar(opener, gate.kind == Kind.HOME ? "gate.opened-home" : gate.kind == Kind.SPAWN ? "gate.opened-spawn" : settings.shareWarps() ? "gate.opened-warp" : "gate.opened-private",
                gate.name, (gate.expires - gate.ready) / 20));
    }

    /**
     * Places the gate at the destination once its blocks are loaded (1.29.0): behind the arrival point, so everybody
     * who came through can turn round and walk back while the gate is open. No room there: the way stays one-way.
     */
    private void placeFar(Gate gate) {
        if (gate.farTried) return;
        World world = plugin.getServer().getWorld(gate.target.world());
        if (world == null) { gate.farTried = true; return; }
        TravelPoints.Point t = gate.target;
        if (!world.isChunkLoaded((int) Math.floor(t.x()) >> 4, (int) Math.floor(t.z()) >> 4)) return;
        // Folia (2026-12): the blocks there are read on their region's thread (at once on Paper)
        if (!gate.placing.compareAndSet(false, true)) return;
        regions().at(new Location(world, t.x(), t.y(), t.z()), () -> {
            try {
                if (gate.farTried) return;
                gate.farTried = true;
                if (!plugin.getConfig().getBoolean("travel-gates.return", true)) return;
                TravelGate.Size size = gate.shape.floor() ? gate.size : new TravelGate.Size(gate.shape.width(), gate.shape.height());   // both ends alike
                gate.ends[1].shape = TravelGate.placeBehind(t.world(), t.x(), t.y(), t.z(), Float.isNaN(t.yaw()) ? 0 : t.yaw(), size, probe(world));
                if (gate.ends[1].shape == null) {
                    Player opener = plugin.getServer().getPlayer(gate.opener);
                    if (opener != null) regions().with(opener, () -> warnOneWay(opener,gate));
                }
            } finally { gate.placing.set(false); }
        });
    }

    private void warnOneWay(Player player, Gate gate) {
        if (gate.oneWayWarnings.add(player.getUniqueId())) plugin.say(player,"gate.one-way");
    }

    /** spawn.use-gate false: cooldown and energy as for a gate, then the teleport at once (energy back when it fails). */
    private void direct(Player player, TravelPoints.Point target, boolean charge) {
        World world = plugin.getServer().getWorld(target.world());
        Location location = exact(player, target);
        double cost = 0;
        PortalEnergy.Rules rules = energy.rules();
        long now = clock.getAsLong();
        if (charge && rules.enabled() && !player.hasPermission("vystormportals.energy.bypass")) {
            double distance = world.equals(player.getWorld()) ? player.getLocation().distance(location) : -1;
            cost = rules.cost(distance);
            try {
                if (!energy.take(player.getUniqueId(), cost, now)) {
                    double have = energy.current(player.getUniqueId(), now);
                    plugin.say(player, rules.perMinute() == 0 ? "gate.no-recharge" : "gate.no-energy", (long) cost, (long) Math.floor(have), time(rules.secondsUntil(have, cost)));
                    return;
                }
            } catch (IOException failure) { plugin.say(player, "failed"); return; }
        }
        double paid = cost;
        arrive(player, location, arrived -> {
            if (!arrived) {
                if (paid > 0) try { energy.refund(player.getUniqueId(), paid, clock.getAsLong()); } catch (IOException ignored) { }
                return;
            }
            if (paid > 0) showEnergy(player, paid);
            cooldown.put(player.getUniqueId(), tick + settings.cooldownTicks());
        });
    }

    /** Loads the arrival chunk, checks the place and teleports; the answer names why not. */
    private void arrive(Player player, Location location, java.util.function.Consumer<Boolean> done) {
        Location exact = location;
        double height = player.getHeight();
        // Folia (2026-12): the place is read on its region's thread, the player travels from his own (at once on Paper)
        regions().via(exact, player, () -> plugin.settle(exact, height), at -> {
            if (at == null) { plugin.say(player, "unsafe"); done.accept(false); return false; }
            if (at.getY() != exact.getY()) plugin.say(player, "gate.moved", (int) Math.round(at.getY() - exact.getY()));
            release(player.getUniqueId());
            return regions().teleport(player, at, moved -> {
                if (!moved) { plugin.say(player, "cancelled"); done.accept(false); return; }
                plugin.travelled(player);
                player.setFallDistance(0);
                if (PortalsPlugin.effect(player,"particles")) player.spawnParticle(Particle.REVERSE_PORTAL, at.clone().add(0, 1, 0), 40, 0.4, 0.7, 0.4, 0.05);
                if (PortalsPlugin.effect(player,"sound")) player.playSound(at, "minecraft:entity.enderman.teleport", 0.5f, 1.3f);
                done.accept(true);
            });
        });
    }

    // ---- spawn (1.28.0) ---------------------------------------------------------------------------------------------

    SpawnPoints spawns() { return spawns; }

    /** Why the player may not use the spawn part now, or null. Spawn does not need travel-gates.enabled. */
    Msg spawnRefusal(Player player, String permission) {
        if (!PortalSwitches.spawn(plugin.getConfig())) return new Msg(false, PortalSwitches.OFF);
        if (!player.hasPermission(permission)) return new Msg(false, "denied");
        return null;
    }

    /** {@code /spawn}: a gate (spawn.use-gate) or the teleport at once to the spawn of the player's scope. */
    void spawn(Player player) {
        Msg refused = spawnRefusal(player, "vystormportals.spawn");
        if (refused != null) { say(player, refused); return; }
        if (!mayStart(player)) return;
        TravelPoints.Point point = spawnPoint(player.getWorld());
        if (point == null) { plugin.say(player, "unavailable"); return; }
        var c = plugin.getConfig();
        open(player, Kind.SPAWN, "spawn", point, c.getBoolean("spawn.use-gate", true), c.getBoolean("spawn.energy", true));
    }

    private boolean mayStart(Player player) {
        return plugin.flags.allowed(PortalFlags.Key.COMMANDS, player, player.getLocation(), true);
    }

    void setSpawn(Player player) { say(player, setSpawnMsg(player)); }

    /** {@code /setspawn}: the spawn of the scope is exactly where the player stands, with his view. */
    Msg setSpawnMsg(Player player) { return setSpawnMsg(player, SpawnPoints.Kind.SPAWN); }

    /** {@code /setspawn} or {@code /setspawn first}: the spawn or the first-join spawn of the scope, exactly here. */
    Msg setSpawnMsg(Player player, SpawnPoints.Kind kind) {
        Msg refused = spawnRefusal(player, "vystormportals.spawn.set");
        if (refused != null) return refused;
        SpawnPoints.Scope scope = SpawnPoints.Scope.read(plugin.getConfig());
        try {
            spawns.set(kind, scope, here(player));
            String key = (kind == SpawnPoints.Kind.FIRST ? "gate.first-spawn-set" : "gate.spawn-set") + (scope == SpawnPoints.Scope.WORLD ? "-world" : "");
            return new Msg(true, key, player.getWorld().getName());
        } catch (IOException failure) {
            plugin.getLogger().warning("Cannot save spawn.yml: " + failure.getMessage());
            return new Msg(false, "failed");
        }
    }

    /** {@code /setspawn first clear}: new players go to the normal spawn again. */
    Msg clearFirstSpawnMsg(Player player) {
        Msg refused = spawnRefusal(player, "vystormportals.spawn.set");
        if (refused != null) return refused;
        try {
            return spawns.clear(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.read(plugin.getConfig()), player.getWorld().getUID())
                    ? new Msg(true, "gate.first-spawn-cleared") : new Msg(false, "gate.first-spawn-none");
        } catch (IOException failure) {
            plugin.getLogger().warning("Cannot save spawn.yml: " + failure.getMessage());
            return new Msg(false, "failed");
        }
    }

    /** Whether a first-join spawn is set for the scope as seen from {@code world} (menu). */
    boolean firstSpawnSet(World world) {
        return spawns.resolve(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.read(plugin.getConfig()), world.getUID()).isPresent();
    }

    /**
     * Where {@code /spawn} leads from {@code current}: the set spawn of the scope, else (nothing set yet) the world's own
     * spawn: of the main world for scope server, of the current world for scope world. Null without worlds.
     */
    TravelPoints.Point spawnPoint(World current) {
        SpawnPoints.Scope scope = SpawnPoints.Scope.read(plugin.getConfig());
        var set = spawns.resolve(scope, current.getUID());
        if (set.isPresent() && plugin.getServer().getWorld(set.get().world()) != null) return set.get();
        World world = scope == SpawnPoints.Scope.WORLD ? current : plugin.getServer().getWorlds().isEmpty() ? null : plugin.getServer().getWorlds().getFirst();
        if (world == null) return null;
        Location l = world.getSpawnLocation();
        return new TravelPoints.Point(world.getUID(), l.getBlockX() + .5, l.getY(), l.getBlockZ() + .5, l.getYaw(), 0);
    }

    /** The first-join spawn of the scope seen from {@code current} when it is set and its world is loaded. */
    java.util.Optional<TravelPoints.Point> firstSpawnPoint(World current) {
        return spawns.resolve(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.read(plugin.getConfig()), current.getUID())
                .filter(p -> plugin.getServer().getWorld(p.world()) != null);
    }

    /**
     * Which point a join leads to (pure, tested): nothing with the spawn part off; a first join with spawn.on-first-join
     * goes to the first-join spawn when one is set, else to the spawn; any join with spawn.on-join goes to the spawn;
     * else nothing.
     */
    static TravelPoints.Point joinTarget(boolean spawnOn, boolean onFirstJoin, boolean onJoin, boolean firstJoin,
            java.util.Optional<TravelPoints.Point> first, java.util.function.Supplier<TravelPoints.Point> spawn) {
        if (!spawnOn) return null;
        if (firstJoin && onFirstJoin) return first.orElseGet(spawn);
        return onJoin ? spawn.get() : null;
    }

    /**
     * The join switches (all off by default): spawn.on-first-join for a player who never played here (first-join spawn
     * when set), spawn.on-join for every join. Returns the exact place, or null. No gate, no energy, no cooldown.
     */
    Location joinSpawn(Player player, boolean firstJoin) {
        var c = plugin.getConfig();
        if (!PortalSwitches.spawn(c)) return null;
        boolean onFirst = PortalSwitches.onOff(c, "spawn.on-first-join"), onJoin = PortalSwitches.onOff(c, "spawn.on-join");
        if (!(onJoin || firstJoin && onFirst)) return null;
        World world = player.getWorld();
        return location(joinTarget(true, onFirst, onJoin, firstJoin, firstJoin && onFirst ? firstSpawnPoint(world) : java.util.Optional.empty(), () -> spawnPoint(world)));
    }

    /** spawn.on-respawn: where a player without a bed or respawn anchor respawns, or null to keep vanilla's place. */
    Location respawnSpawn(World respawnWorld, boolean bedOrAnchor) {
        var c = plugin.getConfig();
        if (bedOrAnchor || !PortalSwitches.spawn(c) || !PortalSwitches.onOff(c, "spawn.on-respawn") || respawnWorld == null) return null;
        return location(spawnPoint(respawnWorld));
    }

    /** The stored point; a NaN yaw or pitch stays NaN (the caller keeps the player's own view then). */
    private Location location(TravelPoints.Point p) {
        World world = p == null ? null : plugin.getServer().getWorld(p.world());
        return world == null ? null : new Location(world, p.x(), p.y(), p.z(), p.yaw(), p.pitch());
    }

    /** The exact arrival of a stored point for this player: its position and view; a missing view keeps the player's. */
    Location exact(Player player, TravelPoints.Point p) {
        World world = plugin.getServer().getWorld(p.world());
        Location now = player.getLocation();
        return new Location(world, p.x(), p.y(), p.z(), Float.isNaN(p.yaw()) ? now.getYaw() : p.yaw(), Float.isNaN(p.pitch()) ? now.getPitch() : p.pitch());
    }

    /**
     * Where the 1x2x1 gate forms: in the wall ahead if there is one, else free standing (see {@link TravelGate#place}).
     * Feet height is rounded up, so slabs, paths and farmland count as the floor.
     */
    TravelGate place(Player player) {
        Location l = player.getLocation();
        World world = player.getWorld();
        int y = (int) Math.ceil(l.getY() - 0.01), facing = TravelGate.facing(l.getYaw());
        // door look is a door: always door-sized and upright
        TravelGate.Size size = doorLook() ? TravelGate.Size.DOOR : upgrades.size(player.getUniqueId());
        // 1.29.0: looking down opens the gate in the floor ahead
        if (!doorLook() && l.getPitch() >= TravelGate.FLOOR_PITCH && plugin.getConfig().getBoolean("travel-gates.floor-gates", true)) {
            TravelGate flat = TravelGate.placeFloor(world.getUID(), l.getBlockX(), y, l.getBlockZ(), facing, size.width(), probe(world));
            if (flat != null) return flat;
        }
        return TravelGate.place(world.getUID(), l.getBlockX(), y, l.getBlockZ(), facing, size, probe(world));
    }

    static TravelGate.Probe probe(World world) {
        return new TravelGate.Probe() {
            private Block at(int x, int y, int z) {
                if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return null;
                return world.getBlockAt(x, y, z);
            }
            @Override public boolean wall(int x, int y, int z) {
                Block b = at(x, y, z);
                return b != null && b.getType().isOccluding() && !(b.getState() instanceof org.bukkit.block.TileState);   // no furnaces or other block entities
            }
            @Override public boolean free(int x, int y, int z) {
                Block b = at(x, y, z);
                return b != null && b.isPassable() && !b.isLiquid() && b.getType() != Material.POWDER_SNOW;
            }
            @Override public boolean floor(int x, int y, int z) {
                Block b = at(x, y, z);
                return b != null && b.getType().isSolid();
            }
        };
    }

    private void showEnergy(Player player, double cost) {
        PortalEnergy.Rules rules = energy.rules();
        double value = energy.current(player.getUniqueId(), clock.getAsLong());
        try {
            plugin.core().gui().huds().of(plugin.owner).show(player, Vystorm.vystorm_core.screen.HudCard.of(Material.ENDER_PEARL,
                    plugin.plain(player, "gate.energy-title"), (long) Math.floor(value) + "/" + (long) rules.max(),
                    value / rules.max(), "-" + (long) cost).withAccent(Vystorm.vystorm_core.screen.HudCard.Accent.PURPLE), 60);
            return;
        } catch (RuntimeException hudUnavailable) { /* chat line instead */ }
        plugin.say(player, "gate.energy-used", (long) cost, (long) Math.floor(value), (long) rules.max());
    }

    // ---- runtime --------------------------------------------------------------------------------------------------

    /** Every tick: forming, expiry, outline particles, destination chunks, entities and the energy file. */
    void tick(long now) {
        tick = now;
        for (Gate gate : all()) {
            World world = plugin.getServer().getWorld(gate.shape.world());
            if (world == null || now >= gate.expires || switchedOff(gate)) { breakDown(gate, world); continue; }
            chunks.touch(gate.exit, now);
            if (now < gate.ready) { forming(gate, world, now); continue; }
            if (!gate.announced) ready(gate, world);
            placeFar(gate);
            if (gate.ends[1].shape != null) chunks.touch(gate.exitFrame(1), now);
            long left = gate.expires - now;
            if (now % 5 == 0 || (left < 60 && now % 2 == 0)) {
                Particle particle = left < 60 ? Particle.SMOKE : Particle.PORTAL;
                for (End end : gate.ends) outline(gate, end, particle, end.shape == null ? List.of() : end.shape.edges(5));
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
            try { entities(now); plugin.recovered("Gate entity travel"); }
            catch (RuntimeException failure) { plugin.failed("Gate entity travel",now,failure); }
        }
        if (now % 200 == 0) {
            cooldown.entrySet().removeIf(e -> e.getValue() <= now); blocked.entrySet().removeIf(e -> e.getValue() <= now);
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
        return gate.kind == Kind.SPAWN ? !PortalSwitches.spawn(plugin.getConfig()) : !settings.enabled()
                || !PortalSwitches.on(plugin.getConfig(), gate.kind == Kind.HOME ? PortalSwitches.HOMES : PortalSwitches.WARPS);
    }

    /** A gate that is still forming: its outline grows, the opener sees the seconds left. */
    private void forming(Gate gate, World world, long now) {
        double part = 1 - (gate.ready - now) / (double) Math.max(1, gate.build);
        if (now % 3 == 0) outline(gate, gate.ends[0], Particle.PORTAL, gate.shape.edges(6, part));
        if ((gate.ready - now) % 20 == 0) {
            Player opener = plugin.getServer().getPlayer(gate.opener);
            if (opener != null) regions().with(opener, () -> plugin.actionBar(opener, "gate.forming-bar", (gate.ready - now) / 20));
        }
    }

    private void outline(Gate gate, End end, Particle particle, List<Point3> points) {
        TravelGate shape = end.shape;
        if (shape == null || points.isEmpty()) return;
        World world = plugin.getServer().getWorld(shape.world());
        if (world == null) return;
        Vector centre = toVector(shape.centre());
        if (!world.isChunkLoaded(centre.getBlockX() >> 4, centre.getBlockZ() >> 4)) return;
        for (Player viewer : world.getPlayers()) regions().with(viewer, () -> {
            if (viewer.getWorld() != world || !PortalsPlugin.effect(viewer,"particles") || !mayEnter(viewer, gate, end == gate.ends[0] ? 0 : 1) || viewer.getLocation().toVector().distanceSquared(centre) > 48 * 48) return;
            plugin.core().particle().visuals().particles(viewer, particle, points, null);
        });
    }

    private static Vector toVector(Point3 p) { return new Vector(p.x(), p.y(), p.z()); }

    private void closeViews(Gate gate) {
        for (End end : gate.ends) { end.views.values().forEach(PortalView.Window::close); end.views.clear(); }
        inside.values().removeIf(end -> end == gate.ends[0] || end == gate.ends[1]);
    }

    private void breakDown(Gate gate, World world) {
        gates.remove(gate.opener, gate);
        plugin.recovered("Gate preview " + gate.opener);
        closeViews(gate);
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

    /** Closes the player's own gate (on quit or a new gate). */
    void close(UUID opener, boolean effects) {
        Gate gate = gates.get(opener);
        if (gate == null) return;
        if (effects) breakDown(gate, plugin.getServer().getWorld(gate.shape.world()));
        else { gates.remove(opener); closeViews(gate); }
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
        return gate.kind == Kind.WARP && settings.shareWarps() && mayUseWarp(player, gate.name);
    }

    /** The nearest formed gate end the player may use and sees from the front (within {@link #VIEW_RANGE}), or null. */
    Side nearest(Player player, Point3 eye) {
        Side best = null; double bestDistance = VIEW_RANGE * VIEW_RANGE;
        UUID world = player.getWorld().getUID();
        for (Gate gate : all()) {
            if (tick < gate.ready) continue;
            for (int e = 0; e < 2; e++) {
                TravelGate shape = gate.ends[e].shape;
                if (shape == null || !shape.world().equals(world) || !shape.seenFrom(eye) || !mayEnter(player, gate, e)) continue;
                double d = eye.distanceSquared(shape.centre());
                if (d < bestDistance) { bestDistance = d; best = new Side(gate, e); }
            }
        }
        return best;
    }

    /**
     * Shows the window of one gate end to the player (the caller has closed the player's other portal views first)
     * and releases the player's views of other gate ends.
     */
    void show(Player player, Side side, Point3 eye, long now) {
        End end = side.here();
        for (Gate other : all()) for (End e : other.ends) if (e != end) release(e, player.getUniqueId());
        String operation = "Gate preview " + side.gate().opener;
        if (!plugin.retry(operation,now)) { release(end,player.getUniqueId()); return; }
        TravelGate shape = end.shape;
        boolean door = door(shape);
        PortalView.Window preview = end.views.get(player.getUniqueId());
        if (preview == null || preview.isClosed()) {
            try { preview = plugin.views().window(player, door ? null : Material.CRYING_OBSIDIAN); end.views.put(player.getUniqueId(), preview); }
            catch (IllegalStateException busy) { return; }
        }
        try {
            TravelPoints.Point a = side.other().arrival;
            if (shape.floor()) preview.horizontal(shape.horizontal(), TravelGate.exitBelow(a.world(), a.x(), a.y(), a.z(), shape.width() / 2.0), eye, Set.copyOf(shape.blocks()), now);
            else if (door) preview.gate(shape.entry(), side.gate().exitFrame(side.end()), eye, door(shape, eye), now);
            else preview.upright(shape.entry(), side.gate().exitFrame(side.end()), eye, shape.inWall() ? Set.copyOf(shape.blocks()) : Set.of(), now);
        }
        catch (RuntimeException failure) { release(end, player.getUniqueId()); plugin.failed(operation,now,failure); return; }
        plugin.recovered(operation);
    }

    /** travel-gates.look: door (1.28.0): the gate looks like a door that stands in the wall or free, without a portal rim. */
    boolean doorLook() { return "door".equalsIgnoreCase(plugin.getConfig().getString("travel-gates.look", "portal")); }

    /** Whether this gate is shown as a door: door look and door-sized, upright. */
    private boolean door(TravelGate shape) { return doorLook() && !shape.floor() && shape.width() == 1 && shape.height() == TravelGate.HEIGHT; }

    /** Within this distance (eye to gate centre) a door-look gate stands open for the viewer. */
    static final double DOOR_OPENS = 3.5;

    /**
     * The client-only door of a door-look gate for one viewer: travel-gates.door-block (default dark oak door), facing
     * the viewer, closed until he is within {@link #DOOR_OPENS} blocks, then open (the door swings back and the
     * destination shows through the doorway).
     */
    Map<BlockPosition, org.bukkit.block.data.BlockData> door(TravelGate shape, Point3 eye) {
        Material material = Material.matchMaterial(plugin.getConfig().getString("travel-gates.door-block", "dark_oak_door"));
        if (material == null || !org.bukkit.Tag.DOORS.isTagged(material)) material = Material.DARK_OAK_DOOR;
        boolean open = eye.distanceSquared(shape.centre()) <= DOOR_OPENS * DOOR_OPENS;
        org.bukkit.block.BlockFace facing = switch (Math.floorMod(shape.facing() + 2, 4)) {
            case 0 -> org.bukkit.block.BlockFace.SOUTH; case 1 -> org.bukkit.block.BlockFace.WEST;
            case 2 -> org.bukkit.block.BlockFace.NORTH; default -> org.bukkit.block.BlockFace.EAST;
        };
        Map<BlockPosition, org.bukkit.block.data.BlockData> out = new LinkedHashMap<>();
        List<BlockPosition> cells = shape.blocks();
        for (int i = 0; i < cells.size(); i++) {
            var data = (org.bukkit.block.data.type.Door) material.createBlockData();
            data.setFacing(facing);
            data.setHalf(i == 0 ? org.bukkit.block.data.Bisected.Half.BOTTOM : org.bukkit.block.data.Bisected.Half.TOP);
            data.setOpen(open);
            out.put(cells.get(i), data);
        }
        return out;
    }

    private static void release(End end, UUID viewer) {
        PortalView.Window preview = end.views.remove(viewer);
        if (preview != null) preview.close();
    }

    /** Releases every gate view of a viewer (teleport, quit, world change). */
    void release(UUID viewer) { for (Gate gate : all()) for (End end : gate.ends) release(end, viewer); }

    boolean covers(UUID viewer, BlockPosition position) {
        for (Gate gate : all()) for (End end : gate.ends) {
            PortalView.Window preview = end.views.get(viewer);
            if (preview != null && preview.covers(position)) return true;
        }
        return false;
    }

    /** The formed gate end whose space holds this position and that this player may use, or null. */
    private Side at(Player player, double x, double y, double z) {
        UUID world = player.getWorld().getUID();
        for (Gate gate : all()) {
            if (tick < gate.ready) continue;
            for (int e = 0; e < 2; e++) {
                TravelGate shape = gate.ends[e].shape;
                if (shape != null && shape.world().equals(world) && shape.contains(x, y, z) && mayEnter(player, gate, e)) return new Side(gate, e);
            }
        }
        return null;
    }

    /** A move into a gate: travels and returns true. */
    boolean enter(Player player, Location to) {
        if (gates.isEmpty()) return false;
        UUID id = player.getUniqueId();
        Side side = at(player, to.getX(), to.getY(), to.getZ());
        if (side == null) { inside.remove(id); return false; }
        // 1.29.0: who came out here walks away first; standing in front of the gate does not send them back
        if (inside.get(id) == side.here()) return false;
        inside.remove(id);
        // mayEnter (with the return-end rule) is checked where the side is found
        if (blocked.getOrDefault(id, 0L) > tick) return false;
        if (side.gate().deniedUntil.getOrDefault(id, 0L) > tick) return false;
        BlockPosition base = side.here().shape.base();
        Location at = new Location(player.getWorld(), base.x(), base.y(), base.z());
        if (!plugin.flags.allowed(PortalFlags.Key.GATES, player, at, false)) {
            plugin.actionBar(player, "area-blocked", "travel-gates");
            inside.put(id, side.here());
            return false;
        }
        if (travel(player, side)) return true;
        blocked.put(id, tick + 40);   // one message per 2 s while standing in a gate that cannot travel
        return false;
    }

    private boolean travel(Player player, Side side) {
        Gate gate = side.gate();
        TravelPoints.Point target = side.other().arrival;
        World world = plugin.getServer().getWorld(target.world());
        if (world == null) { plugin.say(player, "unavailable"); return false; }
        Location wanted = exact(player, target);
        double height = player.getHeight();
        // Folia (2026-12): the arrival is read on its region's thread, the player travels from his own (at once on Paper)
        return regions().via(wanted, player, () -> plugin.settle(wanted, height), location -> travel(player, side, location));
    }

    /** The second half of {@link #travel(Player, Side)}, on the player's thread with the arrival read there. */
    private boolean travel(Player player, Side side, Location location) {
        Gate gate = side.gate();
        TravelPoints.Point target = side.other().arrival;
        if (location == null) { plugin.say(player, "unsafe"); return false; }
        if (location.getY() != target.y()) plugin.say(player, "gate.moved", (int) Math.round(location.getY() - target.y()));
        boolean along = plugin.getConfig().getBoolean("travel-gates.entities", true) && plugin.getConfig().getBoolean("entity-travel.enabled",true) && plugin.getConfig().getBoolean("entity-travel.mobs",true);
        List<org.bukkit.entity.Mob> hunters = along && (gate.kind == Kind.WARP && settings.shareWarps() || PortalSwitches.on(plugin.getConfig(), "entity-travel.private-hunters")) ? GateCompany.following(player, HUNT_RANGE) : List.of();
        List<org.bukkit.entity.LivingEntity> leashed = along ? GateCompany.leashed(player, 12) : List.of();
        placeFar(gate);
        if (side.end() == 0 && gate.ends[1].shape == null) warnOneWay(player,gate);
        release(player.getUniqueId());
        return regions().teleport(player, location, moved -> {
            if (!moved) { plugin.say(player, "cancelled"); return; }
            gate.used = true;
            if (side.end() == 0 && gate.travellers.add(player.getUniqueId()) && gate.ends[1].shape != null) {
                gate.expires = Math.max(gate.expires,tick + 60);
                plugin.actionBar(player,"gate.closing", (gate.expires - tick + 19) / 20);
            }
            plugin.travelled(player);
            player.setFallDistance(0);
            if (PortalsPlugin.effect(player,"particles")) player.spawnParticle(Particle.REVERSE_PORTAL, location.clone().add(0, 1, 0), 40, 0.4, 0.7, 0.4, 0.05);
            if (PortalsPlugin.effect(player,"sound")) player.playSound(location, "minecraft:entity.enderman.teleport", 0.5f, 1.3f);
            placeFar(gate);   // the arrival chunk is loaded now
            inside.put(player.getUniqueId(), side.other());
            for (org.bukkit.entity.Mob mob : hunters) gate.hunters.put(mob.getUniqueId(), new Hunt(player.getUniqueId(), side.end(), tick, player.equals(mob.getTarget())));
            GateCompany.bring(regions(), leashed, player, location, id -> { inside.put(id, side.other()); if (side.end() == 0 && gate.travellers.add(id) && side.other().shape != null)
                    gate.expires = Math.max(gate.expires,tick + 60); });
        });
    }

    /**
     * Entities at open gates (1.29.0, travel-gates.entities): mobs, animals, items, projectiles and empty vehicles
     * that get into a gate come out at its other end, also at a home gate, and mobs that hunted a player when he
     * walked in are led to the gate and hunt him again on the other side.
     */
    private void entities(long now) {
        java.util.concurrent.atomic.AtomicInteger moved = new java.util.concurrent.atomic.AtomicInteger();
        EntityTravel.Options options = EntityTravel.Options.read(plugin.getConfig());
        if (!options.enabled()) return;
        for (Gate gate : all()) {
            if (now < gate.ready) continue;
            for (int e = 0; e < 2; e++) {
                Side side = new Side(gate, e);
                TravelGate shape = side.here().shape;
                World world = shape == null ? null : plugin.getServer().getWorld(shape.world());
                Point3 c = shape == null ? null : shape.centre();
                if (world == null || !world.isChunkLoaded((int) Math.floor(c.x()) >> 4, (int) Math.floor(c.z()) >> 4)) continue;
                // Folia (2026-12): the entities of each gate end are looked at on its region's thread (at once on Paper)
                int end = e;
                regions().at(new Location(world, c.x(), c.y(), c.z()), () -> entities(side, end, shape, world, c, options, moved, now));
            }
        }
        // players are cleared by their own moves; an entity is let out once it was not seen in a gate end this tick
        // (Folia: for a few ticks, as the gate ends are looked at on their own threads)
        long gone = now - (Regions.threaded() ? 5 : 0);
        inside.keySet().removeIf(id -> seenAt.getOrDefault(id, Long.MIN_VALUE) < gone && plugin.getServer().getPlayer(id) == null);
    }

    /** The entities in one gate end, on the thread of its region. */
    private void entities(Side side, int e, TravelGate shape, World world, Point3 c, EntityTravel.Options options, java.util.concurrent.atomic.AtomicInteger moved, long now) {
        Gate gate = side.gate();
        if (options.mobs() && now % 10 == 0) lead(gate, e, world, shape);
        double reach = Math.max(shape.width(), shape.height()) / 2.0 + TravelGate.REACH + 1;
        for (org.bukkit.entity.Entity entity : world.getNearbyEntities(new Location(world, c.x(), c.y(), c.z()), reach, reach, reach)) {
            if (!gateMayCarry(entity, options) || entity.isDead() || entity.isInsideVehicle() || !entity.getPassengers().isEmpty() || GateCompany.leashed(entity)) continue;
            Location l = entity.getLocation();
            if (!shape.contains(l.getX(), l.getY(), l.getZ())) continue;
            UUID id = entity.getUniqueId();
            seenAt.put(id, now);
            if (inside.get(id) == side.here() || moved.get() >= Math.min(16, options.perTick())) continue;
            // at a warp or spawn the return end takes back only what came through: things standing at the
            // destination stay there (a home is the opener's own place, its animals may come to him)
            if (e == 1 && (gate.kind != Kind.HOME || !PortalSwitches.on(plugin.getConfig(), "travel-gates.bring-from-home")) && !gate.travellers.contains(id) && !gate.hunters.containsKey(id)) continue;
            // a mob that fights somebody in front of this gate stays and fights
            if (GateCompany.fightsHere(entity, new Location(world, c.x(), c.y(), c.z()), 8)) continue;
            if (send(entity, side)) moved.incrementAndGet();
        }
    }

    /**
     * Without a pathfinder (Spigot) a hunter within this many blocks of the gate follows through it after the time it
     * would need to walk there ({@link #followTicks}).
     */
    static final double FOLLOW_NEAR = 12;

    /** Ticks a hunter {@code distance} blocks away needs to reach the gate: 4 blocks a second, at least one second. */
    static long followTicks(double distance) { return Math.max(20, Math.round(distance * 5)); }

    /**
     * Leads the mobs that hunted somebody who walked into this end to the gate (Paper); without Paper's pathfinder a
     * hunter within {@link #FOLLOW_NEAR} blocks of the gate follows through it after its walking time.
     */
    private void lead(Gate gate, int end, World world, TravelGate shape) {
        if (gate.hunters.isEmpty()) return;
        Point3 f = shape.floor() ? shape.centre() : shape.entry().global(new Point3(0, 0, .6));
        Location goal = new Location(world, f.x(), shape.floor() ? shape.base().y() + 1 : shape.base().y(), f.z());
        List<org.bukkit.entity.Mob> follow = new ArrayList<>();
        List<org.bukkit.entity.Mob> elsewhere = new ArrayList<>();
        for (var it = gate.hunters.entrySet().iterator(); it.hasNext(); ) {
            var hunt = it.next();
            if (hunt.getValue().end() != end) continue;
            if (!(plugin.getServer().getEntity(hunt.getKey()) instanceof org.bukkit.entity.Mob mob) || mob.isDead()) { it.remove(); continue; }
            if (!mob.getWorld().equals(world) || mob.getLocation().distanceSquared(goal) > (HUNT_RANGE + 8) * (HUNT_RANGE + 8)) continue;
            // Folia (2026-12): a hunter in another region is led on its own thread (never on Paper)
            if (!Regions.owns(mob)) { elsewhere.add(mob); continue; }
            if (follows(mob, hunt.getValue(), goal)) follow.add(mob);
        }
        for (org.bukkit.entity.Mob mob : follow) send(mob, new Side(gate, end));   // send() takes the hunt off the list
        for (org.bukkit.entity.Mob mob : elsewhere) regions().with(mob, () -> {
            Hunt hunt = gate.hunters.get(mob.getUniqueId());
            if (hunt != null && !mob.isDead() && mob.getWorld().equals(world) && follows(mob, hunt, goal)) send(mob, new Side(gate, end));
        });
    }

    /** Whether a hunter goes through now: it cannot be led (or is near without a way) and had its walking time. */
    private boolean follows(org.bukkit.entity.Mob mob, Hunt hunt, Location goal) {
        double away = mob.getLocation().distance(goal);
        return !(GateCompany.walk(mob, goal) || away > FOLLOW_NEAR || tick - hunt.since() < followTicks(away));
    }

    /**
     * What may pass a gate on its own: the entity-travel groups that are switched on, never primed TNT or falling
     * blocks (a gate must not carry them past region rules to a spawn or warp).
     */
    private static boolean gateMayCarry(org.bukkit.entity.Entity entity, EntityTravel.Options options) {
        if (entity instanceof org.bukkit.entity.TNTPrimed || entity instanceof org.bukkit.entity.FallingBlock) return false;
        EntityTravel.Kind kind = EntityTravel.kind(entity);
        return kind != null && switch (kind) {
            case OBJECT -> options.objects(); case PROJECTILE -> options.projectiles();
            case MOB -> options.mobs(); case VEHICLE -> options.vehicles();
        };
    }

    private boolean send(org.bukkit.entity.Entity entity, Side side) {
        TravelPoints.Point a = side.other().arrival;
        World world = plugin.getServer().getWorld(a.world());
        if (world == null || !world.isChunkLoaded((int) Math.floor(a.x()) >> 4, (int) Math.floor(a.z()) >> 4)) return false;
        Location l = entity.getLocation();
        Location wanted = new Location(world, a.x(), a.y(), a.z(), Float.isNaN(a.yaw()) ? l.getYaw() : a.yaw(), l.getPitch());
        double height = Math.max(.25, entity.getHeight());
        // Folia (2026-12): the arrival is read on its region's thread, the entity travels from its own (at once on Paper)
        return regions().via(wanted, entity, () -> plugin.settle(wanted, height), location -> location != null && send(entity, side, world, location));
    }

    /** The second half of {@link #send(org.bukkit.entity.Entity, Side)}, on the entity's thread. */
    private boolean send(org.bukkit.entity.Entity entity, Side side, World world, Location location) {
        UUID id = entity.getUniqueId();
        Vector velocity = entity.getVelocity();
        return regions().teleport(entity, location, moved -> { if (moved) sent(entity, id, velocity, side, world, location); });
    }

    /** After an entity came out at the other end of a gate. */
    private void sent(org.bukkit.entity.Entity entity, UUID id, Vector velocity, Side side, World world, Location location) {
        placeFar(side.gate());
        inside.put(id, side.other());
        if (!side.gate().used && side.gate().cost > 0) {
            Player opener = plugin.getServer().getPlayer(side.gate().opener);
            if (opener != null) plugin.say(opener,"gate.entity-used",entity.getType().name(),(long)side.gate().cost);
        }
        side.gate().used = true;   // carried things count as a use: no energy back
        if (side.end() == 0 && side.gate().travellers.add(id) && side.other().shape != null) side.gate().expires = Math.max(side.gate().expires,tick + 60);
        // cross-world teleports can replace the entity instance
        org.bukkit.entity.Entity arrived = plugin.getServer().getEntity(id);
        if (arrived == null) arrived = entity;
        arrived.setFallDistance(0);
        if (arrived instanceof org.bukkit.entity.Projectile || arrived instanceof org.bukkit.entity.Item) {
            // keep the speed, turned into the arrival view direction
            double speed = Math.sqrt(velocity.getX() * velocity.getX() + velocity.getZ() * velocity.getZ());
            Vector forward = location.getDirection().setY(0);
            if (forward.lengthSquared() > 1e-6) arrived.setVelocity(forward.normalize().multiply(speed).setY(velocity.getY()));
        }
        for (Player viewer : world.getPlayers()) regions().with(viewer, () -> {
            if (viewer.getWorld() == world && mayEnter(viewer, side.gate(), 1 - side.end()) && PortalsPlugin.effect(viewer,"particles") && viewer.getLocation().distanceSquared(location) <= 48 * 48)
                viewer.spawnParticle(Particle.REVERSE_PORTAL, location, 6, .15, .15, .15, .02);
        });
        Hunt hunt = side.gate().hunters.remove(id);
        if (hunt != null && hunt.hunts() && arrived instanceof org.bukkit.entity.Mob mob) {   // followers do not attack
            Player prey = plugin.getServer().getPlayer(hunt.player());
            if (prey != null && prey.getWorld().equals(world) && !prey.isDead() && prey.getGameMode() != GameMode.CREATIVE && prey.getGameMode() != GameMode.SPECTATOR) mob.setTarget(prey);
        }
    }

    void shutdown() {
        for (Gate gate : all()) {
            closeViews(gate);
            if (!gate.used && gate.cost > 0) try { energy.refund(gate.opener, gate.cost, clock.getAsLong()); } catch (IOException ignored) { }
        }
        gates.clear();
        inside.clear();
        try { energy.flush(clock.getAsLong()); }
        catch (IOException failure) { plugin.getLogger().warning("Cannot save energy.yml: " + failure.getMessage()); }
    }
}
