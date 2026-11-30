package at.esoren.vystormportals;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 1.28.2: the stable portal view: fixed lattice and depth, hysteresis on removal, no change without an eye move. */
class StableViewTest {
    private static final UUID WORLD = UUID.randomUUID();
    private static final int ROOM = ViewShell.CELL_CAP - 64;

    private static ViewFrame upright(double hw, double h) { return new ViewFrame(WORLD, new Point3(.5, 64, .5), 0, hw, h); }

    @Test void givenEverySizeOfOpening_whenTheLatticeIsBuilt_thenAllOfItFitsCoresCapAndOneLayerMoreWouldNot() {
        for (int w = 2; w <= 8; w++) for (int h = 2; h <= 8; h++) for (boolean shell : new boolean[] {true, false}) {
            StableView v = StableView.upright(upright(w / 2.0, h), 8, 16, ROOM, shell);
            assertTrue(v.cells().size() <= ROOM, w + "x" + h + " " + v.cells().size());
            if (v.depth() < 16) assertTrue(StableView.upright(upright(w / 2.0, h), 8, v.depth() + 1, Integer.MAX_VALUE, shell).cells().size() > ROOM);
        }
        var hole = new HorizontalFrame(WORLD, new Point3(1, 64.75, 1), 1, 1);
        StableView flat = StableView.horizontal(hole, Set.of(new BlockPosition(0, 64, 0), new BlockPosition(1, 64, 0), new BlockPosition(0, 64, 1), new BlockPosition(1, 64, 1)), 8, 16, ROOM, true);
        assertTrue(flat.cells().size() + 4 <= ROOM);
    }

    @Test void givenTheShell_thenItsCellsAreTheRingAndTheBackWallWhateverTheEye() {
        StableView v = StableView.upright(upright(1.5, 3), 8, 16, ROOM, true);
        // origin (.5, 64, .5), facing +z: lattice (x, y, z) is the cell (x, 64 + y, -z)
        for (StableView.Cell c : v.cells()) {
            assertEquals(-c.pos().z(), c.layer());
            boolean ring = Math.abs(c.pos().x()) == 9 || Math.abs(c.pos().y() - 64) == 9;
            assertEquals(ring || c.layer() == v.depth(), c.shell(), c.toString());
        }
    }

    @Test void givenTheSameEye_whenSelectedAgain_thenNothingChanges() {
        StableView v = StableView.upright(upright(1.5, 3), 8, 16, ROOM, true);
        Point3 eye = new Point3(.7, 65.62, 4.3);
        Set<BlockPosition> first = v.select(eye, Set.of(), p -> false);
        assertFalse(first.isEmpty());
        assertEquals(first, v.select(eye, first, p -> false));
    }

    /** Property: small eye moves around a spot (a player shuffling, bobbing, turning) never take a shown cell back. */
    @Test void givenRandomSmallEyeMoves_whenSelectedWithTheShownCells_thenNoCellIsRemoved() {
        Random random = new Random(7);
        for (double[] size : new double[][] {{1, 3}, {1.5, 3}, {2, 5}, {.5, 2}}) {
            ViewFrame frame = new ViewFrame(WORLD, new Point3(size[0] % 1 == 0 ? 1 : .5, 64, .5), 0, size[0], size[1]);
            StableView v = StableView.upright(frame, 8, 16, ROOM, true);
            for (int run = 0; run < 40; run++) {
                Point3 centre = new Point3(frame.origin().x() + random.nextDouble() * 6 - 3, 65.62, frame.origin().z() + 1.5 + random.nextDouble() * 8);
                Set<BlockPosition> shown = new HashSet<>();
                // grow the view at the spot until it is complete, then wander by up to 0.1 block in each axis
                for (int i = 0; i < 30; i++) shown = v.select(jitter(centre, random, .1), shown, p -> false);
                for (int i = 0; i < 60; i++) {
                    Set<BlockPosition> next = v.select(jitter(centre, random, .1), shown, p -> false);
                    assertTrue(next.containsAll(shown), "a cell was taken back at " + centre + " size " + Arrays.toString(size));
                    shown = next;
                }
            }
        }
    }

