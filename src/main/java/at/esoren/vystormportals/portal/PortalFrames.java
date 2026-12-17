package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.internal.DoorPortals;
import at.esoren.vystormportals.portal.internal.FlatPortals;
import at.esoren.vystormportals.portal.internal.PortalIntegrity;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Checks frame integrity, relights openings and synchronizes their surfaces. Server thread only. */
final class PortalFrames {
    private final PortalsPlugin runtime;

    PortalFrames(PortalsPlugin runtime) { this.runtime = runtime; }

    // ---- flat and door portals (1.28.0) -------------------------------------------------------------------------------

    private record HoleState(long tick, boolean open) {}
    final Map<String, HoleState> holes = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Whether a portal works now: upright always; a flat portal while flat-portals.enabled is on and every cell of its
     * hole is still open (read at most once a second); a door portal while doors.enabled is on and its door is there
     * and open (read every time, after the cheap checks).
     */
    boolean active(Portal portal) {
        if (portal.shape() != Portal.Shape.UPRIGHT && runtime.unlit != null && runtime.unlit.out(portal.id())) return false;
        return switch (portal.shape()) {
            case UPRIGHT -> true;
            case FLOOR, CEILING -> PortalSwitches.flat(runtime.getConfig()) && holeOpen(portal);
            case DOOR -> PortalSwitches.doors(runtime.getConfig()) && doorOpen(portal);
        };
    }

    private boolean holeOpen(Portal portal) {
        HoleState seen = holes.get(portal.id());
        if (seen != null && runtime.tick - seen.tick() < 20) return seen.open();
        World world = runtime.getServer().getWorld(portal.frame().world());
        if (world != null && !runtime.regions().owns(place(world, portal))) return elsewhere("hole:" + portal.id(), portal, world, () -> holeRead(portal, world));
        boolean open = holeRead(portal, world);
        holes.put(portal.id(), new HoleState(runtime.tick, open));
        return open;
    }

    /** Whether every frame block of the flat portal stands and every cell of its hole is open (world null: no). */
    private boolean holeRead(Portal portal, World world) {
        boolean open = world != null;
        if (open) {
            FlatPortals.Probe probe = runtime.frameProbe(world);
            FlatPortals.Hole hole = FlatPortals.Hole.of(portal.frame());
            for (BlockPosition side : hole.sides()) if (!probe.solid(side.x(), side.y(), side.z())) { open = false; break; }
            for (BlockPosition p : hole.cells()) if (!probe.open(p.x(), p.y(), p.z())) { open = false; break; }
        }
        return open;
    }

    private boolean doorOpen(Portal portal) {
        World world = runtime.getServer().getWorld(portal.frame().world());
        if (world != null && !runtime.regions().owns(place(world, portal))) return elsewhere("door:" + portal.id(), portal, world, () -> DoorPortals.open(portal.frame(), doorProbe(world)));
        return world != null && DoorPortals.open(portal.frame(), doorProbe(world));
    }

    /** Folia (2026-12): states of portals in other regions, read on their own threads (never used on Paper). */
    private final Map<String, HoleState> elsewhere = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Folia (2026-12): the state of a portal whose blocks another region owns. The answer is the one read there last
     * (no until the first read); it is read again on that region's thread at most once a second.
     */
    boolean elsewhere(String key, Portal portal, World world, java.util.function.BooleanSupplier read) {
        HoleState seen = elsewhere.get(key);
        if (seen == null || runtime.tick - seen.tick() >= 20) {
            elsewhere.put(key, new HoleState(runtime.tick, seen != null && seen.open()));
            runtime.regions().at(place(world, portal), () -> elsewhere.put(key, new HoleState(runtime.tick, read.getAsBoolean())));
        }
        return seen != null && seen.open();
    }

