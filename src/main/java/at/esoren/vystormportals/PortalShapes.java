package at.esoren.vystormportals;

import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.ArrayList;
import java.util.List;

/**
 * The rules that differ between upright, flat and door portals (1.28.0): which side a viewer is on, when a body passes,
 * where it comes out. Pure: the caller supplies the safe-place test, so the rules are tested without a server.
 */
final class PortalShapes {
    private PortalShapes() {}

    /** Doors are walked through in a narrow gap: a smaller body radius than the 0.3 of open portals. */
    static final double DOOR_RADIUS = .2;
    /** How far below a ceiling portal an arrival looks for a floor. */
    static final int CEILING_REACH = 8;

    /** True when the eye is clearly on one side of the opening (views are not drawn from inside the plane). */
    static boolean beside(Portal portal, Point3 eye) {
        if (portal.flat()) return Math.abs(eye.y() - (portal.frame().origin().y() + FlatPortals.PLANE)) > .05;
        return Math.abs(portal.frame().local(eye).z()) > .05;
    }

    /** Particle points along the opening's edge: the upright rectangle, or the flat hole's rim at its feet plane. */
    static List<Point3> outline(Vystorm.vystorm_core.visual.ParticlePathsInterface paths, Portal portal, int perEdge) {
        return portal.flat() ? FlatPortals.outline(FlatPortals.Hole.of(portal.frame()), perEdge) : paths.outline(portal.frame(), perEdge);
    }

    /** True when a body moving from {@code from} to {@code to} (feet) passes the opening. */
    static boolean crosses(Portal portal, Point3 from, Point3 to, double radius, double height) {
        if (portal.flat()) return FlatPortals.crosses(FlatPortals.Hole.of(portal.frame()), from, to, height);
        double r = portal.shape() == Portal.Shape.DOOR ? Math.min(radius, DOOR_RADIUS) : radius;
        return PortalsPlugin.oriented(portal.frame(), from).crosses(from, to, r, height);
    }

    /** Where a body may come out, best first; {@code position} feet, {@code yaw} view, {@code keepsMomentum} upright to upright. */
    record Exit(Point3 position, float yaw, boolean keepsMomentum, ViewFrame entry, ViewFrame exit) {}

    /** A check that a body of the given height may stand at a point (loaded, floor, room, world border). */
    interface Safe { boolean at(Point3 feet, double height); }

    /**
     * The exits of {@code destination} for a body that passed {@code entrance} from {@code from} (feet) with view yaw
     * {@code yaw}, first safe one wins. Upright to upright keeps the side, the mirrored offset and the momentum (as
     * before 1.28.0). Into a floor portal: on the middle of one of its sides, facing away. Into a ceiling portal: below
     * it on the first floor within {@link #CEILING_REACH}. Out of a flat portal into an upright one: in front of it at
     * its foot, facing out. Empty: nowhere safe.
     */
    static List<Exit> exits(Portal entrance, Portal destination, Point3 from, float yaw, double height, Safe safe) {
        List<Exit> out = new ArrayList<>();
        if (destination.shape() == Portal.Shape.FLOOR) {
            for (FlatPortals.Spot spot : FlatPortals.floorSpots(FlatPortals.Hole.of(destination.frame()), TravelGate.facing(yaw)))
                if (safe.at(spot.at(), height)) out.add(new Exit(spot.at(), spot.yaw(), false, null, null));
            return out;
        }
        if (destination.shape() == Portal.Shape.CEILING) {
            for (Point3 p : FlatPortals.ceilingSpots(FlatPortals.Hole.of(destination.frame()), height, CEILING_REACH))
                if (safe.at(p, height)) { out.add(new Exit(p, yaw, false, null, null)); break; }
            return out;
        }
        if (entrance.flat()) {
            for (ViewFrame side : List.of(destination.frame(), PortalsPlugin.reverse(destination.frame()))) {
                Point3 p = side.global(new Point3(0, .05, .8));
                if (safe.at(p, height)) out.add(new Exit(p, side.quarterTurns() * 90f, false, null, side));
            }
            return out;
        }
        ViewFrame entryFrame = PortalsPlugin.oriented(entrance.frame(), from);
        ViewFrame exitFrame = entryFrame.quarterTurns() == entrance.frame().quarterTurns() ? destination.frame() : PortalsPlugin.reverse(destination.frame());
        Point3 local = entryFrame.local(from);
        Point3 p = exitFrame.global(new Point3(-local.x(), Math.max(.05, local.y()), .8));
        if (safe.at(p, height)) out.add(new Exit(p, yaw, true, entryFrame, exitFrame));
        return out;
    }
}
