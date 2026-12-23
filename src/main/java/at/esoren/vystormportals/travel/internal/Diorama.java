package at.esoren.vystormportals.travel.internal;

import java.util.ArrayList;
import java.util.List;

/**
 * The random teleport's preview (1.35.0): the surface around the landing spot as a small model inside the floor gate,
 * with a frame on its edges and a marker on the landing spot. Positions are in blocks from the gate's north-west
 * corner at floor height, along the world's axes (north stays north). Any thread. Internal, not API.
 */
public final class Diorama {
    /** Width of the frame bars along the edges of the hole. Internal, not API. */
    public static final double RIM = .15;
    /** Height of the lowest column. Internal, not API. */
    public static final double BASE = .05;
    /** Height of the frame bars. */
    static final double FRAME_HEIGHT = .2;
    /** Heights differences beyond this many blocks look the same. */
    static final int STEPS = 6;

    /** The top block of one column of the destination, {@code dy} blocks above the landing floor. Internal, not API. */
    public record Column(int dx, int dz, int dy, String block) {}

    /** One block display: its corner, its size and its block. Internal, not API. */
    public record Piece(double x, double y, double z, double sx, double sy, double sz, String block) {}

    /** Reads the block at a position, null for air. Internal, not API. */
    @FunctionalInterface
    public interface TopProbe { String at(int x, int y, int z); }

    private Diorama() {}

    /**
     * The top blocks of the {@code area} x {@code area} columns (rounded up to an odd number) around the landing spot
     * with feet at {@code x, y, z}, looked for from 6 blocks above down to 7 below the feet; empty columns are left out.
     * Internal, not API. */
    public static List<Column> sample(int area, int x, int y, int z, TopProbe probe) {
        int h = (area | 1) / 2;
        List<Column> out = new ArrayList<>();
        for (int dz = -h; dz <= h; dz++) for (int dx = -h; dx <= h; dx++) {
            for (int ty = y + 6; ty >= y - 7; ty--) {
                String block = probe.at(x + dx, ty, z + dz);
                if (block == null) continue;
                out.add(new Column(dx, dz, ty - (y - 1), block));
                break;
            }
        }
        return out;
    }

    /** The model's columns inside a hole {@code width} blocks wide; heights grow with {@code relief} (blocks). Internal, not API. */
    public static List<Piece> layout(List<Column> columns, int area, double width, double relief) {
        int h = (area | 1) / 2;
        double s = (width - 2 * RIM) / (2 * h + 1);
        List<Piece> out = new ArrayList<>(columns.size());
        for (Column c : columns) {
            double dy = Math.clamp(c.dy(), -STEPS, STEPS);
            double height = BASE + (dy + STEPS) / (2.0 * STEPS) * relief;
            out.add(new Piece(RIM + (c.dx() + h) * s, .01, RIM + (c.dz() + h) * s, s, height, s, c.block()));
        }
        return out;
    }

    /** The four bars of the frame along the edges of the hole. Internal, not API. */
    public static List<Piece> frame(double width, String block) {
        double in = width - 2 * RIM;
        return List.of(new Piece(0, 0, 0, width, FRAME_HEIGHT, RIM, block),
                new Piece(0, 0, width - RIM, width, FRAME_HEIGHT, RIM, block),
                new Piece(0, 0, RIM, RIM, FRAME_HEIGHT, in, block),
                new Piece(width - RIM, 0, RIM, RIM, FRAME_HEIGHT, in, block));
    }

    /** A thin post on the landing spot (the middle of the model), standing out above the relief. Internal, not API. */
    public static Piece marker(double width, double relief, String block) {
        double t = .08;
        return new Piece(width / 2 - t / 2, .01, width / 2 - t / 2, t, BASE + relief + .45, t, block);
    }
}
