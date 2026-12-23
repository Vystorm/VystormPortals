package at.esoren.vystormportals.travel.internal;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The scaled model of the destination surface inside the random teleport's floor gate (1.35.0). Any thread. */
class DioramaTest {
    private static List<Diorama.Column> flat(int area, int dy) {
        List<Diorama.Column> out = new ArrayList<>();
        int h = area / 2;
        for (int dx = -h; dx <= h; dx++) for (int dz = -h; dz <= h; dz++) out.add(new Diorama.Column(dx, dz, dy, "minecraft:grass_block"));
        return out;
    }

    @Test void givenNineByNineColumns_whenLayingOutInThreeBlockHole_thenOnePieceEachInsideTheFrame() {
        List<Diorama.Piece> pieces = Diorama.layout(flat(9, 0), 9, 3, .5);
        assertEquals(81, pieces.size());
        for (Diorama.Piece p : pieces) {
            assertTrue(p.x() >= Diorama.RIM - 1e-9 && p.x() + p.sx() <= 3 - Diorama.RIM + 1e-9, "x " + p.x());
            assertTrue(p.z() >= Diorama.RIM - 1e-9 && p.z() + p.sz() <= 3 - Diorama.RIM + 1e-9, "z " + p.z());
            assertEquals((3 - 2 * Diorama.RIM) / 9, p.sx(), 1e-6);
        }
    }

    @Test void givenSteepColumns_whenLayingOut_thenReliefIsClampedToTheSetHeight() {
        double high = Diorama.layout(List.of(new Diorama.Column(0, 0, 50, "minecraft:stone")), 3, 3, .5).getFirst().sy();
        double six = Diorama.layout(List.of(new Diorama.Column(0, 0, 6, "minecraft:stone")), 3, 3, .5).getFirst().sy();
        double low = Diorama.layout(List.of(new Diorama.Column(0, 0, -50, "minecraft:stone")), 3, 3, .5).getFirst().sy();
        assertEquals(six, high, 1e-9);
        assertTrue(high <= Diorama.BASE + .5 + 1e-9);
        assertEquals(Diorama.BASE, low, 1e-9);
    }

    @Test void givenHigherNeighbour_whenLayingOut_thenItStandsTaller() {
        List<Diorama.Piece> p = Diorama.layout(List.of(new Diorama.Column(-1, 0, 0, "a"), new Diorama.Column(1, 0, 3, "b")), 3, 3, .5);
        assertTrue(p.get(1).sy() > p.get(0).sy());
        assertTrue(p.get(1).x() > p.get(0).x());
    }

    @Test void givenHole_whenBuildingFrame_thenFourBarsAlongTheEdges() {
        List<Diorama.Piece> frame = Diorama.frame(3, "minecraft:polished_blackstone");
        assertEquals(4, frame.size());
        double area = frame.stream().mapToDouble(p -> p.sx() * p.sz()).sum();
        assertEquals(3 * 3 - Math.pow(3 - 2 * Diorama.RIM, 2), area, 1e-9);
    }

    @Test void givenColumnsWithAir_whenSampling_thenTopBlockAndHeightRelativeToTheLandingFloor() {
        // landing feet at y 70 (floor block 69); a block of stone at 71 two columns east, nothing at all north-west
        Diorama.TopProbe probe = (x, y, z) -> {
            if (x == -1 && z == -1) return null;
            if (x == 2 && z == 0 && y <= 71) return "minecraft:stone";
            return y <= 69 ? "minecraft:grass_block" : null;
        };
        List<Diorama.Column> cols = Diorama.sample(5, 0, 70, 0, probe);
        assertEquals(24, cols.size());
        Diorama.Column centre = cols.stream().filter(c -> c.dx() == 0 && c.dz() == 0).findFirst().orElseThrow();
        assertEquals(0, centre.dy()); assertEquals("minecraft:grass_block", centre.block());
        Diorama.Column east = cols.stream().filter(c -> c.dx() == 2 && c.dz() == 0).findFirst().orElseThrow();
        assertEquals(2, east.dy()); assertEquals("minecraft:stone", east.block());
    }

    @Test void givenEvenArea_whenSampling_thenRoundedUpToOdd() {
        assertEquals(25, Diorama.sample(4, 0, 70, 0, (x, y, z) -> y <= 69 ? "s" : null).size());
    }
}
