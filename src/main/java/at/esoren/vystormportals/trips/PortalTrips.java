package at.esoren.vystormportals.trips;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.DestinationChunks;
import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.portal.Regions;
import at.esoren.vystormportals.portal.internal.DoorPortals;
import at.esoren.vystormportals.portal.internal.FlatPortals;
import at.esoren.vystormportals.portal.internal.PortalShapes;
import at.esoren.vystormportals.trips.storage.TripStore;

import Vystorm.vystorm_core.visual.Point3;
import java.util.*;
import java.util.function.LongSupplier;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.util.Vector;

/** Private saved itineraries. Runtime sessions never survive disconnect or restart, and never alter portal links. Internal, not API. */
public final class PortalTrips implements Listener {
    private record Preview(PortalTrip trip, List<Portal> portals, long expires) {}
    private static final class Journey {
        final Preview preview;
        final long expires;
        Location anchor;
        int next = 1;
        long due, legDeadline;
        boolean paused;
        Journey(Preview preview, Location anchor, long now) {
            this.preview = preview;
            this.anchor = anchor.clone();
            expires = now + 180000;
            waitAt(now, 0);
        }
        void waitAt(long now, int stop) {
            due = now + preview.portals().get(stop).warmupTicks() * 50L + (stop == 0 ? 0 : 3000);
            legDeadline = due + 15000;
        }
    }
    private final PortalsPlugin plugin;
    private final DestinationChunks chunks;
    private final TripStore store;
    private final LongSupplier clock;
    // Folia (2026-12): each journey runs on its player's thread; the maps are shared with the global timer
    private final Map<UUID, Preview> previews = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Journey> active = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<UUID> moving = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Internal, not API. */
    public PortalTrips(PortalsPlugin plugin, DestinationChunks chunks) throws Exception {
        this(plugin, chunks, System::currentTimeMillis);
    }
    PortalTrips(PortalsPlugin plugin, DestinationChunks chunks, LongSupplier clock) throws Exception {
        this.plugin = plugin;
        this.chunks = chunks;
        this.clock = clock;
        store = new TripStore(plugin.getDataFolder().toPath().resolve("trips.yml"), plugin.core().data().files());
    }
    /** Internal, not API. */
    public Map<String,PortalTrip> renameStop(String old, String name) throws java.io.IOException {
        return store.renameStop(old,name);
    }
    /** Internal, not API. */
    public void restoreStops(Map<String,PortalTrip> before) throws java.io.IOException { store.restoreStops(before); }
    /** Internal, not API. */
    public List<PortalTrip> saved(Player player) {
        return store.all(player.getUniqueId()).stream().sorted(Comparator.comparing(PortalTrip::id)).toList();
    }
    /** Internal, not API. */
    public boolean previewing(Player player,PortalTrip trip) {
        Preview preview=previews.get(player.getUniqueId());
        return preview!=null && preview.trip().equals(trip);
    }
    /** Internal, not API. */
    public boolean active(Player player) {
        return active.containsKey(player.getUniqueId());
    }
    /** Internal, not API. */
    public void close() {
        active.clear();
        previews.clear();
        moving.clear();
    }
    /** Internal, not API. */
    public List<String> suggest(Player player, String[] args) {
        if (!player.hasPermission("vystormportals.use") || args.length == 0) return List.of();
        String action = args[0].toLowerCase(Locale.ROOT), prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> candidates;
        if (args.length == 1) {
            candidates = new ArrayList<>(List.of("save", "list", "show", "start", "confirm", "cancel", "delete"));
            Journey journey = active.get(player.getUniqueId());
            if (journey != null && journey.next > 1) candidates.add(journey.paused ? "resume" : "pause");
        }
        else if (args.length==2 && action.equals("save")) {
            String name=prefix.isEmpty()?"trip":prefix;
            candidates=name.matches("[a-z0-9_-]{1,24}")?List.of(name):List.of();
        }
        else if (args.length == 2 && Set.of("show", "start", "delete").contains(action))
            candidates = store.all(player.getUniqueId()).stream().map(PortalTrip::id).sorted().toList();
        else if (action.equals("save") && args.length >= 3 && args.length <= 10) {
            Set<String> used = new HashSet<>(Arrays.stream(args).skip(2).limit(args.length - 3).map(s -> s.toLowerCase(Locale.ROOT)).toList());
            candidates = plugin.portals().values().stream().filter(p -> !used.contains(p.id()) && !(PortalSwitches.maintenance(plugin.getConfig()) && p.paused()) && plugin.allowed(player, p)
                    && plugin.getServer().getWorld(p.frame().world()) != null).map(Portal::id).sorted().toList();
        } else return List.of();
        return candidates.stream().filter(candidate -> candidate.startsWith(prefix)).toList();
    }
    /** Internal, not API. */
    public void command(Player player, String raw) {
        if (!player.hasPermission("vystormportals.use")) {
            plugin.say(player, "denied");
            return;
        }
        String[] args = raw == null || raw.isBlank() ? new String[]{"list"} : raw.strip().split("\\s+");
        String action = args[0].toLowerCase(Locale.ROOT), id = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        UUID owner = player.getUniqueId();
        boolean valid = switch (action) {
            case "pause", "resume", "cancel", "confirm", "list" -> args.length == 1;
            case "delete", "show", "start" -> args.length == 2;
            case "save" -> args.length >= 4 && args.length <= 10;
            default -> false;
        };
        if (!valid) {
            plugin.say(player, "trip-usage");
            return;
        }
        try {
            if (action.equals("pause") || action.equals("resume")) {
                Journey journey = active.get(owner);
                if (journey == null || journey.next <= 1) { plugin.say(player,"trip-unavailable"); return; }
                String stop = journey.preview.portals().get(journey.next - 1).id();
                if (action.equals("pause")) {
                    journey.paused = true;
                    plugin.say(player,"trip-paused",stop);
                } else if (journey.paused && sameSpot(player.getLocation(),journey.anchor)) {
                    journey.paused = false;
                    journey.waitAt(clock.getAsLong(),journey.next - 1);
                    plugin.say(player,"trip-started",journey.preview.trip().id());
                } else if (journey.paused) plugin.say(player,"trip-paused",stop);
                return;
            }
            if (action.equals("cancel")) {
                cancel(player, "trip-cancelled");
                return;
            }
            if (action.equals("confirm")) {
                confirm(player);
                return;
            }
            if (action.equals("list")) {
                plugin.say(player, "trip-list", String.join(", ", store.all(owner).stream().map(PortalTrip::id).toList()));
                return;
            }
            if (action.equals("save") && args.length >= 4) {
                if (!id.matches("[a-z0-9_-]{1,24}")) { plugin.say(player,"trip-name"); return; }
                List<String> stops = Arrays.stream(args).skip(2).map(s -> s.toLowerCase(Locale.ROOT)).toList();
                Set<String> unique = new HashSet<>();
                for (String stop : stops) {
                    if (!unique.add(stop)) { plugin.say(player,"trip-repeat",stop); return; }
                    if (!stop.matches("[a-z0-9_-]{1,40}")) { plugin.say(player,"trip-stop-unavailable",stop); return; }
                }
                int limit = store.limit(owner,id);
                if (limit > 0) { plugin.say(player,"trip-limit",limit); return; }
                PortalTrip trip = new PortalTrip(id, owner, stops);
                if (resolve(player, trip, true) == null) {
                    return;
                }
                PortalTrip previous = store.get(owner, id);
                if (previous != null && !previous.equals(trip)) {
                    plugin.confirm(player, "qol.save", id + " → " + String.join(" → ", trip.stops()), () -> {
                        if (!Objects.equals(store.get(owner,id), previous) || resolve(player,trip) == null) return;
                        try {
                            store.put(trip);
                            invalidate(owner,id);
                            plugin.say(player,"trip-saved",id);
                        } catch (java.io.IOException failure) { plugin.say(player,"failed"); }
                    }, () -> {});
                    return;
                }
                store.put(trip);
                plugin.say(player, "trip-saved", id);
                return;
            }
            PortalTrip trip = store.get(owner, id);
            if (trip == null) {
                plugin.say(player, "trip-missing");
                return;
            }
            if (action.equals("delete")) {
                store.remove(trip);
                invalidate(owner,id);
                plugin.say(player, "trip-deleted", id);
                return;
            }
            if (action.equals("show") || action.equals("start")) {
                List<Portal> route = resolve(player, trip, true);
                if (route == null) {
                    return;
                }
                plugin.say(player, "trip-preview", id, String.join(" → ", trip.stops()));
                // Keep short route previews as released. Long tours have an explicit coordinate listing in "show".
                if (action.equals("show") || route.size() <= 3) for (int i = 0; i < route.size(); i++) {
                    Portal portal = route.get(i);
                    Point3 at = portal.frame().origin();
                    World world = plugin.getServer().getWorld(portal.frame().world());
                    plugin.say(player, "trip-stop", i + 1, portal.id(), world.getName(), (int)Math.floor(at.x()), (int)Math.floor(at.y()), (int)Math.floor(at.z()), portal.warmupTicks() / 20.0);
                }
                if (action.equals("start")) {
                    if (active(player)) {
                        plugin.say(player, "trip-busy");
                        return;
                    }
                    previews.put(owner, new Preview(trip, route, clock.getAsLong() + 30000));
                    plugin.say(player, "trip-confirm");
                }
                return;
            }
        } catch (IllegalArgumentException invalid) {
            plugin.say(player, "trip-usage");
            return;
        } catch (java.io.IOException failure) {
            plugin.getLogger().warning("Cannot save portal itinerary: " + failure);
            plugin.say(player, "failed");
            return;
        }
        plugin.say(player, "trip-usage");
    }
    private List<Portal> resolve(Player player, PortalTrip trip) {
        return resolve(player, trip, false);
    }
    private List<Portal> resolve(Player player, PortalTrip trip, boolean explain) {
        List<Portal> route = new ArrayList<>();
        for (String id : trip.stops()) {
            Portal portal = plugin.portals().get(id);
            String reason = null;
            if (portal == null || !plugin.allowed(player,portal)) reason = "trip-stop-unavailable";
            else if (PortalSwitches.maintenance(plugin.getConfig()) && portal.paused()) reason = "status-paused";
            else if (!plugin.hoursOpen(portal)) reason = "trip-stop-hours";
            else if (plugin.getServer().getWorld(portal.frame().world()) == null) reason = "trip-stop-world";
            else if (portal.shape() != Portal.Shape.UPRIGHT && loaded(portal) && !plugin.reachable(portal)) reason = "trip-stop-frame";
            if (reason != null) {
                if (explain) plugin.say(player,reason,id);
                return null;
            }
            route.add(portal);
        }
        return List.copyOf(route);
    }
    private boolean loaded(Portal portal) {
        Point3 at = portal.frame().origin();
        World world = plugin.getServer().getWorld(portal.frame().world());
        if (world == null) return false;
        if (portal.flat()) {
            FlatPortals.Hole hole = FlatPortals.Hole.of(portal.frame());
            for (int x = (hole.minX() - 1) >> 4; x <= (hole.minX() + hole.width()) >> 4; x++)
                for (int z = (hole.minZ() - 1) >> 4; z <= (hole.minZ() + hole.depth()) >> 4; z++)
                    if (!world.isChunkLoaded(x,z)) return false;
            return true;
        }
        if (portal.shape() == Portal.Shape.DOOR)
            return DoorPortals.cells(portal.frame()).stream().allMatch(cell -> world.isChunkLoaded(cell.x() >> 4,cell.z() >> 4));
        return world.isChunkLoaded((int)Math.floor(at.x()) >> 4, (int)Math.floor(at.z()) >> 4);
    }

