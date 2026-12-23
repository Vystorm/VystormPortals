package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.travel.internal.TravelGate;
import at.esoren.vystormportals.travel.storage.TravelPoints;
import at.esoren.vystormportals.view.PortalView;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.Point3;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Renders gate outlines and per-player previews and closes their windows. Server thread only. */
final class GateViews {
    private final TravelGates runtime;

    GateViews(TravelGates runtime) { this.runtime = runtime; }

    /** A gate that is still forming: its outline grows, the opener sees the seconds left. */
    void forming(TravelGates.Gate gate, World world, long now) {
        double part = 1 - (gate.ready - now) / (double) Math.max(1, gate.build);
        if (now % 3 == 0) outline(gate, gate.ends[0], Particle.PORTAL, gate.shape.edges(6, part));
        if ((gate.ready - now) % 20 == 0) {
            Player opener = runtime.plugin.getServer().getPlayer(gate.opener);
            if (opener != null) runtime.regions().with(opener, () -> runtime.plugin.actionBar(opener, "gate.forming-bar", (gate.ready - now) / 20));
        }
    }

    void outline(TravelGates.Gate gate, TravelGates.End end, Particle particle, List<Point3> points) {
        TravelGate shape = end.shape;
        if (shape == null || points.isEmpty()) return;
        World world = runtime.plugin.getServer().getWorld(shape.world());
        if (world == null) return;
        Vector centre = toVector(shape.centre());
        if (!world.isChunkLoaded(centre.getBlockX() >> 4, centre.getBlockZ() >> 4)) return;
        for (Player viewer : world.getPlayers()) runtime.regions().with(viewer, () -> {
            if (viewer.getWorld() != world || !PortalsPlugin.effect(viewer,"particles") || !runtime.mayEnter(viewer, gate, end == gate.ends[0] ? 0 : 1) || viewer.getLocation().toVector().distanceSquared(centre) > 48 * 48) return;
            runtime.plugin.core().particle().visuals().particles(viewer, particle, points, null);
        });
    }

    private static Vector toVector(Point3 p) { return new Vector(p.x(), p.y(), p.z()); }

    void closeViews(TravelGates.Gate gate) {
        for (TravelGates.End end : gate.ends) { end.views.values().forEach(PortalView.Window::close); end.views.clear(); }
        runtime.inside.values().removeIf(end -> end == gate.ends[0] || end == gate.ends[1]);
    }

    /** The nearest formed gate end the player may use and sees from the front (within {@link #VIEW_RANGE}), or null. */
    TravelGates.Side nearest(Player player, Point3 eye) {
        TravelGates.Side best = null; double bestDistance = TravelGates.VIEW_RANGE * TravelGates.VIEW_RANGE;
        UUID world = player.getWorld().getUID();
        for (TravelGates.Gate gate : runtime.all()) {
            if (runtime.tick < gate.ready) continue;
            for (int e = 0; e < 2; e++) {
                TravelGate shape = gate.ends[e].shape;
                if (shape == null || !shape.world().equals(world) || !shape.seenFrom(eye) || !runtime.mayEnter(player, gate, e)) continue;
                if (e == 0 && gate.kind == TravelGates.Kind.RANDOM && shape.floor()) continue;   // 1.35.0: the model of the destination, no window
                double d = eye.distanceSquared(shape.centre());
                if (d < bestDistance) { bestDistance = d; best = new TravelGates.Side(gate, e); }
            }
        }
        return best;
    }

    /**
     * Shows the window of one gate end to the player (the caller has closed the player's other portal views first)
     * and releases the player's views of other gate ends.
     */
    void show(Player player, TravelGates.Side side, Point3 eye, long now) {
        TravelGates.End end = side.here();
        for (TravelGates.Gate other : runtime.all()) for (TravelGates.End e : other.ends) if (e != end) release(e, player.getUniqueId());
        String operation = "Gate preview " + side.gate().opener;
        if (!runtime.plugin.retry(operation,now)) { release(end,player.getUniqueId()); return; }
        TravelGate shape = end.shape;
        boolean door = door(shape);
        PortalView.Window preview = end.views.get(player.getUniqueId());
        if (preview == null || preview.isClosed()) {
            try { preview = runtime.plugin.views().window(player, door ? null : Material.CRYING_OBSIDIAN); end.views.put(player.getUniqueId(), preview); }
            catch (IllegalStateException busy) { return; }
        }
        try {
            TravelPoints.Point a = side.other().arrival;
            if (shape.floor()) preview.horizontal(shape.horizontal(), TravelGate.exitBelow(a.world(), a.x(), a.y(), a.z(), shape.width() / 2.0), eye, Set.copyOf(shape.blocks()), now);
            else if (door) preview.gate(shape.entry(), side.gate().exitFrame(side.end()), eye, door(shape, eye), now);
            else preview.upright(shape.entry(), side.gate().exitFrame(side.end()), eye, shape.inWall() ? Set.copyOf(shape.blocks()) : Set.of(), now);
        }
        catch (RuntimeException failure) { release(end, player.getUniqueId()); runtime.plugin.failed(operation,now,failure); return; }
        runtime.plugin.recovered(operation);
    }

    /** travel-gates.look: door (1.28.0): the gate looks like a door that stands in the wall or free, without a portal rim. */
    boolean doorLook() { return "door".equalsIgnoreCase(runtime.plugin.getConfig().getString("travel-gates.look", "portal")); }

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
        Material material = Material.matchMaterial(runtime.plugin.getConfig().getString("travel-gates.door-block", "dark_oak_door"));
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

    private static void release(TravelGates.End end, UUID viewer) {
        PortalView.Window preview = end.views.remove(viewer);
        if (preview != null) preview.close();
    }

    /** Releases every gate view of a viewer (teleport, quit, world change). */
    void release(UUID viewer) { for (TravelGates.Gate gate : runtime.all()) for (TravelGates.End end : gate.ends) release(end, viewer); }

    boolean covers(UUID viewer, BlockPosition position) {
        for (TravelGates.Gate gate : runtime.all()) for (TravelGates.End end : gate.ends) {
            PortalView.Window preview = end.views.get(viewer);
            if (preview != null && preview.covers(position)) return true;
        }
        return false;
    }
}
