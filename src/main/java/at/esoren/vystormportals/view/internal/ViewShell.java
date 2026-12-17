package at.esoren.vystormportals.view.internal;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.HorizontalFrame;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 1.28.1: the dark shell of a portal view. Core's projection copies the destination into a box behind the opening
 * (8 cells to each side, up to 16 layers deep) and only cells whose CENTRE is seen through the opening. Everything
 * else the eye sees through the opening was the viewer's own world: the space behind the box, past its sides, and
 * the slivers of cells along the edge of the sight cone. The shell closes exactly that space with one block for this
 * viewer: every cell of which any part is seen through the opening, out to one ring beside the box and one layer behind
 * it, that the projection does not fill itself. Destination air inside the box stays air (it is part of the
 * projection), so the shell is only met where the copied space ends.
 * <p>Pure geometry on the server thread's values; no world access. "Seen" is conservative: the bounding rectangle of
 * the cell's eight corners, projected from the eye onto the opening plane, overlaps the opening. That is a superset of
 * the cells a ray through the opening passes, so no ray from the eye through the opening reaches an uncovered cell of
 * the viewer's world before the back wall. Internal, not API. */
public final class ViewShell {
    private ViewShell() {}

    /** Core's limit of cells per view (projection and {@code BlockView.replace}). Internal, not API. */
    public static final int CELL_CAP = 4096;

    /**
     * Seen cells behind an upright opening on Core's projection lattice ({@code global(x, y + .5, -z - .5)}), widened by
     * one cell on each side and one layer at the back: cell -> layer {@code z} (0 .. {@code maxDepth}). Cells that are
     * not wholly behind the opening plane (the opening itself, its rim and frame) are never included.
     */
    static Map<BlockPosition, Integer> upright(ViewFrame frame, Point3 eye, int radius, int maxDepth) {
        Map<BlockPosition, Integer> seen = new LinkedHashMap<>();
        Point3 e = frame.local(eye);
        if (e.z() <= 1.0e-6) return seen;
        int r = radius + 1;
        for (int z = 0; z <= maxDepth; z++) for (int y = -r; y <= r; y++) for (int x = -r; x <= r; x++) {
            BlockPosition p = BlockPosition.containing(frame.global(new Point3(x, y + .5, -z - .5)));
            if (!seen.containsKey(p) && seenUpright(frame, e, p)) seen.put(p, z);
        }
        return seen;
    }

