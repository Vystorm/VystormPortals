package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.travel.internal.Diorama;
import at.esoren.vystormportals.travel.internal.RandomSpots;
import at.esoren.vystormportals.travel.internal.RtpClasses;
import at.esoren.vystormportals.travel.storage.PortalEnergy;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Player;

/**
 * Random teleport (1.35.0): {@code /rtp [class]} looks for a safe spot in the class's distance ring, one spot after
 * the other with their chunks loaded in the background, then opens a floor gate ahead of the player that shows a
 * model of the destination's surface. Nothing is charged and no cooldown starts when no safe spot is found. Command
 * thread for {@link #start}; the spot is read on its region's thread (the main thread outside Folia). Internal, not API.
 */
final class RandomTeleport {
    private final TravelGates runtime;
    volatile RtpClasses.Settings settings = RtpClasses.Settings.read(new MemoryConfiguration());
    /** "uuid:class" -> tick until which the class is cooling down for that player. */
    private final Map<String, Long> cooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Search> searches = new ConcurrentHashMap<>();
    /** Player -> tick before which he may not start another search. */
    private final Map<UUID, Long> searchGap = new ConcurrentHashMap<>();

    /** One running search: the class, the world, the centre of the ring and the spots left to try. */
    static final class Search {
        final UUID player; final RtpClasses.Spot spot; final World world; final double cx, cz, height;
        int left; volatile boolean cancelled;
        Search(UUID player, RtpClasses.Spot spot, World world, double cx, double cz, double height, int left) {
            this.player = player; this.spot = spot; this.world = world; this.cx = cx; this.cz = cz; this.height = height; this.left = left;
        }
    }

    RandomTeleport(TravelGates runtime) { this.runtime = runtime; }

    void reload() { settings = RtpClasses.Settings.read(runtime.plugin.getConfig()); }

    /** Whether this player may use the class (its optional permission). */
    static boolean permitted(Player player, RtpClasses.Spot spot) { return spot.permission() == null || player.hasPermission(spot.permission()); }

    List<String> classNames(Player player) {
        List<String> out = new ArrayList<>();
        for (RtpClasses.Spot spot : settings.classes().values()) if (permitted(player, spot)) out.add(spot.name());
        return out;
    }

    /** Why the player may not use the random teleport at all now (switch, permission), or null. */
    TravelGates.Msg partRefusal(Player player) {
        if (!PortalSwitches.on(runtime.plugin.getConfig(), PortalSwitches.RANDOM)) return new TravelGates.Msg(false, PortalSwitches.OFF);
        if (!player.hasPermission("vystormportals.rtp")) return new TravelGates.Msg(false, "denied");
        return null;
    }

    /** Why this player may not start a search in class {@code name} now, or null. */
    TravelGates.Msg refusal(Player player, String name) {
        TravelGates.Msg part = partRefusal(player);
        if (part != null) return part;
        RtpClasses.Spot spot = settings.classes().get(name);
        if (spot == null) return new TravelGates.Msg(false, "rtp.unknown-class", name, String.join(", ", classNames(player)));
        if (!permitted(player, spot)) return new TravelGates.Msg(false, "denied");
        if (spot.world() != null && runtime.plugin.getServer().getWorld(spot.world()) == null) return new TravelGates.Msg(false, "unavailable");
        if (player.isInsideVehicle()) return new TravelGates.Msg(false, "gate.vehicle");
        if (searches.containsKey(player.getUniqueId())) return new TravelGates.Msg(false, "rtp.busy");
        boolean bypass = player.hasPermission("vystormportals.energy.bypass");
        long wait = cooldowns.getOrDefault(player.getUniqueId() + ":" + name, 0L) - runtime.tick;
        if (wait > 0 && !bypass) return new TravelGates.Msg(false, "rtp.cooldown", (wait + 19) / 20, name);
        // review fix: what would refuse the gate afterwards is checked before chunks are generated for the search
        long gateWait = Math.max(runtime.cooldown.getOrDefault(player.getUniqueId(), 0L), searchGap.getOrDefault(player.getUniqueId(), 0L)) - runtime.tick;
        if (gateWait > 0 && !bypass) return new TravelGates.Msg(false, "gate.cooldown", (gateWait + 19) / 20);
        PortalEnergy.Rules rules = runtime.energy.rules();
        if (spot.energy() && rules.enabled() && !bypass) {
            long now = runtime.clock.getAsLong();
            TravelGates.Gate previous = runtime.gates.get(player.getUniqueId());
            double credit = previous != null && !previous.used ? previous.cost : 0;
            boolean otherWorld = spot.world() != null && !spot.world().equals(player.getWorld() == null ? null : player.getWorld().getName());
            double cost = rules.cost(otherWorld ? -1 : spot.max());
            double available = Math.min(rules.max(), runtime.energy.current(player.getUniqueId(), now) + credit);
            if (available < cost) return new TravelGates.Msg(false, rules.perMinute() == 0 ? "gate.no-recharge" : "gate.no-energy",
                    (long) cost, (long) available, runtime.plugin.duration(player, rules.secondsUntil(available, cost)));
        }
        return null;
    }

