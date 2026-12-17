package at.esoren.vystormportals.view.internal;

import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.portal.internal.FlatPortals;
import at.esoren.vystormportals.portal.internal.PortalBorder;
import at.esoren.vystormportals.portal.internal.PortalShapes;
import at.esoren.vystormportals.view.CoreViews;
import at.esoren.vystormportals.view.PortalPreview;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.HorizontalFrame;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.*;
import java.util.function.Predicate;
import org.bukkit.block.data.BlockData;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** 1.28.1 dark shell: geometry of the cells that close a view, as pure functions. */
class ViewShellTest {
    private static final UUID WORLD = UUID.randomUUID();
    private static final int R = PortalPreview.RADIUS, D = PortalPreview.VIEW_DEPTH;

    /** The cells Core's upright projection fills (all loaded, no cap): its own lattice and centre test. */
    static Set<BlockPosition> coreUpright(ViewFrame frame, Point3 eye, int depth) {
        Set<BlockPosition> cells = new LinkedHashSet<>();
        if (frame.local(eye).z() <= 0) return cells;
        for (int z = 0; z < depth; z++) for (int y = -R; y <= R; y++) for (int x = -R; x <= R; x++) {
            BlockPosition p = BlockPosition.containing(frame.global(new Point3(x, y + .5, -z - .5)));
            if (frame.visible(eye, p.centre())) cells.add(p);
        }
        return cells;
    }

    /** The cells Core's flat projection fills (all loaded, no cap). */
    static Set<BlockPosition> coreFlat(HorizontalFrame frame, Point3 eye, Set<BlockPosition> mask, int depth) {
        Set<BlockPosition> cells = new LinkedHashSet<>();
        int cx = (int) Math.floor(frame.origin().x()), cz = (int) Math.floor(frame.origin().z()), planeY = (int) Math.floor(frame.origin().y());
        for (int down = 0; down < depth; down++) for (int z = -R; z <= R; z++) for (int x = -R; x <= R; x++) {
            BlockPosition p = new BlockPosition(cx + x, planeY - down, cz + z);
            if (down == 0 && !mask.contains(p)) continue;
            var hit = frame.intersection(eye, p.centre());
            if (hit.isPresent() && mask.contains(BlockPosition.containing(hit.get()))) cells.add(p);
        }
        return cells;
    }

    /**
     * Walks the cells a ray passes (Amanatides-Woo) from {@code start}; {@code visit} answers true to stop.
     * Returns false when it did not stop within {@code steps} cells.
     */
    static boolean walk(Point3 start, Point3 dir, int steps, Predicate<BlockPosition> visit) {
        int x = (int) Math.floor(start.x()), y = (int) Math.floor(start.y()), z = (int) Math.floor(start.z());
        double[] d = {dir.x(), dir.y(), dir.z()}, s = {start.x(), start.y(), start.z()};
        int[] c = {x, y, z}, step = new int[3];
        double[] tMax = new double[3], tDelta = new double[3];
        for (int i = 0; i < 3; i++) {
            if (Math.abs(d[i]) < 1e-12) { step[i] = 0; tMax[i] = Double.POSITIVE_INFINITY; tDelta[i] = Double.POSITIVE_INFINITY; continue; }
            step[i] = d[i] > 0 ? 1 : -1;
            double edge = d[i] > 0 ? c[i] + 1 - s[i] : s[i] - c[i];
            tMax[i] = edge / Math.abs(d[i]);
            tDelta[i] = 1 / Math.abs(d[i]);
        }
        for (int n = 0; n < steps; n++) {
            if (visit.test(new BlockPosition(c[0], c[1], c[2]))) return true;
            int a = tMax[0] < tMax[1] ? (tMax[0] < tMax[2] ? 0 : 2) : (tMax[1] < tMax[2] ? 1 : 2);
            c[a] += step[a]; tMax[a] += tDelta[a];
        }
        return false;
    }