    /** Whether any part of cell {@code p} is seen from {@code eyeLocal} through the opening rectangle of {@code frame}. */
    static boolean seenUpright(ViewFrame frame, Point3 eyeLocal, BlockPosition p) {
        Point3 a = frame.local(new Point3(p.x(), p.y(), p.z())), b = frame.local(new Point3(p.x() + 1, p.y() + 1, p.z() + 1));
        double x0 = Math.min(a.x(), b.x()), x1 = Math.max(a.x(), b.x());
        double y0 = Math.min(a.y(), b.y()), y1 = Math.max(a.y(), b.y());
        double z0 = Math.min(a.z(), b.z()), z1 = Math.max(a.z(), b.z());
        if (z1 > 1.0e-9) return false;   // not wholly behind the opening plane
        double ex = eyeLocal.x(), ey = eyeLocal.y(), ez = eyeLocal.z();
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY, minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            double qx = (i & 1) == 0 ? x0 : x1, qy = (i & 2) == 0 ? y0 : y1, qz = (i & 4) == 0 ? z0 : z1;
            double t = ez / (ez - qz);
            double px = ex + t * (qx - ex), py = ey + t * (qy - ey);
            minX = Math.min(minX, px); maxX = Math.max(maxX, px); minY = Math.min(minY, py); maxY = Math.max(maxY, py);
        }
        return maxX > -frame.halfWidth() && minX < frame.halfWidth() && maxY > 0 && minY < frame.height();
    }

    /**
     * Seen cells below a flat opening on Core's lattice ({@code floor(origin) + (x, -down, z)}), widened by one cell
     * on each side and one layer at the bottom: cell -> layer {@code down} (1 .. {@code maxDepth}). The opening's own
     * layer (the hole and the floor around it) is never included. {@code mask}: the hole's cells.
     */
    static Map<BlockPosition, Integer> horizontal(HorizontalFrame frame, Point3 eye, Set<BlockPosition> mask, int radius, int maxDepth) {
        Map<BlockPosition, Integer> seen = new LinkedHashMap<>();
        double above = eye.y() - frame.origin().y();
        if (above <= 1.0e-6 || mask.isEmpty()) return seen;
        int minMX = Integer.MAX_VALUE, maxMX = Integer.MIN_VALUE, minMZ = Integer.MAX_VALUE, maxMZ = Integer.MIN_VALUE;
        for (BlockPosition m : mask) {
            minMX = Math.min(minMX, m.x()); maxMX = Math.max(maxMX, m.x()); minMZ = Math.min(minMZ, m.z()); maxMZ = Math.max(maxMZ, m.z());
        }
        int cx = (int) Math.floor(frame.origin().x()), cz = (int) Math.floor(frame.origin().z()), planeY = (int) Math.floor(frame.origin().y());
        int r = radius + 1;
        for (int down = 1; down <= maxDepth; down++) for (int z = -r; z <= r; z++) for (int x = -r; x <= r; x++) {
            BlockPosition p = new BlockPosition(cx + x, planeY - down, cz + z);
            double[] box = projectedDown(frame, eye, p);
            if (box == null || box[1] <= minMX || box[0] >= maxMX + 1 || box[3] <= minMZ || box[2] >= maxMZ + 1) continue;
            for (BlockPosition m : mask) {
                if (box[1] > m.x() && box[0] < m.x() + 1 && box[3] > m.z() && box[2] < m.z() + 1) { seen.put(p, down); break; }
            }
        }
        return seen;
    }

    /** {minX, maxX, minZ, maxZ} of cell {@code p} projected from the eye onto the flat opening's plane; null if not below it. */
    static double[] projectedDown(HorizontalFrame frame, Point3 eye, BlockPosition p) {
        double plane = frame.origin().y(), above = eye.y() - plane;
        if (p.y() + 1 - plane > 1.0e-9) return null;
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY, minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            double qx = p.x() + (i & 1), qy = p.y() + ((i >> 1) & 1), qz = p.z() + ((i >> 2) & 1);
            double t = above / (above - (qy - plane));
            double px = eye.x() + t * (qx - eye.x()), pz = eye.z() + t * (qz - eye.z());
            minX = Math.min(minX, px); maxX = Math.max(maxX, px); minZ = Math.min(minZ, pz); maxZ = Math.max(maxZ, pz);
        }
        return new double[] {minX, maxX, minZ, maxZ};
    }

    /**
     * The deepest view depth (1 .. {@code maxDepth}) whose seen cells, back wall included, fit into {@code room}
     * cells. The projection of that depth only fills cells of the same set, so view plus shell never exceed it.
     */
    static int depthFor(Map<BlockPosition, Integer> seen, int maxDepth, int room) {
        int[] perLayer = new int[maxDepth + 1];
        for (int layer : seen.values()) if (layer >= 0 && layer <= maxDepth) perLayer[layer]++;
        int best = 1, total = 0;
        for (int d = 0; d <= maxDepth; d++) {
            total += perLayer[d];
            if (d >= 1 && total <= room) best = d;
        }
        return best;
    }

    /**
     * The shell for a view of {@code depth}: the seen cells up to and including layer {@code depth} that the view does
     * not show itself ({@code shown}) and that are not {@code excluded} (the viewer's own body, unloaded or out of the
     * world), nearest layers first.
     */
    static Set<BlockPosition> cells(Map<BlockPosition, Integer> seen, int depth, Set<BlockPosition> shown, Predicate<BlockPosition> excluded) {
        Set<BlockPosition> shell = new LinkedHashSet<>();
        for (Map.Entry<BlockPosition, Integer> e : seen.entrySet()) {
            if (e.getValue() > depth || shown.contains(e.getKey()) || excluded.test(e.getKey())) continue;
            shell.add(e.getKey());
        }
        return shell;
    }
}
