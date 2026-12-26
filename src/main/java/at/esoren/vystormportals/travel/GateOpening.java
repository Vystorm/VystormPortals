package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.travel.internal.GateRules;
import at.esoren.vystormportals.travel.internal.TravelGate;
import at.esoren.vystormportals.travel.storage.PortalEnergy;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import Vystorm.vystorm_core.visual.Point3;
import java.io.IOException;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/** Prepares destination chunks and places both gate ends or teleports directly. Server thread only. */
final class GateOpening {
    private final TravelGates runtime;

    GateOpening(TravelGates runtime) { this.runtime = runtime; }

    // ---- opening --------------------------------------------------------------------------------------------------

    /** Opens a gate for the player; replaces their previous gate. */
    void open(Player player, TravelGates.Kind kind, String name, TravelPoints.Point target) { open(player, kind, name, target, true, true); }

    /**
     * Opens a gate for the player (replacing their previous gate), or with {@code gate = false} (spawn.use-gate off)
     * travels at once; both with the same cooldown and, when {@code charge}, the same portal energy.
     */
    void open(Player player, TravelGates.Kind kind, String name, TravelPoints.Point target, boolean gateWanted, boolean charge) {
        open(player, kind, name, target, gateWanted, charge, null, null);
    }

    /**
     * The random teleport's gate (1.35.0): in the floor about {@code random-teleport.distance-ahead} blocks ahead with
     * the model of the destination's surface ({@code columns}), else where an ordinary gate would form. True = the
     * gate is open (forming).
     */
    boolean openRandom(Player player, String name, TravelPoints.Point target, boolean charge, java.util.List<at.esoren.vystormportals.travel.internal.Diorama.Column> columns) {
        at.esoren.vystormportals.travel.internal.RtpClasses.Settings rtp = runtime.random.settings;
        Location l = player.getLocation();
        int y = (int) Math.ceil(l.getY() - 0.01);
        TravelGate shape = TravelGate.placeFloorAhead(player.getWorld().getUID(), l.getBlockX(), y, l.getBlockZ(), TravelGate.facing(l.getYaw()),
                rtp.holeSize(), rtp.distanceAhead(), probe(player.getWorld()));
        return open(player, TravelGates.Kind.RANDOM, name, target, true, charge, shape == null ? place(player) : shape, columns);
    }

    private boolean open(Player player, TravelGates.Kind kind, String name, TravelPoints.Point target, boolean gateWanted, boolean charge,
                         TravelGate chosen, java.util.List<at.esoren.vystormportals.travel.internal.Diorama.Column> columns) {
        World destination = runtime.plugin.getServer().getWorld(target.world());
        if (destination == null) { runtime.plugin.say(player, "unavailable"); return false; }
        if (player.isInsideVehicle()) { runtime.plugin.say(player, "gate.vehicle"); return false; }
        long wait = runtime.cooldown.getOrDefault(player.getUniqueId(), 0L) - runtime.tick;
        if (wait > 0 && !player.hasPermission("vystormportals.energy.bypass")) { runtime.plugin.say(player, "gate.cooldown", (wait + 19) / 20); return false; }
        if (!gateWanted) { direct(player, target, charge); return true; }
        TravelGate shape = chosen != null ? chosen : place(player);
        if (shape == null) { runtime.plugin.say(player, "gate.no-room"); return false; }
        TravelGates.Gate previous = runtime.gates.get(player.getUniqueId());
        double credit = previous != null && !previous.used ? previous.cost : 0;
        double cost = 0;
        PortalEnergy.Rules rules = runtime.energy.rules();
        if (charge && rules.enabled() && !player.hasPermission("vystormportals.energy.bypass")) {
            double distance = destination.equals(player.getWorld())
                    ? Math.sqrt(shape.centre().distanceSquared(new Point3(target.x(), target.y(), target.z()))) : -1;
            cost = rules.cost(distance);
        }
        long now = runtime.clock.getAsLong();
        if (!runtime.energy.replace(player.getUniqueId(), credit, cost, now)) {
            double available = Math.min(rules.max(),runtime.energy.current(player.getUniqueId(),now) + credit);
            runtime.plugin.say(player, rules.perMinute() == 0 ? "gate.no-recharge" : "gate.no-energy",
                    (long) cost, (long) available, runtime.plugin.duration(player, rules.secondsUntil(available,cost)));
            return false;
        }
        runtime.close(player.getUniqueId(), false);
        if (cost > 0) showEnergy(player,cost);
        // 1.29.0: the gate forms for build-time seconds (upgrade), then stays open for the opener's open time
        int build = runtime.upgrades.buildTicks(player.getUniqueId()), open = runtime.upgrades.openTicks(player.getUniqueId());
        TravelGates.Gate gate = new TravelGates.Gate(shape, player.getUniqueId(), kind, name, target, runtime.tick + build, runtime.tick + build + open, cost,
                runtime.doorLook() ? TravelGate.Size.DOOR : runtime.upgrades.size(player.getUniqueId()));
        gate.build = build;
        runtime.gates.put(player.getUniqueId(), gate);
        runtime.cooldown.put(player.getUniqueId(), runtime.tick + runtime.settings.cooldownTicks());
        runtime.chunks.touch(gate.exit, runtime.tick);
        if (columns != null && shape.floor()) { gate.columns = java.util.List.copyOf(columns); runtime.models.show(gate); }
        if (build <= 0) { ready(gate, player.getWorld()); return true; }
        Point3 c = shape.centre();
        if (PortalsPlugin.effect(player,"sound")) player.playSound(new Location(player.getWorld(), c.x(), c.y(), c.z()), "minecraft:block.respawn_anchor.charge", 0.6f, 1.2f);
        runtime.plugin.actionBar(player, "gate.forming-bar", (build + 19) / 20);
        return true;
    }

