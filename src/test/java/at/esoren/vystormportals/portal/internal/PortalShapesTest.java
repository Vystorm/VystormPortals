package at.esoren.vystormportals.portal.internal;

import at.esoren.vystormportals.Portal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 1.28.0: where a body comes out between upright, flat and door portals, and that it is never trapped or looped. */
class PortalShapesTest {
    private static final UUID WORLD = UUID.randomUUID(), OWNER = UUID.randomUUID();
    private static final PortalShapes.Safe ANYWHERE = (p, h) -> true;

    private static Portal flat(String id, FlatPortals.Hole hole, Portal.Shape shape) {
        return new Portal(id, OWNER, hole.frame(WORLD), null, true, 0, Set.of(), false, shape);
    }

    private static Portal upright(String id, double x, double z, int turns) {
        return new Portal(id, OWNER, new ViewFrame(WORLD, new Point3(x, 64, z), turns, 1.5, 3), null, true, 0);
    }

    @Test void givenUprightToUpright_thenTheExitOfEveryVersionBefore() {
        Portal a = upright("a", .5, .5, 0), b = upright("b", 100.5, .5, 1);
        Point3 from = new Point3(1, 64, 1.2);
        var exits = PortalShapes.exits(a, b, from, 0, 1.8, ANYWHERE);
        ViewFrame entry = PortalGeometry.oriented(a.frame(), from);
        ViewFrame exitFrame = entry.quarterTurns() == a.frame().quarterTurns() ? b.frame() : PortalGeometry.reverse(b.frame());
        Point3 local = entry.local(from);
        assertEquals(exitFrame.global(new Point3(-local.x(), Math.max(.05, local.y()), .8)), exits.getFirst().position());
        assertTrue(exits.getFirst().keepsMomentum());
    }

    @Test void givenIntoFloorPortal_thenOnItsRimFacingAwayAndNotFallingBackIn() {
        Portal a = upright("a", .5, .5, 0);
        FlatPortals.Hole hole = new FlatPortals.Hole(50, 64, 50, 3, 3);
        Portal b = flat("b", hole, Portal.Shape.FLOOR);
        var exit = PortalShapes.exits(a, b, new Point3(.5, 64, 1), 0, 1.8, ANYWHERE).getFirst();
        assertFalse(hole.inside(exit.position().x(), exit.position().z()));
        assertEquals(65, exit.position().y());
        assertFalse(exit.keepsMomentum(), "no momentum: falling speed is not carried over");
        // one step of falling at the arrival spot does not pass b again
        Point3 below = new Point3(exit.position().x(), exit.position().y() - .5, exit.position().z());
        assertFalse(PortalShapes.crosses(b, exit.position(), below, .3, 1.8));
    }

    @Test void givenIntoCeilingPortal_thenOnTheFirstSafeFloorBelowWithTheHeadUnderThePlane() {
        FlatPortals.Hole hole = new FlatPortals.Hole(0, 70, 0, 2, 2);
        Portal a = flat("a", new FlatPortals.Hole(0, 64, 20, 2, 2), Portal.Shape.FLOOR), b = flat("b", hole, Portal.Shape.CEILING);
        PortalShapes.Safe floorAt66 = (p, h) -> p.y() == 66;
        var exits = PortalShapes.exits(a, b, new Point3(1, 65, 21), 0, 1.8, floorAt66);
        assertEquals(List.of(new Point3(1, 66, 1)), exits.stream().map(PortalShapes.Exit::position).toList());
        Point3 jump = new Point3(1, 66.1, 1);
        assertFalse(PortalShapes.crosses(b, exits.getFirst().position(), jump, .3, 1.8), "a small hop below a high ceiling portal does not travel");
        assertTrue(PortalShapes.exits(a, b, new Point3(1, 65, 21), 0, 1.8, (p, h) -> false).isEmpty(), "no floor within reach: refused, never a fall");
    }

    @Test void givenTwoStackedFloorPortalsLinked_whenSomebodyFallsIntoOne_thenHeArrivesBesideTheOtherAndStops() {
        FlatPortals.Hole upper = new FlatPortals.Hole(0, 70, 0, 2, 2), lower = new FlatPortals.Hole(0, 64, 0, 2, 2);
        Portal a = flat("a", upper, Portal.Shape.FLOOR), b = flat("b", lower, Portal.Shape.FLOOR);
        Point3 at = new Point3(1, 71, 1);
        for (int trip = 0; trip < 6; trip++) {
            Portal into = trip % 2 == 0 ? b : a, outOf = trip % 2 == 0 ? a : b;
            var exit = PortalShapes.exits(outOf, into, at, 0, 1.8, ANYWHERE).getFirst();
            FlatPortals.Hole h = FlatPortals.Hole.of(into.frame());
            assertFalse(h.inside(exit.position().x(), exit.position().z()), "trip " + trip);
            // standing still or walking forward (away) never passes either portal again
            Point3 step = new Point3(exit.position().x(), exit.position().y() - .3, exit.position().z());
            assertFalse(PortalShapes.crosses(a, exit.position(), step, .3, 1.8));
            assertFalse(PortalShapes.crosses(b, exit.position(), step, .3, 1.8));
            at = exit.position();
        }
    }

    @Test void givenOutOfFloorPortalIntoUpright_thenAtItsFootInFrontFacingOut() {
        Portal a = flat("a", new FlatPortals.Hole(0, 64, 0, 2, 2), Portal.Shape.FLOOR), b = upright("b", 10.5, 10.5, 2);
        var exits = PortalShapes.exits(a, b, new Point3(1, 65, 1), 37, 1.8, ANYWHERE);
        assertEquals(b.frame().global(new Point3(0, .05, .8)), exits.getFirst().position());
        assertEquals(180f, exits.getFirst().yaw(), "facing out of the portal (north for 2 quarter turns)");
        assertFalse(exits.getFirst().keepsMomentum());
        var back = PortalShapes.exits(a, b, new Point3(1, 65, 1), 37, 1.8, (p, h) -> p.z() > 10.5);
        assertEquals(PortalGeometry.reverse(b.frame()).global(new Point3(0, .05, .8)), back.getFirst().position(), "the other side when the front is blocked");
    }

    @Test void givenDoorPortal_whenWalkedThroughTheMiddle_thenPassedButNotThroughTheFrameEdge() {
        Portal door = new Portal("d", OWNER, new ViewFrame(WORLD, new Point3(.5, 64, .5), 0, .5, 2), "x", true, 0, Set.of(), false, Portal.Shape.DOOR);
        assertTrue(PortalShapes.crosses(door, new Point3(.5, 64, 1), new Point3(.5, 64, 0), .3, 1.8));
        assertTrue(PortalShapes.crosses(door, new Point3(.5, 64, 0), new Point3(.5, 64, 1), .3, 1.8), "both directions");
        assertFalse(PortalShapes.crosses(door, new Point3(.9, 64, 1), new Point3(.9, 64, 0), .3, 1.8));
    }

    @Test void givenFlatPortal_whenEyeIsOnThePlane_thenNoView() {
        Portal a = flat("a", new FlatPortals.Hole(0, 64, 0, 2, 2), Portal.Shape.FLOOR);
        assertFalse(PortalShapes.beside(a, new Point3(1, 64.76, 1)));
        assertTrue(PortalShapes.beside(a, new Point3(1, 66.6, 1)));
    }
}
