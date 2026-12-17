package at.esoren.vystormportals.portal.internal;

import at.esoren.vystormportals.travel.internal.TravelGate;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Geometry of door portals (1.28.0): a real door (any wooden, iron, copper or other door; both halves of a double door)
 * becomes the opening of a manual portal. The opening is the plane through the middle of the door's cells, 2 high, 1
 * wide (2 for a double door). It works only while the door stands there with the same facing and is open, so a closed
 * door is just a door. Trapdoors and fence gates are not doors here. Pure and tested without a server. Internal, not API. */
public final class DoorPortals {
    private DoorPortals() {}

    /** A door as the world has it: lower-half cell, facing as quarter turn (0 south, 1 west, 2 north, 3 east), hinge, open. Internal, not API. */
    public record Door(int x, int y, int z, int facing, boolean rightHinge, boolean open) {}

    /** What door portals need to know about blocks (server-free for tests). Internal, not API. */
    public interface Probe {
        /** The door whose lower or upper half is at x y z, with its lower-half position; null when there is none. */
        Door door(int x, int y, int z);
    }

    /** Unit vector (x, z) to the right of somebody facing {@code facing}. */
    static int[] right(int facing) {
        int[] f = TravelGate.forward(facing);
        return new int[]{-f[1], f[0]};
    }

    /**
     * The opening of the door at {@code x y z} (either half): its own cells, or both doors of a double door (the
     * neighbour beside the hinge-free edge with the same facing and the other hinge). Null when there is no door. Internal, not API. */
    public static ViewFrame frame(UUID world, int x, int y, int z, Probe probe) {
        Door door = probe.door(x, y, z);
        if (door == null) return null;
        Door partner = partner(door, probe);
        double cx = door.x() + .5, cz = door.z() + .5;
        if (partner != null) { cx = (door.x() + partner.x()) / 2.0 + .5; cz = (door.z() + partner.z()) / 2.0 + .5; }
        return new ViewFrame(world, new Point3(cx, door.y(), cz), door.facing(), partner == null ? .5 : 1, 2);
    }

    /** The other half of a double door, or null. */
    static Door partner(Door door, Probe probe) {
        for (int side : new int[]{1, -1}) {
            int[] r = right(door.facing());
            Door other = probe.door(door.x() + r[0] * side, door.y(), door.z() + r[1] * side);
            if (other != null && other.y() == door.y() && other.facing() == door.facing() && other.rightHinge() != door.rightHinge()) return other;
        }
        return null;
    }

    /** The door cells (lower and upper half of each door) of a door portal's frame. Internal, not API. */
    public static List<BlockPosition> cells(ViewFrame frame) {
        List<BlockPosition> out = new ArrayList<>();
        for (double x = -frame.halfWidth() + .5; x < frame.halfWidth(); x++) for (int y = 0; y < 2; y++)
            out.add(BlockPosition.containing(frame.global(new Point3(x, y + .5, 0))));
        return out;
    }

    /** Every cell still holds a door lying in the frame's plane (open or closed). Internal, not API. */
    public static boolean intact(ViewFrame frame, Probe probe) {
        for (BlockPosition p : cells(frame)) {
            Door door = probe.door(p.x(), p.y(), p.z());
            if (door == null || door.facing() % 2 != frame.quarterTurns() % 2) return false;
        }
        return true;
    }

    /**
     * Whether the door portal works now: every cell still holds a door with the frame's facing (or its reverse, the
     * same door seen from the other side), and at least one of the doors is open. Internal, not API. */
    public static boolean open(ViewFrame frame, Probe probe) {
        boolean open = false;
        for (BlockPosition p : cells(frame)) {
            Door door = probe.door(p.x(), p.y(), p.z());
            if (door == null || door.facing() % 2 != frame.quarterTurns() % 2) return false;
            open |= door.open();
        }
        return open;
    }
}