    /** Property: from random eyes, no ray through a random point of the opening reaches the viewer's own world. */
    @Test void givenRandomUprightViews_whenRaysGoThroughTheOpening_thenEveryRayEndsOnTheShellAndNeverOnTheRealWorld() {
        Random random = new Random(1281);
        double[] widths = {.5, 1, 1.5, 2, 2.5, 4};
        int views = 0, rays = 0;
        for (int round = 0; round < 160; round++) {
            double hw = widths[random.nextInt(widths.length)], h = 2 + random.nextInt(7);
            Point3 origin = new Point3(random.nextInt(40) - 20 + (random.nextBoolean() ? .5 : 0), 60 + random.nextInt(10), random.nextInt(40) - 20 + (random.nextBoolean() ? .5 : 0));
            ViewFrame frame = new ViewFrame(WORLD, origin, random.nextInt(4), hw, h);
            Point3 eyeLocal = new Point3((random.nextDouble() * 2 - 1) * (hw + 3), -1.5 + random.nextDouble() * (h + 4), .3 + random.nextDouble() * 7.7);
            Point3 eye = frame.global(eyeLocal);
            Map<BlockPosition, Integer> seen = ViewShell.upright(frame, eye, R, D);
            int room = ViewShell.CELL_CAP - 64;
            int depth = ViewShell.depthFor(seen, D, room);
            Set<BlockPosition> shown = coreUpright(frame, eye, depth);
            Set<BlockPosition> shell = ViewShell.cells(seen, depth, shown, p -> false);
            assertTrue(shown.size() + shell.size() <= room, "view and shell fit: " + (shown.size() + shell.size()));
            assertTrue(Collections.disjoint(shown, shell));
            views++;
            for (int k = 0; k < 60; k++) {
                Point3 through = frame.global(new Point3((random.nextDouble() * 2 - 1) * hw * .999, h * (.0005 + random.nextDouble() * .999), 0));
                Point3 dir = through.subtract(eye);
                Point3 start = through.add(dir.scale(1e-7 / Math.sqrt(dir.distanceSquared(new Point3(0, 0, 0)))));
                String[] leak = {null};
                boolean closed = walk(start, dir, 400, cell -> {
                    Point3 far = frame.local(new Point3(cell.x(), cell.y(), cell.z())), near = frame.local(new Point3(cell.x() + 1, cell.y() + 1, cell.z() + 1));
                    if (Math.max(far.z(), near.z()) > 1e-9) {
                        // the opening's own layer: its cells are passed, beside them the rim or the frame stops the ray
                        Point3 c = frame.local(cell.centre());
                        return !(Math.abs(c.x()) < hw && c.y() > 0 && c.y() < h);
                    }
                    if (shell.contains(cell)) return true;                     // closed
                    if (shown.contains(cell)) return false;                    // destination (air in the worst case): look on
                    leak[0] = cell.toString();
                    return true;
                });
                assertNull(leak[0], () -> "real world seen at " + leak[0] + " frame " + frame + " eye " + eyeLocal);
                assertTrue(closed, () -> "ray never closed, frame " + frame + " eye " + eyeLocal);
                rays++;
            }
        }
        assertEquals(160 * 60, rays);
        assertEquals(160, views);
    }

