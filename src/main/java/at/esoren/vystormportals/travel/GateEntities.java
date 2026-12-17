package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.EntityTravel;
import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.travel.internal.GateRules;
import at.esoren.vystormportals.travel.internal.TravelGate;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import Vystorm.vystorm_core.visual.Point3;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Moves non-player entities through gates and tracks pursuing mobs. Server thread only. Internal, not API. */
public final class GateEntities {
    private final TravelGates runtime;

    GateEntities(TravelGates runtime) { this.runtime = runtime; }

    /**
     * Entities at open gates (1.29.0, travel-gates.entities): mobs, animals, items, projectiles and empty vehicles
     * that get into a gate come out at its other end, also at a home gate, and mobs that hunted a player when he
     * walked in are led to the gate and hunt him again on the other side.
     */
    void entities(long now) {
        java.util.concurrent.atomic.AtomicInteger moved = new java.util.concurrent.atomic.AtomicInteger();
        EntityTravel.Options options = EntityTravel.Options.read(runtime.plugin.getConfig());
        if (!options.enabled()) return;
        for (TravelGates.Gate gate : runtime.all()) {
            if (now < gate.ready) continue;
            for (int e = 0; e < 2; e++) {
                TravelGates.Side side = new TravelGates.Side(gate, e);
                TravelGate shape = side.here().shape;
                World world = shape == null ? null : runtime.plugin.getServer().getWorld(shape.world());
                Point3 c = shape == null ? null : shape.centre();
                if (world == null || !world.isChunkLoaded((int) Math.floor(c.x()) >> 4, (int) Math.floor(c.z()) >> 4)) continue;
                // Folia (2026-12): the entities of each gate end are looked at on its region's thread (at once on Paper)
                int end = e;
                runtime.regions().at(new Location(world, c.x(), c.y(), c.z()), () -> entities(side, end, shape, world, c, options, moved, now));
            }
        }
        // players are cleared by their own moves; an entity is let out once it was not seen in a gate end this tick
        // (Folia: for a few ticks, as the gate ends are looked at on their own threads)
        long gone = now - (runtime.regions().threaded() ? 5 : 0);
        runtime.inside.keySet().removeIf(id -> runtime.seenAt.getOrDefault(id, Long.MIN_VALUE) < gone && runtime.plugin.getServer().getPlayer(id) == null);
    }

    /** The entities in one gate end, on the thread of its region. */
    private void entities(TravelGates.Side side, int e, TravelGate shape, World world, Point3 c, EntityTravel.Options options, java.util.concurrent.atomic.AtomicInteger moved, long now) {
        TravelGates.Gate gate = side.gate();
        if (options.mobs() && now % 10 == 0) lead(gate, e, world, shape);
        double reach = Math.max(shape.width(), shape.height()) / 2.0 + TravelGate.REACH + 1;
        for (org.bukkit.entity.Entity entity : world.getNearbyEntities(new Location(world, c.x(), c.y(), c.z()), reach, reach, reach)) {
            if (!gateMayCarry(entity, options) || entity.isDead() || entity.isInsideVehicle() || !entity.getPassengers().isEmpty() || GateCompany.leashed(entity)) continue;
            Location l = entity.getLocation();
            if (!shape.contains(l.getX(), l.getY(), l.getZ())) continue;
            UUID id = entity.getUniqueId();
            runtime.seenAt.put(id, now);
            if (runtime.inside.get(id) == side.here() || moved.get() >= Math.min(16, options.perTick())) continue;
            // at a warp or spawn the return end takes back only what came through: things standing at the
            // destination stay there (a home is the opener's own place, its animals may come to him)
            if (e == 1 && (gate.kind != TravelGates.Kind.HOME || !PortalSwitches.on(runtime.plugin.getConfig(), "travel-gates.bring-from-home")) && !gate.travellers.contains(id) && !gate.hunters.containsKey(id)) continue;
            // a mob that fights somebody in front of this gate stays and fights
            if (GateCompany.fightsHere(entity, new Location(world, c.x(), c.y(), c.z()), 8)) continue;
            if (send(entity, side)) moved.incrementAndGet();
        }
    }

    /**
     * Without a pathfinder (Spigot) a hunter within this many blocks of the gate follows through it after the time it
     * would need to walk there ({@link #followTicks}). Internal, not API. */
    public static final double FOLLOW_NEAR = 12;

