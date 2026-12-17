package at.esoren.vystormportals.portal.internal;

/**
 * Precise arrival at a stored point (1.28.0): spawn, first spawn, homes and warps put the player exactly on the saved
 * position and view. The place counts as unsafe only when the body would be inside a block, liquid, fire or powder
 * snow, the floor below the feet is a hazard (magma, campfire, cactus), nothing carries the feet within one block, or
 * the chunk is not loaded. Partial blocks under the feet (slabs, carpets, farmland, paths, snow layers, fences) are a
 * floor, not an obstacle, and the feet may stand at an edge as in vanilla. Only an unsafe point is moved, straight up
 * by whole blocks (at most three), and the caller says so. Pure and tested without a server. Internal, not API. */
public final class PreciseArrival {
    private PreciseArrival() {}

    /** Body half width of a player. */
    static final double HALF = .3;
    /** How far the feet may hang over the next floor below (a small step down, never fall damage). */
    static final double DROP = 1.0;
    static final int RAISE = 3;

    /** One block as the check sees it; {@code top}: top of its collision shape inside the cell (0..1.5), -1 = none. Internal, not API. */
    public record Cell(boolean loaded, boolean liquid, boolean hazardInside, boolean hazardFloor, double top) {
        /** Internal, not API. */
        public static final Cell AIR = new Cell(true, false, false, false, -1);
        /** Internal, not API. */
        public static final Cell FULL = new Cell(true, false, false, false, 1);
        /** Internal, not API. */
        public static final Cell UNLOADED = new Cell(false, false, false, false, -1);
    }

    /** Internal, not API. */
    public interface Probe { Cell at(int x, int y, int z); }

    /** Internal, not API. */
    public static boolean safe(double x, double y, double z, double height, Probe probe) {
        int minX = (int) Math.floor(x - HALF), maxX = (int) Math.floor(x + HALF - 1e-6);
        int minZ = (int) Math.floor(z - HALF), maxZ = (int) Math.floor(z + HALF - 1e-6);
        int feet = (int) Math.floor(y + 1e-6), head = (int) Math.floor(y + height - 1e-6);
        boolean carried = false;
        for (int cx = minX; cx <= maxX; cx++) for (int cz = minZ; cz <= maxZ; cz++) {
            for (int cy = feet; cy <= head; cy++) {
                Cell c = probe.at(cx, cy, cz);
                if (!c.loaded() || c.liquid() || c.hazardInside()) return false;
                if (c.top() >= 0 && cy + c.top() > y + 1e-3) return false;   // the body would be inside it
            }
            // the highest collision top at or below the feet in this column, from the feet cell down two cells
            for (int cy = feet; cy >= feet - 2; cy--) {
                Cell c = probe.at(cx, cy, cz);
                if (!c.loaded()) return false;
                if (c.liquid() || c.hazardInside()) return false;   // never a drop into water, lava, fire or powder snow
                if (c.top() < 0) continue;
                double top = cy + c.top();
                if (top > y + 1e-3) continue;   // a fence post of the cell below that reaches into the body was checked above
                if (y - top <= DROP) {
                    if (c.hazardFloor()) return false;   // also a small drop onto magma, a campfire or a cactus
                    carried = true;
                }
                break;
            }
        }
        return carried;
    }

    /** The exact point when safe; else the first safe point straight above it (whole blocks, up to three); else NaN. Internal, not API. */
    public static double settle(double x, double y, double z, double height, Probe probe) {
        if (safe(x, y, z, height, probe)) return y;
        for (int k = 1; k <= RAISE; k++) {
            double up = Math.floor(y) + k;
            if (safe(x, up, z, height, probe)) return up;
        }
        return Double.NaN;
    }
}