    @Test void givenRandomFlatViews_whenRaysGoDownThroughTheHole_thenEveryRayEndsOnTheShell() {
        Random random = new Random(2811);
        for (int round = 0; round < 120; round++) {
            int w = 2 + random.nextInt(7), dpt = 2 + random.nextInt(7), x0 = random.nextInt(30) - 15, z0 = random.nextInt(30) - 15, y = 64;
            Set<BlockPosition> mask = new LinkedHashSet<>();
            for (int x = 0; x < w; x++) for (int z = 0; z < dpt; z++) mask.add(new BlockPosition(x0 + x, y, z0 + z));
            if (round % 4 == 0 && w > 2 && dpt > 2) mask.remove(new BlockPosition(x0 + w / 2, y, z0 + dpt / 2));   // a pillar in the middle
            HorizontalFrame frame = new HorizontalFrame(WORLD, new Point3(x0 + w / 2.0, y + FlatPortals.PLANE, z0 + dpt / 2.0), w / 2.0, dpt / 2.0);
            Point3 eye = new Point3(x0 + w / 2.0 + (random.nextDouble() * 2 - 1) * (w + 3), y + FlatPortals.PLANE + .2 + random.nextDouble() * 6,
                    z0 + dpt / 2.0 + (random.nextDouble() * 2 - 1) * (dpt + 3));
            Map<BlockPosition, Integer> seen = ViewShell.horizontal(frame, eye, mask, R, D);
            int room = ViewShell.CELL_CAP - 40 - mask.size();
            int depth = ViewShell.depthFor(seen, D, room);
            Set<BlockPosition> shown = coreFlat(frame, eye, mask, depth);
            Set<BlockPosition> shell = ViewShell.cells(seen, depth, shown, p -> false);
            assertTrue(shown.size() + shell.size() <= room + mask.size());
            List<BlockPosition> holes = new ArrayList<>(mask);
            for (int k = 0; k < 60; k++) {
                BlockPosition m = holes.get(random.nextInt(holes.size()));
                Point3 through = new Point3(m.x() + .0005 + random.nextDouble() * .999, frame.origin().y(), m.z() + .0005 + random.nextDouble() * .999);
                Point3 dir = through.subtract(eye);
                Point3 start = through.add(dir.scale(1e-7 / Math.sqrt(dir.distanceSquared(new Point3(0, 0, 0)))));
                String[] leak = {null};
                boolean closed = walk(start, dir, 400, cell -> {
                    if (cell.y() + 1 > frame.origin().y() - 1e-9) return !mask.contains(cell);   // the hole's layer: the floor beside it stops the ray
                    if (shell.contains(cell)) return true;
                    if (shown.contains(cell)) return false;
                    leak[0] = cell.toString();
                    return true;
                });
                int r = round;
                assertNull(leak[0], () -> "real world seen at " + leak[0] + " round " + r);
                assertTrue(closed);
            }
        }
    }

    @Test void givenDestinationAirInsideTheBox_thenTheShellNeverCoversIt() {
        ViewFrame frame = new ViewFrame(WORLD, new Point3(.5, 64, .5), 0, 1.5, 3);
        Point3 eye = new Point3(.5, 65.62, 4.5);
        Map<BlockPosition, Integer> seen = ViewShell.upright(frame, eye, R, D);
        int depth = ViewShell.depthFor(seen, D, ViewShell.CELL_CAP);
        Set<BlockPosition> shown = coreUpright(frame, eye, depth);
        Set<BlockPosition> shell = ViewShell.cells(seen, depth, shown, p -> false);
        assertFalse(shown.isEmpty());
        for (BlockPosition p : shown) assertFalse(shell.contains(p), p.toString());
        // the opening layer (z = 0 here) and everything in front of it stay untouched
        for (BlockPosition p : shell) assertTrue(p.z() < 0, p.toString());
        // the back wall: layer 16 behind the opening of a 3x3 portal 4 blocks away is closed (centre ray)
        assertTrue(shell.contains(new BlockPosition(0, 65, -16)), "back wall");
    }

    @Test void givenExcludedCells_thenTheShellLeavesThemOut() {
        ViewFrame frame = new ViewFrame(WORLD, new Point3(.5, 64, .5), 0, 1.5, 3);
        Point3 eye = new Point3(.5, 65.62, .7);
        Map<BlockPosition, Integer> seen = ViewShell.upright(frame, eye, R, D);
        Set<BlockPosition> all = ViewShell.cells(seen, 16, Set.of(), p -> false);
        BlockPosition body = all.iterator().next();
        assertFalse(ViewShell.cells(seen, 16, Set.of(), body::equals).contains(body));
        var box = new org.bukkit.util.BoundingBox(.2, 64, -.4, .8, 65.8, .2);
        assertTrue(PortalPreview.inside(box, new BlockPosition(0, 64, -1)), "a cell right behind the feet touches the body");
        assertFalse(PortalPreview.inside(box, new BlockPosition(0, 64, -3)));
    }