    /**
     * Leads the mobs that hunted somebody who walked into this end to the gate (Paper); without Paper's pathfinder a
     * hunter within {@link #FOLLOW_NEAR} blocks of the gate follows through it after its walking time.
     */
    private void lead(TravelGates.Gate gate, int end, World world, TravelGate shape) {
        if (gate.hunters.isEmpty()) return;
        Point3 f = shape.floor() ? shape.centre() : shape.entry().global(new Point3(0, 0, .6));
        Location goal = new Location(world, f.x(), shape.floor() ? shape.base().y() + 1 : shape.base().y(), f.z());
        List<org.bukkit.entity.Mob> follow = new ArrayList<>();
        List<org.bukkit.entity.Mob> elsewhere = new ArrayList<>();
        for (var it = gate.hunters.entrySet().iterator(); it.hasNext(); ) {
            var hunt = it.next();
            if (hunt.getValue().end() != end) continue;
            if (!(runtime.plugin.getServer().getEntity(hunt.getKey()) instanceof org.bukkit.entity.Mob mob) || mob.isDead()) { it.remove(); continue; }
            if (!mob.getWorld().equals(world) || mob.getLocation().distanceSquared(goal) > (TravelGates.HUNT_RANGE + 8) * (TravelGates.HUNT_RANGE + 8)) continue;
            // Folia (2026-12): a hunter in another region is led on its own thread (never on Paper)
            if (!runtime.regions().owns(mob)) { elsewhere.add(mob); continue; }
            if (follows(mob, hunt.getValue(), goal)) follow.add(mob);
        }
        for (org.bukkit.entity.Mob mob : follow) send(mob, new TravelGates.Side(gate, end));   // send() takes the hunt off the list
        for (org.bukkit.entity.Mob mob : elsewhere) runtime.regions().with(mob, () -> {
            TravelGates.Hunt hunt = gate.hunters.get(mob.getUniqueId());
            if (hunt != null && !mob.isDead() && mob.getWorld().equals(world) && follows(mob, hunt, goal)) send(mob, new TravelGates.Side(gate, end));
        });
    }

    /** Whether a hunter goes through now: it cannot be led (or is near without a way) and had its walking time. */
    private boolean follows(org.bukkit.entity.Mob mob, TravelGates.Hunt hunt, Location goal) {
        double away = mob.getLocation().distance(goal);
        return !(GateCompany.walk(mob, goal) || away > FOLLOW_NEAR || runtime.tick - hunt.since() < GateRules.followTicks(away));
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

    private boolean send(org.bukkit.entity.Entity entity, TravelGates.Side side) {
        TravelPoints.Point a = side.other().arrival;
        World world = runtime.plugin.getServer().getWorld(a.world());
        if (world == null || !world.isChunkLoaded((int) Math.floor(a.x()) >> 4, (int) Math.floor(a.z()) >> 4)) return false;
        Location l = entity.getLocation();
        Location wanted = new Location(world, a.x(), a.y(), a.z(), Float.isNaN(a.yaw()) ? l.getYaw() : a.yaw(), l.getPitch());
        double height = Math.max(.25, entity.getHeight());
        // Folia (2026-12): the arrival is read on its region's thread, the entity travels from its own (at once on Paper)
        return runtime.regions().via(wanted, entity, () -> runtime.plugin.settle(wanted, height), location -> location != null && send(entity, side, world, location));
    }

    /** The second half of {@link #send(org.bukkit.entity.Entity, Side)}, on the entity's thread. */
    private boolean send(org.bukkit.entity.Entity entity, TravelGates.Side side, World world, Location location) {
        UUID id = entity.getUniqueId();
        Vector velocity = entity.getVelocity();
        return runtime.regions().teleport(entity, location, moved -> { if (moved) sent(entity, id, velocity, side, world, location); });
    }

    /** After an entity came out at the other end of a gate. */
    private void sent(org.bukkit.entity.Entity entity, UUID id, Vector velocity, TravelGates.Side side, World world, Location location) {
        runtime.opening.placeFar(side.gate());
        runtime.inside.put(id, side.other());
        if (!side.gate().used && side.gate().cost > 0) {
            Player opener = runtime.plugin.getServer().getPlayer(side.gate().opener);
            if (opener != null) runtime.plugin.say(opener,"gate.entity-used",entity.getType().name(),(long)side.gate().cost);
        }
        side.gate().used = true;   // carried things count as a use: no energy back
        if (side.end() == 0 && side.gate().travellers.add(id) && side.other().shape != null) side.gate().expires = Math.max(side.gate().expires,runtime.tick + 60);
        // cross-world teleports can replace the entity instance
        org.bukkit.entity.Entity arrived = runtime.plugin.getServer().getEntity(id);
        if (arrived == null) arrived = entity;
        arrived.setFallDistance(0);
        if (arrived instanceof org.bukkit.entity.Projectile || arrived instanceof org.bukkit.entity.Item) {
            // keep the speed, turned into the arrival view direction
            double speed = Math.sqrt(velocity.getX() * velocity.getX() + velocity.getZ() * velocity.getZ());
            Vector forward = location.getDirection().setY(0);
            if (forward.lengthSquared() > 1e-6) arrived.setVelocity(forward.normalize().multiply(speed).setY(velocity.getY()));
        }
        for (Player viewer : world.getPlayers()) runtime.regions().with(viewer, () -> {
            if (viewer.getWorld() == world && runtime.mayEnter(viewer, side.gate(), 1 - side.end()) && PortalsPlugin.effect(viewer,"particles") && viewer.getLocation().distanceSquared(location) <= 48 * 48)
                viewer.spawnParticle(Particle.REVERSE_PORTAL, location, 6, .15, .15, .15, .02);
        });
        TravelGates.Hunt hunt = side.gate().hunters.remove(id);
        if (hunt != null && hunt.hunts() && arrived instanceof org.bukkit.entity.Mob mob) {   // followers do not attack
            Player prey = runtime.plugin.getServer().getPlayer(hunt.player());
            if (prey != null && prey.getWorld().equals(world) && !prey.isDead() && prey.getGameMode() != GameMode.CREATIVE && prey.getGameMode() != GameMode.SPECTATOR) mob.setTarget(prey);
        }
    }
}
