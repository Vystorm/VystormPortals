package at.esoren.vystormportals.portal.internal;

import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.travel.internal.TravelGate;

import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.ArrayList;
import java.util.List;

/**
 * The rules that differ between upright, flat and door portals (1.28.0): which side a viewer is on, when a body passes,
 * where it comes out. Pure: the caller supplies the safe-place test, so the rules are tested without a server. Internal, not API. */
public final class PortalShapes {
    private PortalShapes() {}

    /** Doors are walked through in a narrow gap: a smaller body radius than the 0.3 of open portals. */
    static final double DOOR_RADIUS = .2;
    /** How far below a ceiling portal an arrival looks for a floor. */
    static final int CEILING_REACH = 8;

    /**
     * 1.28.1: the bottom centre of an upright opening of {@code width} cells that starts at the block {@code x y z}
     * where its maker stands and runs towards +x (facing 0 and 2) or +z (facing 1 and 3), as /vportal create checks
     * it. Before 1.28.1 the centre of that block was used for every width, so an even-width opening sat half a block
     * off its cells: the view showed the viewer's own world in a strip on one side and travel was off centre. Internal, not API. */
    public static Point3 uprightOrigin(int x, int y, int z, int facing, int width) {
        double shift = width % 2 == 0 ? .5 : 0;
        boolean alongX = Math.floorMod(facing, 2) == 0;
        return new Point3(x + .5 + (alongX ? shift : 0), y, z + .5 + (alongX ? 0 : shift));
    }

    /** 1.28.1: an even-width upright frame saved by an older version (lateral centre on a block centre), moved onto its cells. Internal, not API. */
    public static ViewFrame centred(ViewFrame f) {
        double width = f.halfWidth() * 2;
        if (Math.abs(width - Math.rint(width)) > 1.0e-9 || Math.floorMod(Math.round(width), 2) != 0) return f;
        boolean alongX = f.quarterTurns() % 2 == 0;
        double lateral = alongX ? f.origin().x() : f.origin().z();
        if (Math.abs(lateral - Math.floor(lateral) - .5) > 1.0e-9) return f;
        Point3 o = alongX ? new Point3(lateral + .5, f.origin().y(), f.origin().z()) : new Point3(f.origin().x(), f.origin().y(), lateral + .5);
        return new ViewFrame(f.world(), o, f.quarterTurns(), f.halfWidth(), f.height());
    }

    /** {@link #centred} for every upright portal; the same map when nothing moved. Internal, not API. */
    public static java.util.Map<String, Portal> centred(java.util.Map<String, Portal> portals) {
        java.util.Map<String, Portal> out = new java.util.TreeMap<>(portals);
        boolean moved = false;
        for (Portal p : portals.values()) {
            if (p.shape() != Portal.Shape.UPRIGHT) continue;
            ViewFrame f = centred(p.frame());
            if (f == p.frame()) continue;
            out.put(p.id(), new Portal(p.id(), p.owner(), f, p.target(), p.publicAccess(), p.warmupTicks(), p.trusted(), p.paused(), p.shape()));
            moved = true;
        }
        return moved ? java.util.Collections.unmodifiableMap(out) : portals;
    }

    /** True when the eye is clearly on one side of the opening (views are not drawn from inside the plane). Internal, not API. */
    public static boolean beside(Portal portal, Point3 eye) {
        if (portal.flat()) return Math.abs(eye.y() - (portal.frame().origin().y() + FlatPortals.PLANE)) > .05;
        return Math.abs(portal.frame().local(eye).z()) > .05;
    }

    /** Particle points along the opening's edge: the upright rectangle, or the flat hole's rim at its feet plane. Internal, not API. */
    public static List<Point3> outline(Vystorm.vystorm_core.visual.ParticlePathsInterface paths, Portal portal, int perEdge) {
        return portal.flat() ? FlatPortals.outline(FlatPortals.Hole.of(portal.frame()), perEdge) : paths.outline(portal.frame(), perEdge);
    }

    /** True when a body moving from {@code from} to {@code to} (feet) passes the opening. Internal, not API. */
    public static boolean crosses(Portal portal, Point3 from, Point3 to, double radius, double height) {
        if (portal.flat()) return FlatPortals.crosses(FlatPortals.Hole.of(portal.frame()), from, to, height);
        double r = portal.shape() == Portal.Shape.DOOR ? Math.min(radius, DOOR_RADIUS) : radius;
        return PortalGeometry.oriented(portal.frame(), from).crosses(from, to, r, height);
    }

    /** Where a body may come out, best first; {@code position} feet, {@code yaw} view, {@code keepsMomentum} upright to upright. Internal, not API. */
    public record Exit(Point3 position, float yaw, boolean keepsMomentum, ViewFrame entry, ViewFrame exit) {}

    /** A check that a body of the given height may stand at a point (loaded, floor, room, world border). */
    /** Internal, not API. */
    public interface Safe { boolean at(Point3 feet, double height); }

    /**
     * The exits of {@code destination} for a body that passed {@code entrance} from {@code from} (feet) with view yaw
     * {@code yaw}, first safe one wins. Upright to upright keeps the side, the mirrored offset and the momentum (as
     * before 1.28.0). Into a floor portal: on the middle of one of its sides, facing away. Into a ceiling portal: below
     * it on the first floor within {@link #CEILING_REACH}. Out of a flat portal into an upright one: in front of it at
     * its foot, facing out. Empty: nowhere safe. Internal, not API. */
    public static List<Exit> exits(Portal entrance, Portal destination, Point3 from, float yaw, double height, Safe safe) {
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
            for (ViewFrame side : List.of(destination.frame(), PortalGeometry.reverse(destination.frame()))) {
                Point3 p = side.global(new Point3(0, .05, .8));
                if (safe.at(p, height)) out.add(new Exit(p, side.quarterTurns() * 90f, false, null, side));
            }
            return out;
        }
        ViewFrame entryFrame = PortalGeometry.oriented(entrance.frame(), from);
        ViewFrame exitFrame = entryFrame.quarterTurns() == entrance.frame().quarterTurns() ? destination.frame() : PortalGeometry.reverse(destination.frame());
        Point3 local = entryFrame.local(from);
        Point3 p = exitFrame.global(new Point3(-local.x(), Math.max(.05, local.y()), .8));
        if (safe.at(p, height)) out.add(new Exit(p, yaw, true, entryFrame, exitFrame));
        return out;
    }
}
