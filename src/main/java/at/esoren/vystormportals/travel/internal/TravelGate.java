package at.esoren.vystormportals.travel.internal;

import at.esoren.vystormportals.portal.internal.FlatPortals;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.HorizontalFrame;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Geometry of a travel gate (1.21.0): a portal for /home, /warp and /spawn, door-sized (1x2) by default and up to 3x3
 * with the size upgrade (1.29.0). It forms preferably in the wall in front of the player (the wall blocks become a
 * client-only window, nothing is broken), otherwise it stands free in front of the player. 1.29.0: a player who looks
 * down gets a gate that lies in the floor ahead ({@code floor}, a square of {@code width} blocks) and is entered by
 * stepping onto it. {@code base} is the lower block of the player's column (floor gates: the floor block of the
 * square's centre); {@code facing} is the quarter turn of the player's view (0 = south/+z, 1 = west/-x, 2 = north,
 * 3 = east, as Minecraft yaw / 90). The window's +z side faces the player. Pure and tested without a server. Internal, not API. */
public record TravelGate(UUID world, BlockPosition base, int facing, boolean inWall, int width, int height, boolean floor) {
    /** Internal, not API. */
    public static final int HEIGHT = 2;
    static final int MAX_WIDTH = 3, MAX_HEIGHT = 3;
    /**
     * How far in front of the window plane a player counts as "walking in": half a block before the wall face. The
     * server never lets a player into the real wall, and a walking player skips the last few centimetres before it. Internal, not API. */
    public static final double REACH = 1.3;
    /** Wall gates up to this many blocks ahead. */
    static final int WALL_RANGE = 3;
    /** Looking down at least this steeply (degrees) asks for a floor gate. Internal, not API. */
    public static final float FLOOR_PITCH = 55;

