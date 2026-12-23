package at.esoren.vystormportals.travel.internal;

import Vystorm.vystorm_core.visual.BlockPosition;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** The random teleport's floor gate about ten blocks ahead (1.35.0). Any thread. */
class FloorGateAheadTest {
    private static int minZ(TravelGate gate) { return gate.blocks().stream().mapToInt(BlockPosition::z).min().orElseThrow(); }

    @Test void givenFlatGround_whenPlacingAhead_thenThreeByThreeSquareStartsTenBlocksAhead() {
        TravelGate gate = TravelGate.placeFloorAhead(TravelGateTest.W, 0, 64, 0, 0, 3, 10, new TravelGateTest.World(Set.of()));
        assertNotNull(gate);
        assertTrue(gate.floor());
        assertEquals(9, gate.blocks().size());
        assertEquals(10, minZ(gate));
        assertTrue(gate.blocks().stream().allMatch(b -> b.y() == 63 && Math.abs(b.x()) <= 1));
    }

    @Test void givenWallSixBlocksAhead_whenPlacingAhead_thenGateFormsInFrontOfTheWall() {
        TravelGate gate = TravelGate.placeFloorAhead(TravelGateTest.W, 0, 64, 0, 0, 3, 10, new TravelGateTest.World(TravelGateTest.wallAt(6, -5, 5)));
        assertNotNull(gate);
        assertEquals(3, minZ(gate));
    }

    @Test void givenGroundTwoBlocksHigherAhead_whenPlacingAhead_thenGateLiesOnTheHigherGround() {
        Set<BlockPosition> hill = new HashSet<>();
        for (int x = -6; x <= 6; x++) for (int z = 8; z <= 20; z++) { hill.add(new BlockPosition(x, 64, z)); hill.add(new BlockPosition(x, 65, z)); }
        TravelGate gate = TravelGate.placeFloorAhead(TravelGateTest.W, 0, 64, 0, 0, 3, 10, new TravelGateTest.World(hill));
        assertNotNull(gate);
        assertEquals(10, minZ(gate));
        assertTrue(gate.blocks().stream().allMatch(b -> b.y() == 65));
    }

    @Test void givenNoFloorAnywhere_whenPlacingAhead_thenNull() {
        TravelGate.Probe air = new TravelGate.Probe() {
            public boolean wall(int x, int y, int z) { return false; }
            public boolean free(int x, int y, int z) { return true; }
            public boolean floor(int x, int y, int z) { return false; }
        };
        assertNull(TravelGate.placeFloorAhead(TravelGateTest.W, 0, 64, 0, 0, 3, 10, air));
    }

    @Test void givenFacingEast_whenPlacingAhead_thenSquareLiesAlongPositiveX() {
        TravelGate gate = TravelGate.placeFloorAhead(TravelGateTest.W, 0, 64, 0, 3, 1, 10, new TravelGateTest.World(Set.of()));
        assertNotNull(gate);
        assertEquals(java.util.List.of(new BlockPosition(10, 63, 0)), gate.blocks());
    }
}