    @Test void givenAnEyeBehindOrInThePlane_thenThereIsNoShell() {
        ViewFrame frame = new ViewFrame(WORLD, new Point3(.5, 64, .5), 0, 1.5, 3);
        assertTrue(ViewShell.upright(frame, new Point3(.5, 65, -2), R, D).isEmpty());
        assertTrue(ViewShell.upright(frame, new Point3(.5, 65, .5), R, D).isEmpty());
        HorizontalFrame flat = new HorizontalFrame(WORLD, new Point3(1, 64.75, 1), 1, 1);
        assertTrue(ViewShell.horizontal(flat, new Point3(1, 64, 1), Set.of(new BlockPosition(0, 64, 0)), R, D).isEmpty());
    }

    @Test void depthForTakesTheDeepestDepthThatFits() {
        Map<BlockPosition, Integer> seen = new LinkedHashMap<>();
        for (int layer = 0; layer <= 16; layer++) for (int i = 0; i < 100; i++) seen.put(new BlockPosition(i, layer, 0), layer);
        assertEquals(16, ViewShell.depthFor(seen, 16, 1700));
        assertEquals(15, ViewShell.depthFor(seen, 16, 1699));
        assertEquals(9, ViewShell.depthFor(seen, 16, 1000));
        assertEquals(1, ViewShell.depthFor(seen, 16, 10));
    }

    /** Cells and ticks of typical views, printed for the release notes; every one fits Core's limit. */
    @Test void typicalViewsFitAndCompleteWithinAFewTicks() {
        for (int[] size : new int[][] {{2, 3}, {3, 3}, {4, 5}}) for (double distance : new double[] {1.5, 3, 6}) {
            ViewFrame frame = new ViewFrame(WORLD, PortalShapes.uprightOrigin(0, 64, 0, 0, size[0]), 0, size[0] / 2.0, size[1]);
            Point3 eye = frame.global(new Point3(0, 1.62, distance));
            Set<BlockPosition> border = PortalBorder.upright(frame, Set.of());
            int room = ViewShell.CELL_CAP - border.size();
            Map<BlockPosition, Integer> seen = ViewShell.upright(frame, eye, R, D);
            int depth = ViewShell.depthFor(seen, D, room);
            Set<BlockPosition> shown = coreUpright(frame, eye, depth);
            Set<BlockPosition> shell = ViewShell.cells(seen, depth, shown, p -> false);
            Set<BlockPosition> before = coreUpright(frame, eye, D);
            int total = border.size() + shown.size() + shell.size();
            assertTrue(total <= ViewShell.CELL_CAP);
            System.out.printf("view %dx%d at %.1f: depth %d, projection %d (1.28.0: %d), shell %d, rim %d, total %d, ticks at %d/tick: %d%n",
                    size[0], size[1], distance, depth, shown.size(), before.size(), shell.size(), border.size(), total,
                    PortalPreview.BLOCK_BUDGET, (total + PortalPreview.BLOCK_BUDGET - 1) / PortalPreview.BLOCK_BUDGET);
        }
    }

    @Test void budgetOrderPutsTheOpeningFirstAndTheShellAmongTheCellsByDistance() {
        ViewFrame frame = new ViewFrame(WORLD, PortalShapes.uprightOrigin(0, 64, 0, 0, 2), 0, 1, 3);
        Point3 eye = frame.global(new Point3(0, 1.62, 3));
        Set<BlockPosition> opening = new LinkedHashSet<>();
        for (int x = 0; x < 2; x++) for (int y = 64; y < 67; y++) opening.add(new BlockPosition(x, y, 0));
        Map<BlockPosition, Integer> seen = ViewShell.upright(frame, eye, R, D);
        int depth = ViewShell.depthFor(seen, D, ViewShell.CELL_CAP - opening.size());
        Set<BlockPosition> shown = coreUpright(frame, eye, depth);
        Set<BlockPosition> shell = ViewShell.cells(seen, depth, shown, p -> false);
        BlockData air = mock(BlockData.class), dark = mock(BlockData.class);
        Map<BlockPosition, BlockData> blocks = new LinkedHashMap<>();
        opening.forEach(p -> blocks.put(p, air));
        shown.forEach(p -> blocks.put(p, air));
        shell.forEach(p -> blocks.putIfAbsent(p, dark));
        List<BlockPosition> order = new ArrayList<>(PortalPreview.prioritize(blocks, opening, eye).keySet());
        assertEquals(opening, new LinkedHashSet<>(order.subList(0, opening.size())), "opening first");
        for (int i = opening.size() + 1; i < order.size(); i++)
            assertTrue(order.get(i - 1).centre().distanceSquared(eye) <= order.get(i).centre().distanceSquared(eye) + 1e-9, "nearest first");
        // the shell is spread through the order, not appended: some shell cells go out in the first tick's budget
        long firstTick = order.subList(0, PortalPreview.BLOCK_BUDGET).stream().filter(shell::contains).count();
        assertTrue(firstTick > 0, "shell cells in the first tick: " + firstTick);
        assertTrue(order.size() <= ViewShell.CELL_CAP);
    }

