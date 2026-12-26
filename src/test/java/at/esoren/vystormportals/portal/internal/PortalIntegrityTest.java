package at.esoren.vystormportals.portal.internal;

import at.esoren.vystormportals.portal.storage.UnlitPortals;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** T-325: flat and door portals go out like a vanilla Nether portal when their frame breaks, and stay out. */
class PortalIntegrityTest {
    private static final UUID WORLD = UUID.randomUUID();
    private final FlatPortals.Hole hole = new FlatPortals.Hole(0, 64, 0, 3, 2);

    private static FlatPortals.Probe world(Set<BlockPosition> open) {
        return new FlatPortals.Probe() {
            @Override public boolean open(int x, int y, int z) { return open.contains(new BlockPosition(x, y, z)); }
            @Override public boolean solid(int x, int y, int z) { return !open(x, y, z); }
        };
    }

    @Test void givenClosedFrameAndOpenHole_thenIntact() {
        assertEquals(PortalIntegrity.State.INTACT, PortalIntegrity.flat(hole, world(new HashSet<>(hole.cells())), (x, z) -> true));
    }

    @Test void givenOneFrameBlockGone_thenBroken() {
        Set<BlockPosition> open = new HashSet<>(hole.cells());
        open.add(hole.sides().get(3));   // broken by hand, explosion, piston or fire: all leave the side open
        assertEquals(PortalIntegrity.State.BROKEN, PortalIntegrity.flat(hole, world(open), (x, z) -> true));
    }

    @Test void givenOneCellFilled_thenBroken() {
        Set<BlockPosition> open = new HashSet<>(hole.cells());
        open.remove(new BlockPosition(1, 64, 1));
        assertEquals(PortalIntegrity.State.BROKEN, PortalIntegrity.flat(hole, world(open), (x, z) -> true));
    }

    @Test void givenAnUnloadedChunkUnderTheFrame_thenUnknownNeverBroken() {
        // An unloaded chunk reads as "not solid"; that must never put a portal out.
        assertEquals(PortalIntegrity.State.UNKNOWN, PortalIntegrity.flat(hole, world(Set.of()), (x, z) -> x != -1));
    }

    @Test void givenExplosion_whenItReachesTheOpening_thenTheHoleIsInTheBlast() {
        // TNT (radius 4) beside the frame: obsidian survives, the portal does not (vanilla portal blocks resist nothing).
        assertTrue(PortalIntegrity.inBlast(hole, 4.5, 64.5, 1.0, 4));
        assertFalse(PortalIntegrity.inBlast(hole, 9.5, 64.5, 1.0, 4), "too far away");
        assertTrue(PortalIntegrity.inBlast(hole, 1.5, 61.5, 1.0, 4), "from below as well");
    }

    @Test void givenDoorPortal_whenTheDoorIsBroken_thenBrokenAndClosedDoorIsIntact() {
        Map<BlockPosition, DoorPortals.Door> doors = new HashMap<>();
        DoorPortals.Door door = new DoorPortals.Door(5, 64, 5, 0, false, false);
        doors.put(new BlockPosition(5, 64, 5), door); doors.put(new BlockPosition(5, 65, 5), door);
        DoorPortals.Probe probe = (x, y, z) -> doors.get(new BlockPosition(x, y, z));
        ViewFrame frame = DoorPortals.frame(WORLD, 5, 64, 5, probe);
        assertEquals(PortalIntegrity.State.INTACT, PortalIntegrity.door(frame, probe, (x, z) -> true), "a closed door is a door, not a broken portal");
        assertEquals(PortalIntegrity.State.UNKNOWN, PortalIntegrity.door(frame, (x, y, z) -> null, (x, z) -> false));
        doors.clear();
        assertEquals(PortalIntegrity.State.BROKEN, PortalIntegrity.door(frame, probe, (x, z) -> true));
    }

    @Test void givenOutPortals_whenSavedAndReadAgain_thenStillOutAndDeletedOnesForgotten(@TempDir Path dir) throws Exception {
        UnlitPortals unlit = new UnlitPortals(dir.resolve("unlit.yml"), AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        assertFalse(unlit.out("flat-1"));
        assertTrue(unlit.put("flat-1", true));
        assertFalse(unlit.put("flat-1", true), "second report changes nothing");
        unlit.put("door-1", true);
        UnlitPortals again = new UnlitPortals(dir.resolve("unlit.yml"), AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        assertTrue(again.out("flat-1"));
        assertTrue(again.out("door-1"));
        again.retain(Set.of("door-1"));
        assertFalse(new UnlitPortals(dir.resolve("unlit.yml"), AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT).out("flat-1"));
        assertTrue(again.put("door-1", false), "relit");
        assertFalse(new UnlitPortals(dir.resolve("unlit.yml"), AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT).out("door-1"));
    }
}
