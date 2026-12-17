package at.esoren.vystormportals.portal.internal;

import at.esoren.vystormportals.Portal;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Geometry of flat portals (1.28.0): a rectangular hole of 2 to 8 by 2 to 8 open cells in one block layer, closed on
 * all four sides by solid blocks (an obsidian frame on the ground, a hole dug into a floor, a frame in a ceiling).
 * A floor portal is entered by falling in (the feet cross a plane 3/4 up the hole layer), a ceiling portal by jumping or
 * flying up into it (the head crosses a plane 1/4 up the hole layer); both directions count for both kinds.
 * Pure and tested without a server. Internal, not API. */
public final class FlatPortals {
    /** The feet plane of a flat portal, measured from the bottom of the hole layer (an End portal block is 3/4 high). Internal, not API. */
    public static final double PLANE = .75;
    /** The head plane, measured from the bottom of the hole layer. */
    static final double HEAD_PLANE = .25;
    static final int MIN = 2, MAX = 8;

    private FlatPortals() {}

    /** What detection needs to know about blocks (server-free for tests). Internal, not API. */
    public interface Probe {
        /** Loaded, passable, no liquid: part of a hole. */
        boolean open(int x, int y, int z);
        /** A solid block that can close a hole's side. */
        boolean solid(int x, int y, int z);
    }

    /** The hole: {@code width} cells along x from {@code minX}, {@code depth} cells along z from {@code minZ}, in layer {@code y}. Internal, not API. */
    public record Hole(int minX, int y, int minZ, int width, int depth) {
        /** Internal, not API. */
        public Hole {
            if (width < 1 || depth < 1 || width > 16 || depth > 16) throw new IllegalArgumentException("Hole size out of bounds");
        }
        /** The stand-in frame a flat portal is saved with (see {@link Portal.Shape}). Internal, not API. */
        public ViewFrame frame(UUID world) {
            return new ViewFrame(world, new Point3(minX + width / 2.0, y, minZ + depth / 2.0), 0, width / 2.0, depth);
        }
        /** Internal, not API. */
        public static Hole of(ViewFrame frame) {
            Point3 o = frame.origin();
            int width = (int) Math.round(frame.halfWidth() * 2), depth = (int) Math.round(frame.height());
            return new Hole((int) Math.round(o.x() - width / 2.0), (int) Math.floor(o.y()), (int) Math.round(o.z() - depth / 2.0), width, depth);
        }
        /** Internal, not API. */
        public Set<BlockPosition> cells() {
            Set<BlockPosition> cells = new LinkedHashSet<>();
            for (int x = 0; x < width; x++) for (int z = 0; z < depth; z++) cells.add(new BlockPosition(minX + x, y, minZ + z));
            return Set.copyOf(cells);
        }
        /** The cells beside the four sides (no corners): they close the hole. Internal, not API. */
        public List<BlockPosition> sides() {
            List<BlockPosition> out = new ArrayList<>();
            for (int x = 0; x < width; x++) { out.add(new BlockPosition(minX + x, y, minZ - 1)); out.add(new BlockPosition(minX + x, y, minZ + depth)); }
            for (int z = 0; z < depth; z++) { out.add(new BlockPosition(minX - 1, y, minZ + z)); out.add(new BlockPosition(minX + width, y, minZ + z)); }
            return out;
        }
        /** Internal, not API. */
        public boolean inside(double x, double z) { return x >= minX && x <= minX + width && z >= minZ && z <= minZ + depth; }
        /** Internal, not API. */
        public Point3 centre() { return new Point3(minX + width / 2.0, y, minZ + depth / 2.0); }
    }