    @Test void givenRandomSmallEyeMoves_aboveAFlatOpening_thenNoCellIsRemoved() {
        Random random = new Random(11);
        var hole = new HorizontalFrame(WORLD, new Point3(1, 64.75, 1), 1, 1);
        Set<BlockPosition> mask = Set.of(new BlockPosition(0, 64, 0), new BlockPosition(1, 64, 0), new BlockPosition(0, 64, 1), new BlockPosition(1, 64, 1));
        StableView v = StableView.horizontal(hole, mask, 8, 16, ROOM, true);
        for (int run = 0; run < 40; run++) {
            Point3 centre = new Point3(1 + random.nextDouble() * 6 - 3, 66.37 + random.nextDouble(), 1 + random.nextDouble() * 6 - 3);
            Set<BlockPosition> shown = new HashSet<>();
            for (int i = 0; i < 30; i++) shown = v.select(jitter(centre, random, .08), shown, p -> false);
            assertTrue(shown.containsAll(mask), "the hole cells are always in");
            for (int i = 0; i < 60; i++) {
                Set<BlockPosition> next = v.select(jitter(centre, random, .08), shown, p -> false);
                assertTrue(next.containsAll(shown), "a cell was taken back at " + centre);
                shown = next;
            }
        }
    }

    /** Every cell of which any part the eye sees through the opening is sent (no world shows through at the edges). */
    @Test void givenAnEye_thenEveryCellSeenThroughTheOpeningIsSelected() {
        ViewFrame frame = upright(1.5, 3);
        StableView v = StableView.upright(frame, 8, 16, ROOM, true);
        Point3 eye = new Point3(1.3, 65.62, 3.2);
        Set<BlockPosition> chosen = v.select(eye, Set.of(), p -> false);
        Map<BlockPosition, Integer> seen = ViewShell.upright(frame, eye, 8, v.depth());
        for (var e : seen.entrySet()) assertTrue(chosen.contains(e.getKey()), "seen but not sent: " + e.getKey());
        // and Core's own centre test is a subset
        for (BlockPosition p : ViewShellTest.coreUpright(frame, eye, v.depth())) assertTrue(chosen.contains(p), p.toString());
    }

    /** A cell is only taken back once it is clearly out of sight: after a long step away, not after a small one. */
    @Test void givenAViewerWalkingFarSideways_thenCellsThatLeftTheOpeningByTheMarginAreRemoved() {
        ViewFrame frame = upright(1.5, 3);
        StableView v = StableView.upright(frame, 8, 16, ROOM, true);
        Set<BlockPosition> at = v.select(new Point3(-3, 65.62, 4), Set.of(), p -> false);
        Set<BlockPosition> moved = v.select(new Point3(4, 65.62, 4), at, p -> false);
        Set<BlockPosition> gone = new HashSet<>(at); gone.removeAll(moved);
        assertFalse(gone.isEmpty(), "walking 7 blocks sideways takes cells back");
        Point3 eye = new Point3(4, 65.62, 4);
        for (BlockPosition p : gone) {
            StableView.Cell c = v.cells().stream().filter(x -> x.pos().equals(p)).findFirst().orElseThrow();
            assertFalse(StableView.seenUpright(frame, frame.local(eye), c.box(), StableView.KEEP_MARGIN), "removed although still near the opening: " + p);
        }
    }

    @Test void givenExcludedCells_thenTheyAreNeverSelected() {
        StableView v = StableView.upright(upright(1.5, 3), 8, 16, ROOM, true);
        BlockPosition body = new BlockPosition(0, 65, -1);
        Set<BlockPosition> chosen = v.select(new Point3(.5, 65.62, 1), Set.of(body), p -> p.equals(body));
        assertFalse(chosen.contains(body));
    }

    private static Point3 jitter(Point3 c, Random r, double d) {
        return new Point3(c.x() + (r.nextDouble() * 2 - 1) * d, c.y() + (r.nextDouble() * 2 - 1) * d, c.z() + (r.nextDouble() * 2 - 1) * d);
    }
}
