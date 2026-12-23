package at.esoren.vystormportals.travel.internal;

import java.util.random.RandomGenerator;

/**
 * Random teleport (1.35.0) without a server: picking a spot in a distance ring and finding where somebody can stand in
 * its block column. Any thread. Internal, not API.
 */
public final class RandomSpots {
    /** No place to stand in this column. Internal, not API. */
    public static final int NONE = Integer.MIN_VALUE;

    /** What one block of a column is, as far as standing goes. Internal, not API. */
    public enum Kind {
        /** Passable and harmless: a player can stand in it. */
        AIR,
        /** Something to stand on. */
        SOLID,
        /** Water or lava. */
        LIQUID,
        /** Not to be landed on (leaves, fire, cactus, magma, powder snow ...). */
        UNSAFE
    }

    /** Reads one block of a column. Internal, not API. */
    @FunctionalInterface
    public interface ColumnProbe { Kind at(int x, int y, int z); }

    private RandomSpots() {}

    /**
     * A spot between {@code min} and {@code max} blocks from the centre, evenly spread over the ring's area (not
     * crowded near the inner edge). Swapped values are put right; negative values count as 0. Internal, not API. */
    public static double[] pick(double cx, double cz, double min, double max, RandomGenerator rng) {
        double lo = Math.max(0, Math.min(min, max)), hi = Math.max(0, Math.max(min, max));
        double r = Math.sqrt(lo * lo + rng.nextDouble() * (hi * hi - lo * lo));
        double angle = rng.nextDouble() * Math.PI * 2;
        return new double[]{cx + Math.cos(angle) * r, cz + Math.sin(angle) * r};
    }

    /**
     * The feet height of the place to stand in column {@code x, z}, or {@link #NONE}. Without a ceiling: the top
     * block must be solid ground (water, lava and unsafe blocks on top count as no place). With a ceiling (Nether):
     * the highest spot below the roof with solid ground and two free blocks above. Internal, not API. */
    public static int surface(int x, int z, int minY, int maxY, boolean ceiling, ColumnProbe probe) {
        if (!ceiling) {
            for (int y = maxY - 1; y >= minY; y--) {
                Kind k = probe.at(x, y, z);
                if (k == Kind.AIR) continue;
                return k == Kind.SOLID && y + 2 < maxY ? y + 1 : NONE;
            }
            return NONE;
        }
        boolean roof = false;
        for (int y = maxY - 2; y > minY; y--) {
            Kind here = probe.at(x, y, z);
            if (here != Kind.AIR) { roof = true; continue; }
            if (roof && probe.at(x, y + 1, z) == Kind.AIR && probe.at(x, y - 1, z) == Kind.SOLID) return y;
        }
        return NONE;
    }
}