    /** Ticks between two searches of one player, whatever came of the first (chunk generation is not free). */
    static final long SEARCH_GAP_TICKS = 200;

    /** {@code /rtp [class]}: starts the search; the gate opens when a safe spot is found. */
    void start(Player player, String className) {
        String name = className == null || className.isBlank() ? settings.defaultClass() : className.toLowerCase(java.util.Locale.ROOT);
        TravelGates.Msg refused = refusal(player, name);
        if (refused != null) { runtime.say(player, refused); return; }
        if (!runtime.mayStart(player)) return;
        RtpClasses.Spot spot = settings.classes().get(name);
        World world = spot.world() == null ? player.getWorld() : runtime.plugin.getServer().getWorld(spot.world());
        double cx, cz;
        if (spot.fromSpawn() || world != player.getWorld()) {
            TravelPoints.Point spawn = runtime.spawnPoint(world);
            Location at = spawn != null && spawn.world().equals(world.getUID()) ? new Location(world, spawn.x(), spawn.y(), spawn.z()) : world.getSpawnLocation();
            cx = at.getX(); cz = at.getZ();
        } else { cx = player.getLocation().getX(); cz = player.getLocation().getZ(); }
        Search search = new Search(player.getUniqueId(), spot, world, cx, cz, player.getHeight(), settings.attempts());
        searches.put(player.getUniqueId(), search);
        searchGap.put(player.getUniqueId(), runtime.tick + SEARCH_GAP_TICKS);
        searchGap.values().removeIf(until -> until < runtime.tick);
        runtime.plugin.actionBar(player, "rtp.searching", name);
        attempt(search);
    }

    /** Drops cooldowns and search gaps that ran out before tick {@code now}, so the maps do not grow with every player who ever used /rtp. */
    void prune(long now) {
        cooldowns.values().removeIf(until -> until <= now);
        searchGap.values().removeIf(until -> until <= now);
    }

    /** How many class cooldowns are remembered (tests). */
    int cooldownEntries() { return cooldowns.size(); }

    void cancel(UUID player) {
        Search search = searches.remove(player);
        if (search != null) search.cancelled = true;
    }

    void cancelAll() { for (UUID id : List.copyOf(searches.keySet())) cancel(id); }