    /** Width and height of an upright gate; a floor gate is {@code width} by {@code width}. Internal, not API. */
    public record Size(int width, int height) {
        /** Internal, not API. */
        public static final Size DOOR = new Size(1, HEIGHT);
        /** Internal, not API. */
        public Size {
            width = Math.clamp(width, 1, MAX_WIDTH);
            height = Math.clamp(height, HEIGHT, MAX_HEIGHT);
        }
        /** Reads "2x3" (width x height); anything else is the door size. Internal, not API. */
        public static Size parse(String text) {
            if (text == null) return DOOR;
            String[] parts = text.trim().toLowerCase(java.util.Locale.ROOT).split("x");
            try { return parts.length == 2 ? new Size(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim())) : DOOR; }
            catch (NumberFormatException wrong) { return DOOR; }
        }
        @Override public String toString() { return width + "x" + height; }
    }

    /** Internal, not API. */
    public TravelGate {
        facing = Math.floorMod(facing, 4);
        width = Math.clamp(width, 1, MAX_WIDTH);
        height = floor ? 1 : Math.clamp(height, HEIGHT, MAX_HEIGHT);
    }

    /** The door-sized upright gate of 1.21.0. Internal, not API. */
    public TravelGate(UUID world, BlockPosition base, int facing, boolean inWall) { this(world, base, facing, inWall, 1, HEIGHT, false); }

    /** Quarter turn for a yaw in degrees. Internal, not API. */
    public static int facing(float yaw) { return Math.floorMod(Math.round(yaw / 90f), 4); }

    /** Unit forward vector (x, z) for a quarter turn. Internal, not API. */
    public static int[] forward(int facing) {
        return switch (Math.floorMod(facing, 4)) { case 0 -> new int[]{0, 1}; case 1 -> new int[]{-1, 0}; case 2 -> new int[]{0, -1}; default -> new int[]{1, 0}; };
    }

    /** Unit vector (x, z) to the side of a quarter turn. */
    static int[] side(int facing) { int[] f = forward(facing); return new int[]{-f[1], f[0]}; }

    /** Yaw in degrees of a quarter turn. */
    static float yaw(int facing) { return Math.floorMod(facing, 4) * 90f; }

    /** What the placement needs to know about blocks (server-free for tests). Internal, not API. */
    public interface Probe {
        /** A full, solid wall block (opaque cube) a gate may form in. */
        boolean wall(int x, int y, int z);
        /** Passable, no liquid, loaded: a player can stand in it. */
        boolean free(int x, int y, int z);
        /** Solid ground to stand on. */
        boolean floor(int x, int y, int z);
    }

    /** The door-sized gate for a player at feet block {@code x, y, z} looking along {@code facing}. Internal, not API. */
    public static TravelGate place(UUID world, int x, int y, int z, int facing, Probe probe) { return place(world, x, y, z, facing, Size.DOOR, probe); }

    /**
     * Where the gate forms for a player at feet block {@code x, y, z} looking along {@code facing}: the first wall
     * within {@link #WALL_RANGE} blocks ahead that is as high as the gate with free space in front of it, else a free
     * standing gate 2 (then 1) blocks ahead on solid ground, else one block higher (a step), else anywhere free.
     * A wall comes first: a wall too small for the size gets a door-sized gate, before a big gate stands free in
     * front of it. Null = no room. Internal, not API. */
    public static TravelGate place(UUID world, int x, int y, int z, int facing, Size size, Probe probe) {
        boolean door = size.equals(Size.DOOR);
        TravelGate gate = inWall(world, x, y, z, facing, size, probe);
        if (gate == null && !door) gate = inWall(world, x, y, z, facing, Size.DOOR, probe);
        if (gate == null) gate = standing(world, x, y, z, facing, size, probe);
        if (gate == null && !door) gate = standing(world, x, y, z, facing, Size.DOOR, probe);
        return gate;
    }

    private static int[] offsets(int width) {
        int[] out = new int[width];
        for (int i = 0; i < width; i++) out[i] = i - (width - 1) / 2;
        return out;
    }

    private static TravelGate inWall(UUID world, int x, int y, int z, int facing, Size size, Probe probe) {
        int[] f = forward(facing), s = side(facing), off = offsets(size.width());
        for (int d = 1; d <= WALL_RANGE; d++) {
            int cx = x + f[0] * d, cz = z + f[1] * d;
            if (probe.wall(cx, y, cz) && probe.wall(cx, y + 1, cz)) {
                boolean open = true;
                for (int k = 1; k < d && open; k++) open = probe.free(x + f[0] * k, y, z + f[1] * k) && probe.free(x + f[0] * k, y + 1, z + f[1] * k);
                // every cell a wall block with free space before it
                for (int o : off) for (int h = 0; h < size.height() && open; h++) {
                    int wx = cx + s[0] * o, wz = cz + s[1] * o;
                    open = probe.wall(wx, y + h, wz) && probe.free(wx - f[0], y + h, wz - f[1]);
                }
                if (open) return new TravelGate(world, new BlockPosition(cx, y, cz), facing, true, size.width(), size.height(), false);
                break;   // the first obstacle decides: a wall with something in front of it is no doorway
            }
            if (!probe.free(cx, y, cz) || !probe.free(cx, y + 1, cz)) break;
        }
        return null;
    }

    private static TravelGate standing(UUID world, int x, int y, int z, int facing, Size size, Probe probe) {
        int[] f = forward(facing), s = side(facing), off = offsets(size.width());
        TravelGate floating = null;
        for (int raise = 0; raise <= 1; raise++) for (int d : new int[]{2, 1}) {
            int cx = x + f[0] * d, cz = z + f[1] * d, by = y + raise;
            boolean room = true;
            for (int o : off) for (int h = 0; h < size.height() && room; h++) room = probe.free(cx + s[0] * o, by + h, cz + s[1] * o);
            if (!room) continue;
            TravelGate gate = new TravelGate(world, new BlockPosition(cx, by, cz), facing, false, size.width(), size.height(), false);
            if (probe.floor(cx, by - 1, cz)) return gate;
            if (floating == null) floating = gate;
        }
        return floating;
    }

    /**
     * A gate that lies in the floor (1.29.0) for a player at feet block {@code x, y, z}: a square of {@code width}
     * full floor blocks 2 (then 1) blocks ahead with two free blocks above every one of them; a bigger square that
     * finds no room falls back to one block. Null = no such floor here (the caller opens an upright gate). Internal, not API. */
    public static TravelGate placeFloor(UUID world, int x, int y, int z, int facing, int width, Probe probe) {
        int[] f = forward(facing), s = side(facing);
        for (int w : width > 1 ? new int[]{Math.min(width, MAX_WIDTH), 1} : new int[]{1}) {
            int[] off = offsets(w);
            for (int d : new int[]{2, 1}) {
                // the square starts d blocks ahead and reaches away from the player
                int centre = d - off[0];
                int cx = x + f[0] * centre, cz = z + f[1] * centre;
                boolean room = true;
                for (int a : off) for (int b : off) {
                    int px = cx + s[0] * a + f[0] * b, pz = cz + s[1] * a + f[1] * b;
                    room &= probe.wall(px, y - 1, pz) && probe.free(px, y, pz) && probe.free(px, y + 1, pz);
                }
                for (int k = 1; k < d && room; k++) room = probe.free(x + f[0] * k, y, z + f[1] * k) && probe.free(x + f[0] * k, y + 1, z + f[1] * k);
                if (room) return new TravelGate(world, new BlockPosition(cx, y - 1, cz), facing, true, w, 1, true);
            }
        }
        return null;
    }

    /**
     * The random teleport's floor gate (1.35.0) for a player at feet block {@code x, y, z}: a square of {@code width}
     * floor blocks starting {@code distance} blocks ahead, nearer when there is no room or the player could not see it.
     * The ground may lie up to three blocks higher or lower than the player's feet. A bigger square that finds no room
     * falls back to one block. Null = no floor anywhere ahead. Internal, not API. */
    public static TravelGate placeFloorAhead(UUID world, int x, int y, int z, int facing, int width, int distance, Probe probe) {
        int[] f = forward(facing), s = side(facing);
        for (int w : width > 1 ? new int[]{Math.min(width, MAX_WIDTH), 1} : new int[]{1}) {
            int[] off = offsets(w);
            for (int d = Math.max(2, distance); d >= 2; d--) {
                int centre = d - off[0];
                int cx = x + f[0] * centre, cz = z + f[1] * centre;
                for (int dy : new int[]{0, 1, -1, 2, -2, 3, -3}) {
                    int gy = y + dy;
                    boolean room = true;
                    for (int a : off) for (int b : off) {
                        int px = cx + s[0] * a + f[0] * b, pz = cz + s[1] * a + f[1] * b;
                        room &= probe.wall(px, gy - 1, pz) && probe.free(px, gy, pz) && probe.free(px, gy + 1, pz);
                    }
                    if (room && seen(x, y, z, f, d, gy, probe)) return new TravelGate(world, new BlockPosition(cx, gy - 1, cz), facing, true, w, 1, true);
                }
            }
        }
        return null;
    }

    /** Whether the straight line from the player's eyes to just above the near edge of the square at feet height {@code gy} is clear. */
    private static boolean seen(int x, int y, int z, int[] f, int d, int gy, Probe probe) {
        double eye = y + 1.62, target = gy + .3;
        for (int k = 1; k < d; k++) {
            int ry = (int) Math.floor(eye + (target - eye) * k / d);
            if (!probe.free(x + f[0] * k, ry, z + f[1] * k)) return false;
        }
        return true;
    }

    /**
     * The gate at the other end (1.29.0), behind somebody who arrives at {@code x, y, z} looking along {@code yaw}:
     * its window faces the arrival, so turning round and walking in leads back. In the wall behind the arrival point
     * or free standing there; a size without room falls back to the door size. Null = no room (the way is one-way). Internal, not API. */
    public static TravelGate placeBehind(UUID world, double x, double y, double z, float yaw, Size size, Probe probe) {
        int q = facing(yaw), back = q + 2;
        int[] f = forward(q);
        int by = (int) Math.ceil(y - 0.01);
        int cx = (int) Math.floor(x - f[0]), cz = (int) Math.floor(z - f[1]);
        for (Size sz : size.equals(Size.DOOR) ? new Size[]{Size.DOOR} : new Size[]{size, Size.DOOR}) {
            int[] s = side(back), off = offsets(sz.width());
            boolean wall = true, free = true;
            for (int o : off) for (int h = 0; h < sz.height(); h++) {
                int px = cx + s[0] * o, pz = cz + s[1] * o;
                wall &= probe.wall(px, by + h, pz) && probe.free(px + f[0], by + h, pz + f[1]);
                free &= probe.free(px, by + h, pz);
            }
            if (wall || free) return new TravelGate(world, new BlockPosition(cx, by, cz), back, wall, sz.width(), sz.height(), false);
        }
        return null;
    }

    /** The blocks of the gate: the door's two, the cells of a bigger window, or the floor blocks of a floor gate. Internal, not API. */
    public List<BlockPosition> blocks() {
        int[] s = side(facing), f = forward(facing), off = offsets(width);
        List<BlockPosition> out = new ArrayList<>(width * Math.max(height, width));
        if (floor) { for (int a : off) for (int b : off) out.add(new BlockPosition(base.x() + s[0] * a + f[0] * b, base.y(), base.z() + s[1] * a + f[1] * b)); return out; }
        // the player's column first (the door of a door-look gate)
        for (int o : order(off)) for (int h = 0; h < height; h++) out.add(new BlockPosition(base.x() + s[0] * o, base.y() + h, base.z() + s[1] * o));
        return out;
    }

    private static int[] order(int[] off) {
        int[] out = new int[off.length];
        int n = 0;
        out[n++] = 0;
        for (int o : off) if (o != 0) out[n++] = o;
        return out;
    }

    /** Centre of the opening's lower edge (upright) or of the square at floor level (floor gate). */
    private Point3 foot() {
        int[] s = side(facing), off = offsets(width);
        double shift = (off[0] + off[width - 1]) / 2.0;
        if (floor) {
            int[] f = forward(facing);
            return new Point3(base.x() + .5 + (s[0] + f[0]) * shift, base.y() + 1, base.z() + .5 + (s[1] + f[1]) * shift);
        }
        return new Point3(base.x() + .5 + s[0] * shift, base.y(), base.z() + .5 + s[1] * shift);
    }

    /** The window into the destination: plane through the gate blocks' centres, +z towards the player. Internal, not API. */
    public ViewFrame entry() {
        return new ViewFrame(world, foot(), facing + 2, width / 2.0, floor ? 1 : height);
    }

    /** A floor gate's opening as Core's flat frame (the plane lies in the floor blocks, as a flat portal's). Internal, not API. */
    public HorizontalFrame horizontal() {
        Point3 c = foot();
        return new HorizontalFrame(world, new Point3(c.x(), base.y() + FlatPortals.PLANE, c.z()), width / 2.0, width / 2.0);
    }

    /** True when a player's feet position touches or enters the gate from the front (floor gate: stands on it). Internal, not API. */
    public boolean contains(double x, double y, double z) {
        Point3 c = foot();
        if (floor) return Math.abs(x - c.x()) < width / 2.0 && Math.abs(z - c.z()) < width / 2.0 && y > c.y() - .6 && y < c.y() + .6;
        Point3 local = entry().local(new Point3(x, y, z));
        return Math.abs(local.x()) < width / 2.0 && local.z() > -.5 && local.z() < REACH && local.y() >= -1 && local.y() < height;
    }

    /** Whether somebody with this eye position sees the opening: from the front, a floor gate from above. Internal, not API. */
    public boolean seenFrom(Point3 eye) {
        return floor ? eye.y() > base.y() + 1.05 : entry().local(eye).z() > .05;
    }

    /** Centre of the gate. Internal, not API. */
    public Point3 centre() {
        Point3 c = foot();
        return floor ? new Point3(c.x(), c.y() - .5, c.z()) : new Point3(c.x(), c.y() + height / 2.0, c.z());
    }

    /**
     * Where somebody who comes back through this gate stands (1.29.0): one block in front of the window, a floor
     * gate's guest beside the square on the player's side; they look away from the gate. Internal, not API. */
    public Point3 front() {
        int[] f = forward(facing);
        Point3 c = foot();
        double out = floor ? width / 2.0 + .8 : 1.0;
        return new Point3(c.x() - f[0] * out, c.y(), c.z() - f[1] * out);
    }

    /** View direction of somebody who comes out of this gate: away from it. Internal, not API. */
    public float frontYaw() { return yaw(facing + 2); }

    /**
     * The window's counterpart at a destination: a frame whose +z is the arrival view direction ({@code yaw}) and whose
     * plane lies just behind the arrival point, so the window shows what the player will see after walking in. Internal, not API. */
    public static ViewFrame exit(UUID world, double x, double y, double z, float yaw) { return exit(world, x, y, z, yaw, .5, HEIGHT); }

    /** Internal, not API. */
    public static ViewFrame exit(UUID world, double x, double y, double z, float yaw, double halfWidth, double height) {
        int q = facing(yaw);
        int[] f = forward(q);
        return new ViewFrame(world, new Point3(x - f[0] * .8, y, z - f[1] * .8), q, halfWidth, height);
    }

    /** What a floor gate shows below it: the arrival place from one block above, as a flat portal shows an upright one. Internal, not API. */
    public static HorizontalFrame exitBelow(UUID world, double x, double y, double z, double half) {
        return new HorizontalFrame(world, new Point3(x, Math.floor(y) + FlatPortals.PLANE, z), half, half);
    }

    /** Points on the outline of the gate's front face (floor gate: of the square) for particles. Internal, not API. */
    public List<Point3> edges(int perEdge) { return edges(perEdge, 1); }

    /** The first {@code part} (0..1) of the outline, drawn round from the lower left: a gate that is still forming. Internal, not API. */
    public List<Point3> edges(int perEdge, double part) {
        List<Point3> all = new ArrayList<>(4 * perEdge);
        if (floor) {
            Point3 c = foot();
            double h = width / 2.0, y = c.y() + .05;
            double[][] k = {{-h, -h}, {h, -h}, {h, h}, {-h, h}};
            for (int e = 0; e < 4; e++) for (int i = 0; i < perEdge; i++) {
                double t = perEdge == 1 ? .5 : i / (double) (perEdge - 1);
                double[] a = k[e], b = k[(e + 1) % 4];
                all.add(new Point3(c.x() + a[0] + (b[0] - a[0]) * t, y, c.z() + a[1] + (b[1] - a[1]) * t));
            }
        } else {
            ViewFrame frame = entry();
            double front = inWall ? .52 : 0, h = width / 2.0;
            double[][] c = {{-h, 0}, {h, 0}, {h, height}, {-h, height}};
            for (int e = 0; e < 4; e++) for (int i = 0; i < perEdge; i++) {
                double t = perEdge == 1 ? .5 : i / (double) (perEdge - 1);
                double[] a = c[e], b = c[(e + 1) % 4];
                all.add(frame.global(new Point3(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, front)));
            }
        }
        int keep = (int) Math.ceil(all.size() * Math.clamp(part, 0, 1));
        return keep >= all.size() ? all : new ArrayList<>(all.subList(0, Math.max(1, keep)));
    }
}
