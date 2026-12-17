package at.esoren.vystormportals.portal.internal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 1.28.0 door portals: the opening of a single and a double door, and when it works. */
class DoorPortalsTest {
    private static final UUID WORLD = UUID.randomUUID();
    private final Map<BlockPosition, DoorPortals.Door> doors = new HashMap<>();

    private void door(int x, int y, int z, int facing, boolean right, boolean open) {
        var d = new DoorPortals.Door(x, y, z, facing, right, open);
        doors.put(new BlockPosition(x, y, z), d);
        doors.put(new BlockPosition(x, y + 1, z), d);
    }

    private DoorPortals.Probe probe() { return (x, y, z) -> doors.get(new BlockPosition(x, y, z)); }

    @Test void givenSingleDoor_whenLookedAtEitherHalf_thenOneWideTwoHighThroughItsCells() {
        door(3, 64, 7, 2, false, false);
        ViewFrame lower = DoorPortals.frame(WORLD, 3, 64, 7, probe()), upper = DoorPortals.frame(WORLD, 3, 65, 7, probe());
        assertEquals(lower, upper);
        assertEquals(new Point3(3.5, 64, 7.5), lower.origin());
        assertEquals(.5, lower.halfWidth());
        assertEquals(2, lower.height());
        assertEquals(2, lower.quarterTurns());
        assertEquals(List.of(new BlockPosition(3, 64, 7), new BlockPosition(3, 65, 7)), DoorPortals.cells(lower));
        assertNull(DoorPortals.frame(WORLD, 9, 64, 9, probe()), "no door");
    }

    @Test void givenDoubleDoor_thenTwoWideBetweenBothDoors() {
        door(0, 64, 0, 0, false, false);   // facing south: right is west (-x)
        door(-1, 64, 0, 0, true, false);
        ViewFrame frame = DoorPortals.frame(WORLD, 0, 64, 0, probe());
        assertEquals(1, frame.halfWidth());
        assertEquals(new Point3(0, 64, .5), frame.origin());
        assertEquals(4, DoorPortals.cells(frame).size());
        door(5, 64, 0, 0, false, false);
        door(4, 64, 0, 0, false, false);   // same hinge: two single doors, not a double door
        assertEquals(.5, DoorPortals.frame(WORLD, 5, 64, 0, probe()).halfWidth());
    }

    @Test void givenDoorPortal_thenItWorksOnlyWhileTheDoorIsThereAndOpen() {
        door(0, 64, 0, 1, false, false);
        ViewFrame frame = DoorPortals.frame(WORLD, 0, 64, 0, probe());
        assertFalse(DoorPortals.open(frame, probe()), "closed: just a door");
        door(0, 64, 0, 1, false, true);
        assertTrue(DoorPortals.open(frame, probe()));
        door(0, 64, 0, 3, false, true);
        assertTrue(DoorPortals.open(frame, probe()), "the same door hung the other way round still lies in the plane");
        door(0, 64, 0, 0, false, true);
        assertFalse(DoorPortals.open(frame, probe()), "turned across the plane");
        doors.clear();
        assertFalse(DoorPortals.open(frame, probe()), "broken");
    }
}