    private void confirm(Player player) {
        Preview preview = previews.get(player.getUniqueId());
        long now = clock.getAsLong();
        if (preview == null || now >= preview.expires()) {
            plugin.say(player, "trip-expired");
            return;
        }
        if (active.size() >= 16 || active(player)) {
            plugin.say(player, "trip-busy");
            return;
        }
        if (!preview.portals().equals(resolve(player, preview.trip()))) {
            plugin.say(player, "trip-unavailable");
            return;
        }
        Portal origin = preview.portals().getFirst();
        Location at = player.getLocation();
        Point3 p = origin.frame().origin();
        if (!at.getWorld().getUID().equals(origin.frame().world()) || at.distanceSquared(new Location(at.getWorld(), p.x(), p.y(), p.z())) > 16
                || player.isInsideVehicle() || !player.getPassengers().isEmpty()) {
                    plugin.say(player, "trip-origin", origin.id());
                    return;
                }
        if (!plugin.mayDepart(player, origin, true)) return;
        previews.remove(player.getUniqueId());
        active.put(player.getUniqueId(), new Journey(preview, at, now));
        plugin.say(player, "trip-started", preview.trip().id());
    }
    /** Internal, not API. */
    public void tick(long serverTick) {
        long now = clock.getAsLong();
        previews.entrySet().removeIf(entry -> now >= entry.getValue().expires());
        for (var entry : List.copyOf(active.entrySet())) {
            Player player = plugin.getServer().getPlayer(entry.getKey());
            Journey journey = entry.getValue();
            if (player == null || !player.isOnline()) {
                active.remove(entry.getKey(), journey);
                continue;
            }
            Regions.or(plugin.regions()).with(player, () -> leg(player, journey, serverTick, now));
        }
    }