    /** The gate has formed: sound, particles and the line that names how long it stays open. */
    void ready(TravelGates.Gate gate, World world) {
        gate.announced = true;
        Point3 c = gate.shape.centre();
        Location at = new Location(world, c.x(), c.y(), c.z());
        for (Player viewer : world.getPlayers()) runtime.regions().with(viewer, () -> {
            if (viewer.getWorld() != world || !runtime.mayEnter(viewer, gate) || viewer.getLocation().distanceSquared(at) > 48 * 48) return;
            if (PortalsPlugin.effect(viewer,"sound")) viewer.playSound(at, "minecraft:block.beacon.activate", 0.6f, 1.6f);
            if (PortalsPlugin.effect(viewer,"particles")) viewer.spawnParticle(Particle.REVERSE_PORTAL, at, 60, 0.6, 0.6, 0.6, 0.05);
        });
        Player opener = runtime.plugin.getServer().getPlayer(gate.opener);
        if (opener != null) runtime.regions().with(opener, () -> runtime.plugin.actionBar(opener, gate.kind == TravelGates.Kind.HOME ? "gate.opened-home" : gate.kind == TravelGates.Kind.SPAWN ? "gate.opened-spawn"
                : gate.kind == TravelGates.Kind.RANDOM ? "gate.opened-random" : runtime.settings.shareWarps() ? "gate.opened-warp" : "gate.opened-private",
                gate.name, (gate.expires - gate.ready) / 20));
    }

    /**
     * Places the gate at the destination once its blocks are loaded (1.29.0): behind the arrival point, so everybody
     * who came through can turn round and walk back while the gate is open. No room there: the way stays one-way.
     */
    void placeFar(TravelGates.Gate gate) {
        if (gate.farTried) return;
        World world = runtime.plugin.getServer().getWorld(gate.target.world());
        if (world == null) { gate.farTried = true; return; }
        TravelPoints.Point t = gate.target;
        if (!world.isChunkLoaded((int) Math.floor(t.x()) >> 4, (int) Math.floor(t.z()) >> 4)) return;
        // Folia (2026-12): the blocks there are read on their region's thread (at once on Paper)
        if (!gate.placing.compareAndSet(false, true)) return;
        runtime.regions().at(new Location(world, t.x(), t.y(), t.z()), () -> {
            try {
                if (gate.farTried) return;
                gate.farTried = true;
                if (!runtime.plugin.getConfig().getBoolean("travel-gates.return", true)) return;
                if (gate.kind == TravelGates.Kind.RANDOM && !runtime.random.settings.returnGate()) return;   // 1.35.0: one-way unless random-teleport.return
                TravelGate.Size size = gate.shape.floor() ? gate.size : new TravelGate.Size(gate.shape.width(), gate.shape.height());   // both ends alike
                gate.ends[1].shape = TravelGate.placeBehind(t.world(), t.x(), t.y(), t.z(), Float.isNaN(t.yaw()) ? 0 : t.yaw(), size, probe(world));
                if (gate.ends[1].shape == null) {
                    Player opener = runtime.plugin.getServer().getPlayer(gate.opener);
                    if (opener != null) runtime.regions().with(opener, () -> warnOneWay(opener,gate));
                }
            } finally { gate.placing.set(false); }
        });
    }