    /**
     * The hole that contains the open cell {@code x y z}: open cells of that layer reached from it, a full rectangle of
     * {@link #MIN}..{@link #MAX} per side whose four sides are solid. Null = no such hole (also for an open area). Internal, not API. */
    public static Hole detect(int x, int y, int z, Probe probe) {
        if (!probe.open(x, y, z)) return null;
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{x, z});
        int minX = x, maxX = x, minZ = z, maxZ = z;
        while (!queue.isEmpty()) {
            int[] c = queue.removeFirst();
            if (!seen.add(key(c[0], c[1])) || !probe.open(c[0], y, c[1])) continue;
            if (seen.size() > MAX * MAX || Math.abs(c[0] - x) >= MAX || Math.abs(c[1] - z) >= MAX) return null;
            minX = Math.min(minX, c[0]); maxX = Math.max(maxX, c[0]); minZ = Math.min(minZ, c[1]); maxZ = Math.max(maxZ, c[1]);
            queue.add(new int[]{c[0] + 1, c[1]}); queue.add(new int[]{c[0] - 1, c[1]});
            queue.add(new int[]{c[0], c[1] + 1}); queue.add(new int[]{c[0], c[1] - 1});
        }
        int width = maxX - minX + 1, depth = maxZ - minZ + 1;
        if (width < MIN || depth < MIN || width > MAX || depth > MAX) return null;
        Hole hole = new Hole(minX, y, minZ, width, depth);
        int open = 0;
        for (BlockPosition p : hole.cells()) if (probe.open(p.x(), p.y(), p.z())) open++;
        if (open != width * depth) return null;
        for (BlockPosition p : hole.sides()) if (!probe.solid(p.x(), p.y(), p.z())) return null;
        return hole;
    }

    /**
     * Review fix: a hole is a portal opening only when it is a hole, not a room. A floor hole has a solid bottom (so a
     * refused traveller only drops into it, never down a shaft) and open space above it and above its four sides (the
     * rim is walkable floor); a ceiling hole has open space below it and below its sides. A small room with solid walls
     * therefore never counts as a floor hole. Internal, not API. */
    public static boolean standalone(Hole hole, boolean floor, Probe probe) {
        int beyond = floor ? 1 : -1;
        for (BlockPosition p : hole.cells()) {
            if (!probe.open(p.x(), p.y() + beyond, p.z())) return false;
            if (floor && !probe.solid(p.x(), p.y() - 1, p.z())) return false;
        }
        for (BlockPosition p : hole.sides()) if (!probe.open(p.x(), p.y() + beyond, p.z())) return false;
        return true;
    }

    private static long key(int x, int z) { return ((long) x << 32) ^ (z & 0xffffffffL); }

    /**
     * True when a body moving from {@code from} to {@code to} (feet positions) passes the flat opening: the feet go down
     * through the feet plane, or the head goes up through the head plane, at a point inside the hole.
     */
    static boolean crosses(Hole hole, Point3 from, Point3 to, double bodyHeight) {
        double feet = hole.y() + PLANE;
        if (from.y() >= feet && to.y() < feet) return insideAt(hole, from, to, (from.y() - feet) / (from.y() - to.y()));
        double head = hole.y() + HEAD_PLANE;
        if (from.y() + bodyHeight < head && to.y() + bodyHeight >= head)
            return insideAt(hole, from, to, (head - from.y() - bodyHeight) / (to.y() - from.y()));
        return false;
    }

    private static boolean insideAt(Hole hole, Point3 from, Point3 to, double t) {
        double x = from.x() + t * (to.x() - from.x()), z = from.z() + t * (to.z() - from.z());
        return hole.inside(x, z);
    }

    /**
     * Where somebody arriving at a floor portal stands: on the middle of one of the four sides (feet one layer up),
     * facing away from the hole, so walking on never drops him back in. The side in the arrival view direction
     * ({@code facing}: quarter turn as Minecraft yaw / 90, 0 = south) comes first.
     */
    static List<Spot> floorSpots(Hole hole, int facing) {
        List<Spot> out = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            int q = Math.floorMod(facing + (i == 0 ? 0 : i == 1 ? 1 : i == 2 ? 3 : 2), 4);
            Point3 c = hole.centre();
            Point3 at = switch (q) {
                case 0 -> new Point3(c.x(), hole.y() + 1, hole.minZ() + hole.depth() + .5);
                case 1 -> new Point3(hole.minX() - .5, hole.y() + 1, c.z());
                case 2 -> new Point3(c.x(), hole.y() + 1, hole.minZ() - .5);
                default -> new Point3(hole.minX() + hole.width() + .5, hole.y() + 1, c.z());
            };
            out.add(new Spot(at, q * 90f));
        }
        return out;
    }

    /**
     * Where somebody arriving at a ceiling portal stands: below the middle of the hole, on the first floor found from
     * just under the ceiling down to {@code reach} blocks (feet heights, highest first). The caller checks each with its
     * safe-location test.
     */
    static List<Point3> ceilingSpots(Hole hole, double bodyHeight, int reach) {
        List<Point3> out = new ArrayList<>(reach);
        Point3 c = hole.centre();
        int top = (int) Math.floor(hole.y() - bodyHeight);
        for (int y = top; y > top - reach; y--) out.add(new Point3(c.x(), y, c.z()));
        return out;
    }

    /** An arrival point and the yaw to face there. */
    record Spot(Point3 at, float yaw) {}

    /** Points on the outline of the hole at its feet plane, for particles. Internal, not API. */
    public static List<Point3> outline(Hole hole, int perEdge) {
        double y = hole.y() + PLANE + .05;
        double[][] c = {{hole.minX(), hole.minZ()}, {hole.minX() + hole.width(), hole.minZ()},
                {hole.minX() + hole.width(), hole.minZ() + hole.depth()}, {hole.minX(), hole.minZ() + hole.depth()}};
        List<Point3> out = new ArrayList<>(4 * perEdge);
        for (int e = 0; e < 4; e++) for (int i = 0; i < perEdge; i++) {
            double t = perEdge == 1 ? .5 : i / (double) (perEdge - 1);
            double[] a = c[e], b = c[(e + 1) % 4];
            out.add(new Point3(a[0] + (b[0] - a[0]) * t, y, a[1] + (b[1] - a[1]) * t));
        }
        return out;
    }
}