    /** One tick of a journey, on the player's thread. */
    private void leg(Player player, Journey journey, long serverTick, long now) {
        {
            if (active.get(player.getUniqueId()) != journey) return;
            if (player.isDead() || player.isInsideVehicle() || !player.getPassengers().isEmpty() || !journey.paused && !sameSpot(player.getLocation(), journey.anchor)) {
                cancel(player, "trip-cancelled");
                return;
            }
            if (now >= journey.expires || !journey.paused && now >= journey.legDeadline) {
                cancel(player, "trip-timeout");
                return;
            }
            if (journey.paused) return;
            Portal destination = journey.preview.portals().get(journey.next);
            chunks.touch(destination.frame(), serverTick);
            if (now < journey.due && serverTick % 20 != 0) return;
            if (!journey.preview.portals().equals(resolve(player, journey.preview.trip()))) {
                cancel(player, "trip-unavailable");
                return;
            }
            if (now < journey.due || !loaded(destination)) return;
            World world = plugin.getServer().getWorld(destination.frame().world());
            Point3 base = destination.frame().global(new Point3(0, .05, .8));
            float yaw = player.getLocation().getYaw(), pitch = player.getLocation().getPitch();
            double height = player.getHeight();
            // Folia (2026-12): the arrival is read on the destination's region thread, the player travels from his own
            Regions.or(plugin.regions()).via(new Location(world, base.x(), base.y(), base.z()), player, () -> {
                Point3 point = base;
                if (destination.flat()) {   // 1.28.0: beside a floor portal, below a ceiling portal
                    var exits = PortalShapes.exits(destination, destination, point, yaw, height,
                            (p, h) -> world.isChunkLoaded((int) Math.floor(p.x()) >> 4, (int) Math.floor(p.z()) >> 4) && plugin.safe(new Location(world, p.x(), p.y(), p.z()), h));
                    if (!exits.isEmpty()) point = exits.getFirst().position();
                }
                Location arrival = new Location(world, point.x(), point.y(), point.z(), yaw, pitch);
                if (!world.isChunkLoaded(arrival.getBlockX()>>4, arrival.getBlockZ()>>4)) return new Arrival(null, null);
                return new Arrival(arrival, plugin.safe(arrival, height) ? null : "trip-unsafe");
            }, found -> { arrive(player, journey, destination, found, now); return true; });
        }
    }

