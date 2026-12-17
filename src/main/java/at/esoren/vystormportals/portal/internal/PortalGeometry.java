package at.esoren.vystormportals.portal.internal;

import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.travel.internal.TravelGate;

import Vystorm.vystorm_core.visual.*;
import java.util.*;

/** Maps entrance and destination frames and checks the arrival envelope. Any thread. Internal, not API. */
public final class PortalGeometry {
    private PortalGeometry() {}

    /** The destination plane a flat opening looks down into: the other flat hole, or the foot of an upright portal. Internal, not API. */
    public static HorizontalFrame flatTarget(Portal entrance, Portal destination) {
        HorizontalFrame entry = entrance.horizontal();
        Point3 at;
        if (destination.flat()) at = destination.horizontal().origin();
        else {
            Point3 foot = destination.frame().global(new Point3(0, .05, .8));
            at = new Point3(foot.x(), Math.floor(foot.y()) + FlatPortals.PLANE, foot.z());
        }
        return new HorizontalFrame(destination.frame().world(), at, entry.halfWidth(), entry.halfDepth());
    }

    /** The window counterpart when an upright opening leads into a flat portal: what the player sees after arriving. Internal, not API. */
    public static ViewFrame uprightTarget(Portal destination, ViewFrame entry) {
        int q = Math.floorMod(entry.quarterTurns() + 2, 4);
        FlatPortals.Hole hole = FlatPortals.Hole.of(destination.frame());
        Point3 at = destination.shape() == Portal.Shape.FLOOR ? FlatPortals.floorSpots(hole, q).getFirst().at()
                : new Point3(hole.centre().x(), hole.y() - 2, hole.centre().z());
        int[] f = TravelGate.forward(q);
        return new ViewFrame(destination.frame().world(), new Point3(at.x() - f[0] * .8, at.y(), at.z() - f[1] * .8), q, entry.halfWidth(), entry.height());
    }

    /** Internal, not API. */
    public static boolean nearArrival(Portal portal, Point3 feet) {
        ViewFrame frame = portal.frame();
        Point3 local = frame.local(feet);
        if (portal.flat()) return Math.abs(feet.y() - frame.origin().y()) <= 3
                && Math.abs(feet.x() - frame.origin().x()) <= frame.halfWidth() + 1
                && Math.abs(feet.z() - frame.origin().z()) <= frame.height() / 2 + 1;
        return Math.abs(local.z()) <= 1.5 && Math.abs(local.x()) <= frame.halfWidth() + .5
                && local.y() >= -1 && local.y() <= frame.height() + 1;
    }
    /** Internal, not API. */
    public static ViewFrame reverse(ViewFrame f) {
        return new ViewFrame(f.world(), f.origin(), f.quarterTurns() + 2, f.halfWidth(), f.height());
    }
    /** Internal, not API. */
    public static ViewFrame oriented(ViewFrame f, Point3 eye) {
        return f.local(eye).z() < 0 ? reverse(f) : f;
    }
}
