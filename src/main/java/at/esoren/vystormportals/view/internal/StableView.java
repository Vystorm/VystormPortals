package at.esoren.vystormportals.view.internal;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.HorizontalFrame;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 1.28.2: the cells of a portal view, chosen so that they stay put while the viewer moves. Before, every sample took
 * the cells whose centre the eye saw through the opening, a dark shell for the rest of what it saw and the deepest
 * depth that fitted Core's 4096 cells, all from the exact eye of that tick: cells along the edge of the sight cone
 * changed between the copied block, the shell and the real world with every small step, and the back wall moved
 * between depths (16, 13, 16) as the cell count rose and fell.
 * <p>Now one lattice is fixed per portal pair: the box behind the opening (to each side {@code radius} cells, in depth
 * as many layers as fit the cap even when the whole box is seen), a ring of shell cells around it and a shell wall
 * behind it. What a cell shows depends only on its position (inside: the copied destination block; ring and back
 * wall: the shell block), never on the eye. The eye only decides WHICH cells are sent: a cell is added as soon as any
 * part of it is seen through the opening and removed only when it is not seen even through the opening widened by
 * {@link #KEEP_MARGIN} (hysteresis), so small eye moves never take a cell back, a head turn changes nothing, and the
 * back wall and the shell do not move. Pure geometry, no world access. Internal, not API. */
public final class StableView {
    /**
     * How far (blocks, on the opening plane) a shown cell may leave the opening before it is taken back. Below the
     * width of the rim (one block) a kept cell that is no longer seen through the opening lies behind the rim, the
     * frame or the floor around a hole, so keeping it shows nothing wrong.
     */
    static final double KEEP_MARGIN = .5;

    /** One lattice cell: its position, its layer behind the opening, whether it is shell, and its box in frame space. */
    record Cell(BlockPosition pos, int layer, boolean shell, double[] box) {}

    private final List<Cell> cells;
    private final Set<BlockPosition> always;
    private final int depth;
    private final Sight sight;

    private final Cover cover;

    private interface Sight { boolean seen(Point3 eye, Cell cell, double margin); }

    /**
     * 1.29.0: whether every part of a cell that the eye would see OUTSIDE the opening lies behind a solid real block
     * of the portal plane (frame, wall). A client block is a whole block: one that is only partly seen through the
     * opening also shows beside it, and around a free-standing frame that put black shell blocks next to the portal.
     */
    private interface Cover { boolean hidden(Point3 eye, Cell cell, Predicate<BlockPosition> solid); }

    private StableView(List<Cell> cells, Set<BlockPosition> always, int depth, Sight sight, Cover cover) {
        this.cells = List.copyOf(cells); this.always = Set.copyOf(always); this.depth = depth; this.sight = sight; this.cover = cover;
    }

    /** Internal, not API. */
    public int depth() { return depth; }
    List<Cell> cells() { return cells; }

    /**
     * The view behind an upright opening on Core's projection lattice ({@code global(x, y + .5, -z - .5)}), with the
     * deepest depth (1 .. {@code maxDepth}) whose WHOLE lattice fits into {@code room} cells: the shell ring one cell
     * beside the box and the back wall at that depth when {@code shell}, else the box alone. Internal, not API. */
    public static StableView upright(ViewFrame frame, int radius, int maxDepth, int room, boolean shell) {
        List<Cell> all = new ArrayList<>();
        Set<BlockPosition> taken = new HashSet<>();
        int r = radius + 1;
        for (int z = 0; z <= maxDepth; z++) for (int y = -r; y <= r; y++) for (int x = -r; x <= r; x++) {
            BlockPosition p = BlockPosition.containing(frame.global(new Point3(x, y + .5, -z - .5)));
            if (taken.contains(p)) continue;
            Point3 a = frame.local(new Point3(p.x(), p.y(), p.z())), b = frame.local(new Point3(p.x() + 1, p.y() + 1, p.z() + 1));
            double[] box = {Math.min(a.x(), b.x()), Math.max(a.x(), b.x()), Math.min(a.y(), b.y()), Math.max(a.y(), b.y()), Math.min(a.z(), b.z()), Math.max(a.z(), b.z())};
            if (box[5] > 1.0e-9) continue;   // not wholly behind the opening plane: the opening itself, its rim and frame
            taken.add(p);
            all.add(new Cell(p, z, Math.abs(x) == r || Math.abs(y) == r, box));
        }
        int depth = depthFor(all, maxDepth, room, shell);
        return new StableView(fix(all, depth, shell), Set.of(), depth, (eye, cell, margin) -> seenUpright(frame, frame.local(eye), cell.box(), margin),
                (eye, cell, solid) -> hiddenOutside(frame, frame.local(eye), cell.box(), solid));
    }

    /**
     * The view below a flat opening on Core's lattice ({@code floor(origin) + (x, -down, z)}): the hole's own cells
     * ({@code mask}, layer 0, always shown), the box below it and, with {@code shell}, the ring and the bottom wall. Internal, not API. */
    public static StableView horizontal(HorizontalFrame frame, Set<BlockPosition> mask, int radius, int maxDepth, int room, boolean shell) {
        List<Cell> all = new ArrayList<>();
        int cx = (int) Math.floor(frame.origin().x()), cz = (int) Math.floor(frame.origin().z()), planeY = (int) Math.floor(frame.origin().y());
        int r = radius + 1;
        for (int down = 1; down <= maxDepth; down++) for (int z = -r; z <= r; z++) for (int x = -r; x <= r; x++) {
            BlockPosition p = new BlockPosition(cx + x, planeY - down, cz + z);
            all.add(new Cell(p, down, Math.abs(x) == r || Math.abs(z) == r, null));
        }
        int depth = depthFor(all, maxDepth, room - mask.size(), shell);
        Set<BlockPosition> holes = Set.copyOf(mask);
        int[] b = bounds(holes);
        return new StableView(fix(all, depth, shell), holes, depth, (eye, cell, margin) -> seenDown(frame, eye, holes, b, cell.pos(), margin),
                (eye, cell, solid) -> true);
    }

    /** {minX, maxX + 1, minZ, maxZ + 1} of the hole cells. */
    private static int[] bounds(Set<BlockPosition> mask) {
        int[] b = {Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE};
        for (BlockPosition m : mask) { b[0] = Math.min(b[0], m.x()); b[1] = Math.max(b[1], m.x() + 1); b[2] = Math.min(b[2], m.z()); b[3] = Math.max(b[3], m.z() + 1); }
        return b;
    }

    /** Cells at the chosen depth: shell when on the ring or the back wall (and the shell is on), else copied. */
    private static List<Cell> fix(List<Cell> all, int depth, boolean shell) {
        List<Cell> out = new ArrayList<>();
        for (Cell c : all) {
            if (!counts(c, depth, shell)) continue;
            out.add(new Cell(c.pos(), c.layer(), shell && (c.shell() || c.layer() == depth), c.box()));
        }
        return out;
    }

    private static boolean counts(Cell c, int depth, boolean shell) {
        return shell ? c.layer() <= depth : !c.shell() && c.layer() < depth;
    }

    /** The deepest depth whose whole lattice (seen from anywhere) fits into {@code room}; at least 1. */
    static int depthFor(List<Cell> all, int maxDepth, int room, boolean shell) {
        for (int d = maxDepth; d > 1; d--) {
            int n = 0;
            for (Cell c : all) if (counts(c, d, shell)) n++;
            if (n <= room) return d;
        }
        return 1;
    }

    /**
     * The cells to send for an eye: every lattice cell of which any part is seen through the opening, plus every cell
     * of {@code shown} still seen through the opening widened by {@link #KEEP_MARGIN}; never an {@code excluded} one.
     * The hole cells of a flat view are always in. Lattice order (front layers first).
     */
    Set<BlockPosition> select(Point3 eye, Set<BlockPosition> shown, Predicate<BlockPosition> excluded) {
        return select(eye, shown, excluded, null);
    }

    /**
     * As {@link #select(Point3, Set, Predicate)}; with {@code solid} (which real cells hide what lies behind them) a
     * cell is only sent when the parts of it seen outside the opening lie behind such a cell. Internal, not API. */
    public Set<BlockPosition> select(Point3 eye, Set<BlockPosition> shown, Predicate<BlockPosition> excluded, Predicate<BlockPosition> solid) {
        Set<BlockPosition> out = new LinkedHashSet<>();
        for (BlockPosition p : always) if (!excluded.test(p)) out.add(p);
        for (Cell c : cells) {
            if (excluded.test(c.pos())) continue;
            if (!(sight.seen(eye, c, 0) || (shown.contains(c.pos()) && sight.seen(eye, c, KEEP_MARGIN)))) continue;
            if (solid != null && !cover.hidden(eye, c, solid)) continue;
            out.add(c.pos());
        }
        return out;
    }

    /** Whether {@code pos} is a shell cell of this view (ring or back wall). Internal, not API. */
    public boolean shell(BlockPosition pos) { return shellCells().contains(pos); }

    private Set<BlockPosition> shellSet;
    Set<BlockPosition> shellCells() {
        if (shellSet == null) {
            Set<BlockPosition> s = new HashSet<>();
            for (Cell c : cells) if (c.shell()) s.add(c.pos());
            shellSet = s;
        }
        return shellSet;
    }

    /**
     * Whether any part of a cell (its box in frame space) is seen from {@code eyeLocal} through the opening widened by
     * {@code margin}: the bounding rectangle of the box's eight corners projected onto the opening plane overlaps it.
     */
    static boolean seenUpright(ViewFrame frame, Point3 eyeLocal, double[] box, double margin) {
        double[] r = projected(eyeLocal, box);
        return r != null && r[1] > -frame.halfWidth() - margin && r[0] < frame.halfWidth() + margin && r[3] > -margin && r[2] < frame.height() + margin;
    }

    /** {minX, maxX, minY, maxY} of a box's eight corners projected from the eye onto the opening plane; null behind the eye. */
    static double[] projected(Point3 eyeLocal, double[] box) {
        double ex = eyeLocal.x(), ey = eyeLocal.y(), ez = eyeLocal.z();
        if (ez <= 1.0e-6) return null;
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY, minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            double qx = box[(i & 1) == 0 ? 0 : 1], qy = box[(i & 2) == 0 ? 2 : 3], qz = box[(i & 4) == 0 ? 4 : 5];
            double t = ez / (ez - qz);
            double px = ex + t * (qx - ex), py = ey + t * (qy - ey);
            minX = Math.min(minX, px); maxX = Math.max(maxX, px); minY = Math.min(minY, py); maxY = Math.max(maxY, py);
        }
        return new double[] {minX, maxX, minY, maxY};
    }

    /**
     * Whether every point of the cell's projection that lies outside the opening falls on a {@code solid} cell of the
     * portal plane (sampled just in front of it, one sample per block column and row, so every block it overlaps is
     * tested). A cell seen only through the opening always passes.
     */
    static boolean hiddenOutside(ViewFrame frame, Point3 eyeLocal, double[] box, Predicate<BlockPosition> solid) {
        double[] r = projected(eyeLocal, box);
        if (r == null) return false;
        double hw = frame.halfWidth(), h = frame.height(), eps = 1.0e-4;
        double x0 = r[0] + eps, x1 = Math.max(x0, r[1] - eps), y0 = r[2] + eps, y1 = Math.max(y0, r[3] - eps);
        if (x0 >= -hw && x1 <= hw && y0 >= 0 && y1 <= h) return true;
        for (double x = x0; ; x = Math.min(x + 1, x1)) {
            for (double y = y0; ; y = Math.min(y + 1, y1)) {
                boolean open = x > -hw && x < hw && y > 0 && y < h;
                if (!open && !solid.test(BlockPosition.containing(frame.global(new Point3(x, y, .01))))) return false;
                if (y >= y1) break;
            }
            if (x >= x1) break;
        }
        return true;
    }

    /** Whether any part of cell {@code p} below a flat opening is seen from {@code eye} through a hole cell widened by {@code margin}. */
    static boolean seenDown(HorizontalFrame frame, Point3 eye, Set<BlockPosition> mask, int[] bounds, BlockPosition p, double margin) {
        if (mask.isEmpty() || eye.y() - frame.origin().y() <= 1.0e-6) return false;
        double[] box = ViewShell.projectedDown(frame, eye, p);
        if (box == null || box[1] <= bounds[0] - margin || box[0] >= bounds[1] + margin || box[3] <= bounds[2] - margin || box[2] >= bounds[3] + margin) return false;
        for (BlockPosition m : mask) {
            if (box[1] > m.x() - margin && box[0] < m.x() + 1 + margin && box[3] > m.z() - margin && box[2] < m.z() + 1 + margin) return true;
        }
        return false;
    }
}