    /** Whether the player gets the window of this portal: flat ones only from above, doors while open and doors.view is on. */
    boolean viewable(Portal portal, Point3 eye) {
        if (portal.shape() == Portal.Shape.UPRIGHT) return true;
        if (portal.shape() == Portal.Shape.DOOR) return runtime.getConfig().getBoolean("doors.view", true) && active(portal);
        return eye.y() > portal.frame().origin().y() + FlatPortals.PLANE && active(portal);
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
    volatile Map<UUID, Set<BlockPosition>> litCells = Map.of();

    /**
     * T-325, vanilla parity: once a second every flat and door portal whose frame lies in loaded chunks is checked. A
     * missing frame block or a filled cell (by hand, explosion, piston, fire, fluid, anything) puts the portal out for
     * good, like a Nether portal; putting the block back does not light it again, flint and steel (or /vportal door)
     * does, and it keeps its name and link.
     */
    void checkFrames() {
        if (runtime.unlit == null) return;
        // Folia (2026-12): each frame is read on its region's thread; the lit cells of every portal are kept apart and
        // joined after each check (on Paper all checks run here at once, so the join below sees all of them, as before)
        Map<String, Lit> before = litByPortal;
        Map<String, Lit> next = new java.util.concurrent.ConcurrentHashMap<>();
        litByPortal = next;
        for (Portal portal : runtime.portals.values()) {
            if (portal.shape() == Portal.Shape.UPRIGHT || runtime.unlit.out(portal.id())) continue;
            if (portal.flat() ? !PortalSwitches.flat(runtime.getConfig()) : !PortalSwitches.doors(runtime.getConfig())) continue;
            World world = runtime.getServer().getWorld(portal.frame().world());
            if (world == null) continue;
            if (portal.flat() && before != null && before.containsKey(portal.id())) next.put(portal.id(), before.get(portal.id()));
            runtime.regions().at(place(world, portal), () -> checkFrame(portal, world, next));
        }
        publishLit(next);
    }

    private record Lit(UUID world, Set<BlockPosition> cells) {}
    /** The lit cells of each flat portal, from the last check of its frame. */
    private volatile Map<String, Lit> litByPortal = new java.util.concurrent.ConcurrentHashMap<>();

    /** Checks one flat or door frame on the thread of its region. */
    private void checkFrame(Portal portal, World world, Map<String, Lit> lit) {
        if (runtime.unlit.out(portal.id())) { lit.remove(portal.id()); return; }
        PortalIntegrity.Loaded loaded = (x, z) -> world.isChunkLoaded(x >> 4, z >> 4);
        PortalIntegrity.State state = portal.flat()
                ? PortalIntegrity.flat(FlatPortals.Hole.of(portal.frame()), runtime.frameProbe(world), loaded)
                : PortalIntegrity.door(portal.frame(), doorProbe(world), loaded);
        if (state == PortalIntegrity.State.BROKEN) {
            lit.remove(portal.id());
            runtime.unlit.put(portal.id(), true);
            holes.remove(portal.id());
            if (runtime.shown != null && portal.flat()) runtime.shown.surface(portal, false);
            for (UUID id : List.copyOf(runtime.views.keySet())) {
                PortalsPlugin.ActiveView view = runtime.views.get(id);
                if (view == null) continue;
                String source = view.portal();
                Portal from = runtime.portals.get(source);
                if (source.equals(portal.id()) || from != null && portal.id().equals(from.target())) runtime.ticker.stopView(id);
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

    /** An explosion that reaches a lit flat portal puts it out, as it destroys the blocks of a Nether portal (T-325). */
    void blast(Location at, double radius) {
        if (runtime.unlit == null || at.getWorld() == null || litCells.get(at.getWorld().getUID()) == null) return;
        for (Portal portal : runtime.portals.values()) {
            if (!portal.flat() || runtime.unlit.out(portal.id()) || !portal.frame().world().equals(at.getWorld().getUID())) continue;
            if (!PortalIntegrity.inBlast(FlatPortals.Hole.of(portal.frame()), at.getX(), at.getY(), at.getZ(), radius)) continue;
            runtime.unlit.put(portal.id(), true);
            holes.remove(portal.id());
            if (runtime.shown != null) runtime.shown.surface(portal, false);
        }
    }

    /** Lights the out flat portal of this hole again, keeping its name and link; true when there was one (T-325). */
    boolean relight(World world, FlatPortals.Hole hole) {
        if (runtime.unlit == null) return false;
        for (Portal other : runtime.portals.values()) {
            if (!other.flat() || !other.frame().world().equals(world.getUID()) || !FlatPortals.Hole.of(other.frame()).equals(hole)) continue;
            if (!runtime.unlit.out(other.id())) return false;
            runtime.unlit.put(other.id(), false);
            holes.remove(other.id());
            return true;
        }
        return false;
    }

    /**
     * Once a second: the lying surface of every flat portal that works and is linked, open and watched (a player within
     * 48 blocks in its world); every other surface goes. With manual portals off nothing is looked at.
     */
    void syncSurfaces() {
        if (runtime.shown == null) return;
        if (!PortalSwitches.flat(runtime.getConfig())) { runtime.shown.retainSurfaces(Set.of()); return; }
        // every flat portal that is not shown is removed by its own surface(portal, false) below, so only the surfaces
        // of portals that are gone or no longer flat are left for retainSurfaces (Folia: each portal on its region)
        Set<String> keep = new HashSet<>();
        long tick = runtime.tick;
        for (Portal portal : runtime.portals.values()) {
            if (!portal.flat()) continue;
            keep.add(portal.id());
            World world = runtime.getServer().getWorld(portal.frame().world());
            if (world == null) { runtime.shown.surface(portal, false); continue; }
            runtime.regions().at(place(world, portal), () -> syncSurface(portal, world, tick));
        }
        runtime.shown.retainSurfaces(keep);
    }

    /** The lying surface of one flat portal, on the thread of its region. */
    private void syncSurface(Portal portal, World world, long tick) {
        Point3 c = portal.frame().origin();
        boolean show = world.isChunkLoaded((int) Math.floor(c.x()) >> 4, (int) Math.floor(c.z()) >> 4)
                && runtime.routeOpen(portal, runtime.target(portal)) && active(portal) && watched(world, c, 48);
        if (show) {
            Location at = new Location(world, c.x(), c.y() + FlatPortals.PLANE, c.z());
            for (Player viewer : world.getPlayers()) runtime.regions().with(viewer, () -> {
                if (viewer.getWorld() != world || viewer.getLocation().distanceSquared(at) > 48 * 48) return;
                if (PortalsPlugin.effect(viewer, "particles")) viewer.spawnParticle(Particle.PORTAL, at, 6, portal.frame().halfWidth() / 2, .1, portal.frame().height() / 4, .2);
                if (tick % 80 == 0 && PortalsPlugin.effect(viewer, "sound")) viewer.playSound(at, "minecraft:block.portal.ambient", 0.25f, 1.0f);
            });
        }
        runtime.shown.surface(portal, show);
    }

    private static boolean watched(World world, Point3 c, double range) {
        for (Player p : world.getPlayers()) {
            Location l = p.getLocation();
            double dx = l.getX() - c.x(), dy = l.getY() - c.y(), dz = l.getZ() - c.z();
            if (dx * dx + dy * dy + dz * dz <= range * range) return true;
        }
        return false;
    }
}