    /** What the destination's region found: the arrival, or why not (null problem and null place: try again later). */
    private record Arrival(Location at, String problem) {}

    /** The teleport of one leg, on the player's thread. */
    private void arrive(Player player, Journey journey, Portal destination, Arrival found, long now) {
        {
            if (active.get(player.getUniqueId()) != journey) return;
            if (found.at() == null) return;
            if (found.problem() != null) {
                cancel(player, found.problem());
                return;
            }
            Location arrival = found.at();
            if (!plugin.mayDepart(player, journey.preview.portals().get(journey.next - 1), true)) {
                cancel(player, null);
                return;
            }
            moving.add(player.getUniqueId());
            try {
                Regions.or(plugin.regions()).teleport(player, arrival, travelled -> {
                    moving.remove(player.getUniqueId());
                    landed(player, journey, destination, arrival, travelled, now);
                });
            } catch (RuntimeException failure) {
                moving.remove(player.getUniqueId());
                cancel(player, "trip-unavailable");
                plugin.getLogger().warning("Portal itinerary teleport failed: " + failure);
            }
        }
    }

    /** After the teleport of one leg, on the player's thread. */
    private void landed(Player player, Journey journey, Portal destination, Location arrival, boolean travelled, long now) {
        {
            if (active.get(player.getUniqueId()) != journey) return;
            if (!player.isOnline() || player.isDead()) {
                cancel(player, null);
                return;
            }
            if (!travelled) {
                cancel(player, "cancelled");
                return;
            }
            if (!sameSpot(player.getLocation(), arrival)) {
                cancel(player, "trip-unavailable");
                return;
            }
            player.setVelocity(new Vector());
            player.setFallDistance(0);
            journey.anchor = player.getLocation().clone();
            plugin.tripCooldown(player);

            if (++journey.next >= journey.preview.portals().size()) {
                active.remove(player.getUniqueId());
                plugin.say(player, "trip-complete", journey.preview.trip().id(), destination.id());
            } else {
                journey.waitAt(now, journey.next - 1);
                plugin.say(player, "trip-arrived", destination.id(), journey.next, journey.preview.portals().size(), (journey.due - now) / 1000.0);
            }
        }
    }
    static boolean sameSpot(Location at, Location anchor) {
        return Objects.equals(at.getWorld(), anchor.getWorld()) && at.distanceSquared(anchor) <= 1.25 * 1.25;
    }
    private void invalidate(UUID owner, String id) {
        previews.computeIfPresent(owner,(key,p) -> p.trip().id().equals(id) ? null : p);
        active.computeIfPresent(owner,(key,j) -> j.preview.trip().id().equals(id) ? null : j);
    }

    private void cancel(Player player, String message) {
        active.remove(player.getUniqueId());
        previews.remove(player.getUniqueId());
        if (message != null) plugin.say(player, message);
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        cancel(event.getPlayer(), null);
    }
    @EventHandler public void respawn(PlayerRespawnEvent event) {
        cancel(event.getPlayer(), null);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void move(PlayerMoveEvent event) {
        if (event instanceof PlayerTeleportEvent || event.getTo() == null) return;
        Journey journey = active.get(event.getPlayer().getUniqueId());
        if (journey != null && !journey.paused && !sameSpot(event.getTo(), journey.anchor)) cancel(event.getPlayer(), "trip-cancelled");
    }
    /** A foreign teleport ends the itinerary: read in Core's stage OBSERVE, so only for a teleport nobody cancelled. Internal, not API. */
    public void handleSharedEvents(Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages) {
        stages.handle(plugin.owner, PlayerTeleportEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE, this::teleport);
    }
    /** Stage OBSERVE, registered in {@link #handleSharedEvents}. */
    public void teleport(PlayerTeleportEvent event) {
        if (active(event.getPlayer()) && !moving.contains(event.getPlayer().getUniqueId())) cancel(event.getPlayer(), "trip-cancelled");
    }
}