    // ---- 1.28.1 even-width portals

    @Test void givenEvenWidths_thenTheOpeningCoversExactlyTheCheckedCells() {
        for (int width = 2; width <= 8; width++) for (int facing = 0; facing < 4; facing++) {
            ViewFrame frame = new ViewFrame(WORLD, PortalShapes.uprightOrigin(10, 64, 5, facing, width), facing, width / 2.0, 3);
            // the cells /vportal create checks, as in PortalsPlugin
            double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
            for (double x = -frame.halfWidth() + .5; x < frame.halfWidth(); x++) {
                BlockPosition p = BlockPosition.containing(frame.global(new Point3(x, .5, 0)));
                double lateral = facing % 2 == 0 ? p.x() : p.z();
                min = Math.min(min, lateral); max = Math.max(max, lateral + 1);
            }
            Point3 a = frame.global(new Point3(-frame.halfWidth(), 0, 0)), b = frame.global(new Point3(frame.halfWidth(), 0, 0));
            double lo = facing % 2 == 0 ? Math.min(a.x(), b.x()) : Math.min(a.z(), b.z()), hi = facing % 2 == 0 ? Math.max(a.x(), b.x()) : Math.max(a.z(), b.z());
            assertEquals(min, lo, 1e-9, "width " + width + " facing " + facing);
            assertEquals(max, hi, 1e-9, "width " + width + " facing " + facing);
            assertEquals(width, max - min, 1e-9);
        }
    }

    @Test void givenAnOldEvenWidthFrame_thenItIsMovedHalfABlockOnceAndOddOnesStay() {
        for (int facing = 0; facing < 4; facing++) {
            ViewFrame old = new ViewFrame(WORLD, new Point3(10.5, 64, 5.5), facing, 1, 3);
            ViewFrame moved = PortalShapes.centred(old);
            ViewFrame made = new ViewFrame(WORLD, PortalShapes.uprightOrigin(10, 64, 5, facing, 2), facing, 1, 3);
            assertEquals(made, moved, "facing " + facing);
            assertSame(moved, PortalShapes.centred(moved), "only once");
            ViewFrame odd = new ViewFrame(WORLD, new Point3(10.5, 64, 5.5), facing, 1.5, 3);
            assertSame(odd, PortalShapes.centred(odd));
        }
        Portal upright = new Portal("a", UUID.randomUUID(), new ViewFrame(WORLD, new Point3(10.5, 64, 5.5), 0, 2, 3), "b", true, 0);
        Portal door = new Portal("d", UUID.randomUUID(), new ViewFrame(WORLD, new Point3(10.5, 64, 5.5), 0, 1, 2), "b", true, 0, Set.of(), false, Portal.Shape.DOOR);
        Map<String, Portal> all = Map.of("a", upright, "d", door);
        Map<String, Portal> centred = PortalShapes.centred(all);
        assertEquals(11.0, centred.get("a").frame().origin().x(), 1e-9);
        assertSame(door, centred.get("d"), "door frames are built on their doors already");
        assertSame(centred, PortalShapes.centred(centred));
    }

    @Test void givenShellSwitchedOff_thenNoShellBlock() {
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        config.set("views.shell", false);
        assertNull(CoreViews.shellBlock(config));
    }
}