    /** Tries the next spot, or gives up when none is left. Any thread; the work hops to the right one. */
    private void attempt(Search s) {
        if (s.cancelled || !runtime.plugin.isEnabled()) return;
        if (s.left-- <= 0) { giveUp(s); return; }
        double[] p = RandomSpots.pick(s.cx, s.cz, s.spot.min(), s.spot.max(), ThreadLocalRandom.current());
        int x = (int) Math.floor(p[0]), z = (int) Math.floor(p[1]);
        Location probe = new Location(s.world, x + .5, 64, z + .5);
        if (!s.world.getWorldBorder().isInside(probe)) { later(() -> attempt(s)); return; }
        // the model reaches area/2 blocks around the spot: load every chunk it touches
        int h = (settings.area() | 1) / 2;
        List<CompletableFuture<?>> loads = new ArrayList<>();
        try {
            for (int cx = (x - h) >> 4; cx <= (x + h) >> 4; cx++) for (int cz = (z - h) >> 4; cz <= (z + h) >> 4; cz++)
                loads.add(runtime.plugin.core().compat().platform().getChunkAtAsync(s.world, cx, cz, true));
        } catch (RuntimeException failure) { later(() -> attempt(s)); return; }
        CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new)).whenComplete((done, error) ->
                later(() -> runtime.regions().at(probe, () -> guarded(s, () -> evaluate(s, x, z, error == null)))));
    }

    /**
     * Runs one step of a search; a failure ends the search with a console line and a message to the player instead
     * of vanishing inside the chunk callback.
     */
    private void guarded(Search s, Runnable step) {
        try { step.run(); }
        catch (RuntimeException failure) {
            runtime.plugin.failed("Random teleport", runtime.tick, failure);
            searches.remove(s.player, s);
            Player player = runtime.plugin.getServer().getPlayer(s.player);
            if (player != null) runtime.regions().with(player, () -> runtime.plugin.say(player, "rtp.failed"));
        }
    }

    /** Work for the next tick (the global thread on Folia); nothing once the plugin is stopping. */
    private void later(Runnable work) {
        try { runtime.chunks.next(work); } catch (RuntimeException stopping) { /* plugin stopping */ }
    }

    /** On the spot's region thread: is there a safe place to stand? Then back to the player to open the gate. */
    private void evaluate(Search s, int x, int z, boolean loaded) {
        if (s.cancelled) return;
        Player player = runtime.plugin.getServer().getPlayer(s.player);
        if (player == null) { cancel(s.player); return; }
        World w = s.world;
        if (!loaded || runtime.plugin.getServer().getWorld(w.getUID()) == null || !w.isChunkLoaded(x >> 4, z >> 4)) { attempt(s); return; }
        boolean ceiling = w.getEnvironment() == World.Environment.NETHER;
        int y = RandomSpots.surface(x, z, w.getMinHeight(), w.getMaxHeight(), ceiling, (bx, by, bz) -> kind(w, bx, by, bz));
        if (y == RandomSpots.NONE) { attempt(s); return; }
        Location safe = runtime.plugin.settle(new Location(w, x + .5, y, z + .5), s.height);
        if (safe == null) { attempt(s); return; }
        int feet = (int) Math.floor(safe.getY());
        List<Diorama.Column> columns = Diorama.sample(settings.area(), x, feet, z, (bx, by, bz) -> top(w, bx, by, bz));
        TravelPoints.Point target = new TravelPoints.Point(w.getUID(), safe.getX(), safe.getY(), safe.getZ(), Float.NaN, Float.NaN);
        if (!searches.remove(s.player, s)) return;
        runtime.regions().with(player, () -> guarded(s, () -> {
            if (!player.isOnline()) return;
            if (runtime.opening.openRandom(player, s.spot.name(), target, s.spot.energy(), columns))
                cooldowns.put(s.player + ":" + s.spot.name(), runtime.tick + s.spot.cooldownSeconds() * 20L);
        }));
    }

    private void giveUp(Search s) {
        if (!searches.remove(s.player, s)) return;
        Player player = runtime.plugin.getServer().getPlayer(s.player);
        if (player != null) runtime.regions().with(player, () -> runtime.plugin.say(player, "rtp.none-found", s.spot.name()));
    }

    /** What one block means for landing (unloaded counts as unsafe). */
    static RandomSpots.Kind kind(World world, int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return RandomSpots.Kind.UNSAFE;
        Block b = world.getBlockAt(x, y, z);
        Material type = b.getType();
        if (type.isAir()) return RandomSpots.Kind.AIR;
        if (b.isLiquid()) return RandomSpots.Kind.LIQUID;
        if (Tag.LEAVES.isTagged(type) || type == Material.FIRE || type == Material.SOUL_FIRE || type == Material.CACTUS || type == Material.MAGMA_BLOCK
                || type == Material.POWDER_SNOW || type == Material.CAMPFIRE || type == Material.SOUL_CAMPFIRE || type == Material.SWEET_BERRY_BUSH
                || type == Material.POINTED_DRIPSTONE || type == Material.COBWEB) return RandomSpots.Kind.UNSAFE;
        if (b.isPassable()) return RandomSpots.Kind.AIR;
        return type.isSolid() ? RandomSpots.Kind.SOLID : RandomSpots.Kind.UNSAFE;
    }

    /** The block the model shows for one position, or null (air, plants, unloaded). Liquids become stained glass. */
    static String top(World world, int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return null;
        Block b = world.getBlockAt(x, y, z);
        Material type = b.getType();
        if (type.isAir()) return null;
        if (type == Material.WATER) return "minecraft:light_blue_stained_glass";
        if (type == Material.LAVA) return "minecraft:orange_stained_glass";
        if (b.isPassable()) return null;
        return b.getBlockData().getAsString();
    }
}
