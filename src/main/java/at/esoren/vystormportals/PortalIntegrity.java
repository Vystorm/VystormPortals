package at.esoren.vystormportals;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.ArrayList;
import java.util.List;

/**
 * Whether the frame of a flat or door portal still stands (T-325, vanilla parity): a Nether portal goes out for good as
 * soon as a frame block is gone, whatever removed it (a player, an explosion, a piston, fire, a fluid). Flat and door
 * portals do the same; a missing frame never comes back on its own. A chunk that is not loaded is never read as broken.
 * Pure and tested without a server.
 */
final class PortalIntegrity {
    enum State { INTACT, BROKEN, UNKNOWN }

    /** Whether the chunk holding block column x z is loaded. */
    interface Loaded { boolean loaded(int x, int z); }

    private PortalIntegrity() {}

    static State flat(FlatPortals.Hole hole, FlatPortals.Probe probe, Loaded loaded) {
        List<BlockPosition> all = new ArrayList<>(hole.sides());
        all.addAll(hole.cells());
        for (BlockPosition p : all) if (!loaded.loaded(p.x(), p.z())) return State.UNKNOWN;
        for (BlockPosition p : hole.sides()) if (!probe.solid(p.x(), p.y(), p.z())) return State.BROKEN;
        for (BlockPosition p : hole.cells()) if (!probe.open(p.x(), p.y(), p.z())) return State.BROKEN;
        return State.INTACT;
    }

    /**
     * Whether an explosion at x y z with this radius reaches the hole. A Nether portal block resists nothing, so any
     * blast that reaches the opening destroys it; the cells of a flat portal are air and would never be in the blast
     * list, so the distance to the nearest cell centre decides.
     */
    static boolean inBlast(FlatPortals.Hole hole, double x, double y, double z, double radius) {
        double dx = Math.max(0, Math.max(hole.minX() - x, x - (hole.minX() + hole.width())));
        double dz = Math.max(0, Math.max(hole.minZ() - z, z - (hole.minZ() + hole.depth())));
        double dy = Math.max(0, Math.max(hole.y() - y, y - (hole.y() + 1)));
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }

    /** A door portal is broken when one of its doors is gone; a closed door is still a door. */
    static State door(ViewFrame frame, DoorPortals.Probe probe, Loaded loaded) {
        for (BlockPosition p : DoorPortals.cells(frame)) if (!loaded.loaded(p.x(), p.z())) return State.UNKNOWN;
        return DoorPortals.intact(frame, probe) ? State.INTACT : State.BROKEN;
    }
}