    void warnOneWay(Player player, TravelGates.Gate gate) {
        if (gate.kind == TravelGates.Kind.RANDOM && !runtime.random.settings.returnGate()) return;   // 1.35.0: one-way on purpose
        if (gate.oneWayWarnings.add(player.getUniqueId())) runtime.plugin.say(player,"gate.one-way");
    }

    /** spawn.use-gate false: cooldown and energy as for a gate, then the teleport at once (energy back when it fails). */
    private void direct(Player player, TravelPoints.Point target, boolean charge) {
        World world = runtime.plugin.getServer().getWorld(target.world());
        Location location = exact(player, target);
        double cost = 0;
        PortalEnergy.Rules rules = runtime.energy.rules();
        long now = runtime.clock.getAsLong();
        if (charge && rules.enabled() && !player.hasPermission("vystormportals.energy.bypass")) {
            double distance = world.equals(player.getWorld()) ? player.getLocation().distance(location) : -1;
            cost = rules.cost(distance);
            try {
                if (!runtime.energy.take(player.getUniqueId(), cost, now)) {
                    double have = runtime.energy.current(player.getUniqueId(), now);
                    runtime.plugin.say(player, rules.perMinute() == 0 ? "gate.no-recharge" : "gate.no-energy", (long) cost, (long) Math.floor(have), runtime.plugin.duration(player, rules.secondsUntil(have, cost)));
                    return;
                }
            } catch (IOException failure) { runtime.plugin.say(player, "failed"); return; }
        }
        double paid = cost;
        arrive(player, location, arrived -> {
            if (!arrived) {
                if (paid > 0) try { runtime.energy.refund(player.getUniqueId(), paid, runtime.clock.getAsLong()); } catch (IOException ignored) { }
                return;
            }
            if (paid > 0) showEnergy(player, paid);
            runtime.cooldown.put(player.getUniqueId(), runtime.tick + runtime.settings.cooldownTicks());
        });
    }

    /** Loads the arrival chunk, checks the place and teleports; the answer names why not. */
    private void arrive(Player player, Location location, java.util.function.Consumer<Boolean> done) {
        Location exact = location;
        double height = player.getHeight();
        // Folia (2026-12): the place is read on its region's thread, the player travels from his own (at once on Paper)
        runtime.regions().via(exact, player, () -> runtime.plugin.settle(exact, height), at -> {
            if (at == null) { runtime.plugin.say(player, "unsafe"); done.accept(false); return false; }
            if (at.getY() != exact.getY()) runtime.plugin.say(player, "gate.moved", (int) Math.round(at.getY() - exact.getY()));
            runtime.release(player.getUniqueId());
            return runtime.regions().teleport(player, at, moved -> {
                if (!moved) { runtime.plugin.say(player, "cancelled"); done.accept(false); return; }
                runtime.plugin.travelled(player);
                player.setFallDistance(0);
                if (PortalsPlugin.effect(player,"particles")) player.spawnParticle(Particle.REVERSE_PORTAL, at.clone().add(0, 1, 0), 40, 0.4, 0.7, 0.4, 0.05);
                if (PortalsPlugin.effect(player,"sound")) player.playSound(at, "minecraft:entity.enderman.teleport", 0.5f, 1.3f);
                done.accept(true);
            });
        });
    }

    /** The exact arrival of a stored point for this player: its position and view; a missing view keeps the player's. */
    Location exact(Player player, TravelPoints.Point p) {
        World world = runtime.plugin.getServer().getWorld(p.world());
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
        TravelGate.Size size = runtime.doorLook() ? TravelGate.Size.DOOR : runtime.upgrades.size(player.getUniqueId());
        // 1.29.0: looking down opens the gate in the floor ahead
        if (!runtime.doorLook() && l.getPitch() >= TravelGate.FLOOR_PITCH && runtime.plugin.getConfig().getBoolean("travel-gates.floor-gates", true)) {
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
        PortalEnergy.Rules rules = runtime.energy.rules();
        double value = runtime.energy.current(player.getUniqueId(), runtime.clock.getAsLong());
        try {
            runtime.plugin.core().gui().huds().of(runtime.plugin.owner).show(player, Vystorm.vystorm_core.screen.HudCard.of(Material.ENDER_PEARL,
                    runtime.plugin.plain(player, "gate.energy-title"), (long) Math.floor(value) + "/" + (long) rules.max(),
                    value / rules.max(), "-" + (long) cost).withAccent(Vystorm.vystorm_core.screen.HudCard.Accent.PURPLE), 60);
            return;
        } catch (RuntimeException hudUnavailable) { /* chat line instead */ }
        runtime.plugin.say(player, "gate.energy-used", (long) cost, (long) Math.floor(value), (long) rules.max());
    }
}
