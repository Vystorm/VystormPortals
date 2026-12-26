package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.portal.internal.PreciseArrival;
import at.esoren.vystormportals.travel.internal.GateRules;
import at.esoren.vystormportals.travel.storage.SpawnPoints;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.visual.BlockPosition;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 1.28.0: spawn, first-join spawn, homes and warps arrive exactly; the first-join spawn resolution table. */
class PreciseSpawnTest {
    @TempDir Path dir;
    private static final UUID WORLD = UUID.randomUUID(), OTHER = UUID.randomUUID();
    private final Map<BlockPosition, PreciseArrival.Cell> blocks = new HashMap<>();

    /** Stone below y 64 everywhere, air above, plus what the test puts. */
    private PreciseArrival.Probe world() {
        return (x, y, z) -> blocks.getOrDefault(new BlockPosition(x, y, z), y < 64 ? PreciseArrival.Cell.FULL : PreciseArrival.Cell.AIR);
    }
    private void put(int x, int y, int z, double top) { blocks.put(new BlockPosition(x, y, z), new PreciseArrival.Cell(true, false, false, false, top)); }

    @Test void givenPointsOnPartialBlocksAndEdges_whenChecked_thenSafeAtTheExactSpot() {
        assertTrue(PreciseArrival.safe(10.37, 64, -3.81, 1.8, world()), "on the ground, off-centre");
        put(0, 64, 0, .0625);   // carpet: the 1.27.0 check refused this (the feet block is not passable)
        assertEquals(64.0625, PreciseArrival.settle(.5, 64.0625, .5, 1.8, world()));
        put(1, 64, 0, .5);      // bottom slab
        assertEquals(64.5, PreciseArrival.settle(1.5, 64.5, .5, 1.8, world()));
        put(2, 64, 0, .9375);   // farmland / path
        assertTrue(PreciseArrival.safe(2.5, 64.9375, .5, 1.8, world()));
        put(3, 64, 0, 1.5);     // fence: stand on top of it
        assertTrue(PreciseArrival.safe(3.5, 65.5, .5, 1.8, world()));
        // half the body over a drop (cliff edge), as vanilla allows
        for (int y = 50; y < 64; y++) blocks.put(new BlockPosition(-1, y, 5), PreciseArrival.Cell.AIR);
        assertTrue(PreciseArrival.safe(.1, 64, 5.5, 1.8, world()));
        assertTrue(PreciseArrival.safe(.5, 64.4, .5 + 20, 1.8, world()), "saved while hopping: a small drop is fine");
    }

    @Test void givenBlockedOrHazardousPoint_whenSettled_thenMovedUpOnlyWhenNeededOrRefused() {
        put(7, 64, 7, 1);       // somebody built a block on the saved spot
        assertEquals(65, PreciseArrival.settle(7.5, 64, 7.5, 1.8, world()), "one block up, the caller says so");
        blocks.put(new BlockPosition(8, 63, 8), new PreciseArrival.Cell(true, false, false, true, 1));   // magma below
        assertTrue(Double.isNaN(PreciseArrival.settle(8.5, 64, 8.5, 1.8, world())), "a hazard floor is never moved over");
        blocks.put(new BlockPosition(9, 64, 9), new PreciseArrival.Cell(true, true, false, false, -1));  // water at the feet
        assertTrue(Double.isNaN(PreciseArrival.settle(9.5, 64, 9.5, 1.8, world())));
        blocks.put(new BlockPosition(4, 64, 4), PreciseArrival.Cell.UNLOADED);
        assertFalse(PreciseArrival.safe(4.5, 64, 4.5, 1.8, world()), "not loaded");
        for (int y = 40; y < 64; y++) blocks.put(new BlockPosition(12, y, 12), PreciseArrival.Cell.AIR);
        assertFalse(PreciseArrival.safe(12.5, 64, 12.5, 1.8, world()), "nothing carries the feet: no fall");
    }

    private static TravelPoints.Point at(UUID world, double x) { return new TravelPoints.Point(world, x, 70.25, -4.75, 33.5f, -12.25f); }

    @Test void givenTheFirstJoinTable_thenEveryCaseLeadsToTheRightPoint() {
        TravelPoints.Point spawn = at(WORLD, 1), first = at(WORLD, 2);
        // spawnOn, onFirstJoin, onJoin, firstJoin, first set
        assertNull(GateRules.joinTarget(false, true, true, true, Optional.of(first), () -> spawn), "part off");
        assertEquals(first, GateRules.joinTarget(true, true, false, true, Optional.of(first), () -> spawn));
        assertEquals(spawn, GateRules.joinTarget(true, true, false, true, Optional.empty(), () -> spawn), "no first spawn: the spawn");
        assertNull(GateRules.joinTarget(true, true, false, false, Optional.of(first), () -> spawn), "a returning player with only on-first-join");
        assertEquals(spawn, GateRules.joinTarget(true, false, true, true, Optional.of(first), () -> spawn), "on-join only: also new players to the spawn");
        assertEquals(spawn, GateRules.joinTarget(true, true, true, false, Optional.of(first), () -> spawn), "returning player with on-join");
        assertEquals(first, GateRules.joinTarget(true, true, true, true, Optional.of(first), () -> spawn), "both on: first join wins");
        assertNull(GateRules.joinTarget(true, false, false, true, Optional.of(first), () -> spawn), "shipped: both off");
    }

    @Test void givenSpawnAndFirstSpawnInBothScopes_whenSavedAndLoaded_thenExactAndSeparate() throws Exception {
        Path file = dir.resolve("spawn.yml");
        SpawnPoints points = new SpawnPoints(file, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        points.set(SpawnPoints.Kind.SPAWN, SpawnPoints.Scope.SERVER, at(WORLD, 1.125));
        points.set(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.SERVER, at(WORLD, 2.375));
        points.set(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.WORLD, at(OTHER, 3.5));
        SpawnPoints loaded = new SpawnPoints(file, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        assertEquals(at(WORLD, 1.125), loaded.resolve(SpawnPoints.Scope.SERVER, WORLD).orElseThrow(), "position and view exactly as stored");
        assertEquals(at(WORLD, 2.375), loaded.resolve(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.SERVER, OTHER).orElseThrow());
        assertEquals(at(OTHER, 3.5), loaded.resolve(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.WORLD, OTHER).orElseThrow());
        assertTrue(loaded.resolve(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.WORLD, WORLD).isEmpty(), "per world: no first spawn in this world");
        assertTrue(loaded.resolve(SpawnPoints.Scope.WORLD, WORLD).isEmpty());
        assertTrue(loaded.clear(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.SERVER, WORLD));
        assertFalse(loaded.clear(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.SERVER, WORLD));
        assertTrue(new SpawnPoints(file, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT)
                .resolve(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.SERVER, WORLD).isEmpty(), "clearing is saved");
    }

    @Test void givenAnOldPointWithoutView_whenRead_thenTheViewIsKeptAsNaN() throws Exception {
        Path file = dir.resolve("travel.yml");
        java.nio.file.Files.writeString(file, "warps:\n  market:\n    world: " + WORLD + "\n    x: 1.5\n    y: 64.0\n    z: 2.5\n");
        TravelPoints points = new TravelPoints(file, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        TravelPoints.Point p = points.warps().get("market");
        assertTrue(Float.isNaN(p.yaw()) && Float.isNaN(p.pitch()), "missing view: keep the player's own direction");
        assertEquals(1.5, p.x());
    }
}
