package at.esoren.vystormportals.travel.internal;

import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Ring picks and surface search of the random teleport without a server. Any thread. */
class RandomSpotsTest {
    @Test void givenRing_whenPickingManySpots_thenEveryDistanceLiesBetweenMinAndMax() {
        Random rng = new Random(7);
        for (int i = 0; i < 5000; i++) {
            double[] p = RandomSpots.pick(100, -50, 300, 1000, rng);
            double d = Math.hypot(p[0] - 100, p[1] + 50);
            assertTrue(d >= 300 - 1e-9 && d <= 1000 + 1e-9, "distance " + d);
        }
    }

    @Test void givenRing_whenPickingManySpots_thenAreaIsCoveredEvenly() {
        // uniform over the area: half of the spots lie beyond the radius that halves the ring's area
        Random rng = new Random(11);
        double half = Math.sqrt((1000.0 * 1000 + 300.0 * 300) / 2);
        int outer = 0, n = 20000;
        for (int i = 0; i < n; i++) { double[] p = RandomSpots.pick(0, 0, 300, 1000, rng); if (Math.hypot(p[0], p[1]) > half) outer++; }
        assertEquals(0.5, outer / (double) n, 0.02);
    }

    @Test void givenMinAboveMax_whenPicking_thenValuesAreSwapped() {
        double[] p = RandomSpots.pick(0, 0, 500, 100, new Random(1));
        double d = Math.hypot(p[0], p[1]);
        assertTrue(d >= 100 && d <= 500);
    }

    /** A column: solid up to {@code ground}, then {@code liquid} blocks of water, then air; optional roof from {@code roof}. */
    private static RandomSpots.ColumnProbe column(int ground, int liquid, int roof) {
        return (x, y, z) -> {
            if (roof != Integer.MAX_VALUE && y >= roof) return RandomSpots.Kind.SOLID;
            if (y <= ground) return RandomSpots.Kind.SOLID;
            if (y <= ground + liquid) return RandomSpots.Kind.LIQUID;
            return RandomSpots.Kind.AIR;
        };
    }

    @Test void givenGrassAt64_whenSearchingSurface_thenFeetAt65() {
        assertEquals(65, RandomSpots.surface(0, 0, -64, 320, false, column(64, 0, Integer.MAX_VALUE)));
    }

    @Test void givenOcean_whenSearchingSurface_thenNone() {
        assertEquals(RandomSpots.NONE, RandomSpots.surface(0, 0, -64, 320, false, column(40, 22, Integer.MAX_VALUE)));
    }

    @Test void givenNetherRoof_whenSearchingWithCeiling_thenCaveFloorBelowTheRoof() {
        // bedrock roof from 127 up, cave floor at 70
        assertEquals(71, RandomSpots.surface(0, 0, 0, 256, true, column(70, 0, 127)));
    }

    @Test void givenNetherWithoutCave_whenSearchingWithCeiling_thenNone() {
        assertEquals(RandomSpots.NONE, RandomSpots.surface(0, 0, 0, 256, true, (x, y, z) -> RandomSpots.Kind.SOLID));
    }

    @Test void givenVoid_whenSearchingSurface_thenNone() {
        assertEquals(RandomSpots.NONE, RandomSpots.surface(0, 0, 0, 256, false, (x, y, z) -> RandomSpots.Kind.AIR));
    }

    @Test void givenLowCave_whenSearchingWithCeiling_thenNeedsTwoFreeBlocks() {
        // floor 70, one free block, solid at 72..80, floor 90 with open space to the roof at 127
        RandomSpots.ColumnProbe probe = (x, y, z) -> y >= 127 || y <= 70 || (y >= 72 && y <= 90) ? RandomSpots.Kind.SOLID : RandomSpots.Kind.AIR;
        assertEquals(91, RandomSpots.surface(0, 0, 0, 256, true, probe));
    }
}
