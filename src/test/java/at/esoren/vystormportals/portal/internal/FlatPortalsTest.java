package at.esoren.vystormportals.portal.internal;

import at.esoren.vystormportals.Portal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 1.28.0 flat portals: hole detection, passing the opening, where you come out, and no loops between two of them. */
class FlatPortalsTest {
    private static final UUID WORLD = UUID.randomUUID();

    /** A world of solid blocks with the given open cells. */
    private static FlatPortals.Probe world(Set<BlockPosition> open) {
        return new FlatPortals.Probe() {
            @Override public boolean open(int x, int y, int z) { return open.contains(new BlockPosition(x, y, z)); }
            @Override public boolean solid(int x, int y, int z) { return !open(x, y, z); }
        };
    }

    private static Set<BlockPosition> rect(int x0, int y, int z0, int w, int d) {
        Set<BlockPosition> out = new HashSet<>();
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) out.add(new BlockPosition(x0 + x, y, z0 + z));
        return out;
    }

    @Test void givenClosedThreeByTwoHole_whenDetectedFromAnyCell_thenTheWholeRectangle() {
        var probe = world(rect(10, 64, 20, 3, 2));
        FlatPortals.Hole hole = FlatPortals.detect(11, 64, 21, probe);
        assertEquals(new FlatPortals.Hole(10, 64, 20, 3, 2), hole);
        assertEquals(6, hole.cells().size());
        assertEquals(10, hole.sides().size());
        assertEquals(hole, FlatPortals.Hole.of(hole.frame(WORLD)), "the saved stand-in frame gives the same hole back");
    }

    @Test void givenOpenAreaOrOddShapeOrWrongSize_whenDetected_thenNoHole() {
        assertNull(FlatPortals.detect(0, 64, 0, world(rect(-20, 64, -20, 41, 41))), "open field");
        Set<BlockPosition> ell = rect(0, 64, 0, 3, 3);
        ell.remove(new BlockPosition(2, 64, 2));
        assertNull(FlatPortals.detect(0, 64, 0, world(ell)), "not a rectangle");
        assertNull(FlatPortals.detect(0, 64, 0, world(rect(0, 64, 0, 1, 4))), "one wide");
        assertNull(FlatPortals.detect(0, 64, 0, world(rect(0, 64, 0, 9, 2))), "nine long");
        assertNull(FlatPortals.detect(5, 64, 5, world(rect(0, 64, 0, 3, 3))), "start is solid");
    }

    /** Review fix: the air layer of a small room is no floor hole; a frame on the ground is; a hole over a shaft is not. */
    @Test void givenRoomOrFrameOrShaft_whenCheckedAsFloorHole_thenOnlyTheFrameOnTheGroundCounts() {
        Set<BlockPosition> frameOnGround = rect(0, 64, 0, 2, 2);
        frameOnGround.addAll(rect(-3, 65, -3, 8, 8));   // open air above the frame and its rim, ground (solid) below
        var hole = FlatPortals.detect(0, 64, 0, world(frameOnGround));
        assertTrue(FlatPortals.standalone(hole, true, world(frameOnGround)));
        Set<BlockPosition> room = rect(0, 64, 0, 3, 3);
        room.addAll(rect(0, 65, 0, 3, 3));                // a 3x3 room, 2 high, closed walls and roof
        var roomHole = FlatPortals.detect(0, 64, 0, world(room));
        assertNotNull(roomHole, "the layer alone looks like a hole");
        assertFalse(FlatPortals.standalone(roomHole, true, world(room)), "walls beside it: a room, not a hole");
        Set<BlockPosition> shaft = new HashSet<>(frameOnGround);
        shaft.addAll(rect(0, 50, 0, 2, 14));
        for (int y = 50; y < 64; y++) shaft.addAll(rect(0, y, 0, 2, 2));
        assertFalse(FlatPortals.standalone(FlatPortals.detect(0, 64, 0, world(shaft)), true, world(shaft)), "no bottom: a refused traveller would fall down the shaft");
        Set<BlockPosition> ceiling = rect(0, 70, 0, 2, 2);
        ceiling.addAll(rect(-3, 69, -3, 8, 8));           // the room below the ceiling frame
        assertTrue(FlatPortals.standalone(FlatPortals.detect(0, 70, 0, world(ceiling)), false, world(ceiling)));
    }

    @Test void givenFloorHole_whenFeetFallThroughThePlaneInside_thenPassedOutsideNot() {
        var hole = new FlatPortals.Hole(0, 64, 0, 2, 2);
        assertTrue(FlatPortals.crosses(hole, new Point3(1, 65, 1), new Point3(1, 64.6, 1), 1.8), "falling into the hole");
        assertFalse(FlatPortals.crosses(hole, new Point3(3, 65, 1), new Point3(3, 64.6, 1), 1.8), "beside the hole");
        assertFalse(FlatPortals.crosses(hole, new Point3(1, 65, 1), new Point3(1.5, 65, 1), 1.8), "walking over the plane is impossible, staying above is no pass");
        assertFalse(FlatPortals.crosses(hole, new Point3(1, 64.6, 1), new Point3(1, 64.4, 1), 1.8), "already below");
    }

    @Test void givenCeilingHole_whenHeadRisesThroughTheLowerPlane_thenPassed() {
        var hole = new FlatPortals.Hole(0, 66, 0, 2, 2);
        // a player on y 64 jumps: head 65.8 -> 66.3
        assertTrue(FlatPortals.crosses(hole, new Point3(1, 64, 1), new Point3(1, 64.5, 1), 1.8));
        assertFalse(FlatPortals.crosses(hole, new Point3(-1, 64, 1), new Point3(-1, 64.5, 1), 1.8));
        assertFalse(FlatPortals.crosses(hole, new Point3(1, 64.5, 1), new Point3(1, 64, 1), 1.8), "falling back down is no pass");
    }

    @Test void givenFloorHole_whenSpotsAreAsked_thenOnTheSidesOutsideTheHoleFacingAwayAndPreferredFirst() {
        var hole = new FlatPortals.Hole(0, 64, 0, 3, 2);
        List<FlatPortals.Spot> spots = FlatPortals.floorSpots(hole, 2);   // looking north
        assertEquals(4, spots.size());
        assertEquals(new Point3(1.5, 65, -.5), spots.getFirst().at());
        assertEquals(180f, spots.getFirst().yaw());
        for (FlatPortals.Spot s : spots) {
            assertFalse(hole.inside(s.at().x(), s.at().z()), "spot " + s);
            assertEquals(65, s.at().y(), "feet one layer above the hole: on its rim");
        }
    }

    @Test void givenCeilingHole_whenSpotsAreAsked_thenBelowTheHoleHighestFirst() {
        var hole = new FlatPortals.Hole(0, 66, 0, 2, 2);
        List<Point3> spots = FlatPortals.ceilingSpots(hole, 1.8, 8);
        assertEquals(new Point3(1, 64, 1), spots.getFirst());
        assertEquals(8, spots.size());
        assertTrue(spots.getFirst().y() + 1.8 < hole.y() + FlatPortals.HEAD_PLANE, "arriving under a ceiling portal never touches its plane");
    }

    @Test void givenOutline_thenFourEdgesAtThePlane() {
        var points = FlatPortals.outline(new FlatPortals.Hole(0, 64, 0, 2, 3), 4);
        assertEquals(16, points.size());
        assertTrue(points.stream().allMatch(p -> Math.abs(p.y() - 64.8) < 1e-9));
    }

    @Test void givenStandInFrame_whenRead_thenHorizontalFrameAtThePlane() {
        ViewFrame frame = new FlatPortals.Hole(4, 70, -3, 4, 2).frame(WORLD);
        Portal p = new Portal("f", UUID.randomUUID(), frame, null, true, 0, Set.of(), false, Portal.Shape.FLOOR);
        assertEquals(new Point3(6, 70.75, -2), p.horizontal().origin());
        assertEquals(2, p.horizontal().halfWidth());
        assertEquals(1, p.horizontal().halfDepth());
    }
}
