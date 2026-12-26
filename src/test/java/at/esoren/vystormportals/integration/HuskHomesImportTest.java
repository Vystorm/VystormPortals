package at.esoren.vystormportals.integration;

import at.esoren.vystormportals.travel.storage.TravelPoints;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HuskHomesImportTest {
    private static final UUID WORLD = UUID.randomUUID(), OWNER = UUID.randomUUID();

    private static HuskHomesImport.Row row(UUID owner, String name, String world) {
        return new HuskHomesImport.Row(owner, name, world, null, 1.5, 64, -2.5, 90f, 10f);
    }

    @Test void givenHuskHomesNamesWhenKeyedThenTheyFitTravelNames() {
        assertEquals("my_base", HuskHomesImport.key("My Base"));
        assertEquals("home", HuskHomesImport.key(""));
        assertEquals(32, HuskHomesImport.key("x".repeat(40)).length());
        assertTrue(TravelPoints.validName(HuskHomesImport.key("Ünïcode!Home")));
    }

    @Test void distinctNamesSurviveNormalizationAndRetries(@TempDir Path dir) throws Exception {
        var points = new TravelPoints(dir.resolve("travel.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        var rows = List.of(row(null,"A B","world"),row(null,"A_B","world"),row(null,"Mine","absent"));
        var report = new java.util.ArrayList<String>();
        for (int i = 0; i < 2; i++) HuskHomesImport.apply(rows,points,(uuid,name) -> name.equals("world") ? WORLD : null,report::add);
        assertEquals(List.of("a_b","a_b-2"),List.copyOf(points.warps().keySet()));
        assertTrue(report.stream().anyMatch(line -> line.contains("Mine") && line.contains("absent") && line.contains("retry")));
    }

    @Test void failedTravelWritesKeepThePreviousHomeAndWarp(@TempDir Path dir) throws Exception {
        var parent = dir.resolve("data");
        var points = new TravelPoints(parent.resolve("travel.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        var p = new TravelPoints.Point(WORLD,0,64,0,0,0);
        points.setHome(OWNER,"base",p);
        points.setWarp("market",p);
        java.nio.file.Files.move(parent,dir.resolve("backup"));
        java.nio.file.Files.writeString(parent,"blocked");
        assertThrows(java.io.IOException.class,() -> points.deleteHome(OWNER,"base"));
        assertThrows(java.io.IOException.class,() -> points.deleteWarp("market"));
        assertThrows(java.io.IOException.class,() -> points.setWarp("new",p));
        assertEquals(p,points.homes(OWNER).get("base"));
        assertEquals(java.util.Map.of("market",p),points.warps());
    }

    @Test void givenRowsWhenAppliedThenMissingOnesAreAddedAndExistingKept(@TempDir Path dir) throws Exception {
        TravelPoints points = new TravelPoints(dir.resolve("travel.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        points.setHome(OWNER, "base", new TravelPoints.Point(WORLD, 0, 70, 0, 0, 0));
        var outcome = HuskHomesImport.apply(List.of(row(OWNER, "Base", "world"), row(OWNER, "Farm", "world"),
                row(null, "Spawn", "world"), row(null, "spawn", "world"), row(OWNER, "Mine", "gone")), points,
                (uuid, name) -> "world".equals(name) ? WORLD : null);
        assertEquals(new HuskHomesImport.Outcome(1, 1, 2, 1), outcome);
        assertEquals(70, points.homes(OWNER).get("base").y());
        assertEquals(64, points.homes(OWNER).get("farm").y());
        TravelPoints reloaded = new TravelPoints(dir.resolve("travel.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        assertEquals(List.of("base", "farm"), List.copyOf(reloaded.homes(OWNER).keySet()));
        assertEquals(List.of("spawn"), List.copyOf(reloaded.warps().keySet()));
    }
}
