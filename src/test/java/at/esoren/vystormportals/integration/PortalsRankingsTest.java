package at.esoren.vystormportals.integration;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.Portal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderRanking;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderTesting;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingSource;
import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The rankings portals:travels and portals:built (1.26.0, Core 0.67.0) and the store players.yml. */
class PortalsRankingsTest {
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el", "it", "pt_br", "ru", "zh_cn");
    private static final UUID ALEX = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID SAM = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID KIM = UUID.fromString("00000000-0000-0000-0000-00000000000c");
    @TempDir Path dir;
    private PlayerCounts counts;
    private Map<String, Portal> portals;
    private PlaceholderTesting placeholders;
    private Plugin plugin;

    private static Portal portal(String id, UUID owner, boolean open) {
        return new Portal(id, owner, new Vystorm.vystorm_core.visual.ViewFrame(UUID.randomUUID(), new Vystorm.vystorm_core.visual.Point3(0, 64, 0), 0, 1, 2), null, open, 0);
    }

    @BeforeEach void fixture() throws Exception {
        counts = new PlayerCounts(dir.resolve("players.yml"), AtomicFilesInterface.DEFAULT);
        for (int i = 0; i < 4; i++) counts.travelled(SAM, "Sam");
        counts.travelled(ALEX, "Alex");
        counts.travelled(ALEX, "Alex");
        counts.name(KIM, "Kim");                       // joined, never travelled
        counts.write(counts.takeChanges());
        counts = new PlayerCounts(dir.resolve("players.yml"), AtomicFilesInterface.DEFAULT);   // a restart; nobody online
        portals = new TreeMap<>(Map.of("a", portal("a", KIM, true), "b", portal("b", KIM, false), "c", portal("c", ALEX, true),
                "d", portal("d", KIM, true), "e", portal("e", UUID.fromString("00000000-0000-0000-0000-0000000000ff"), true)));
        placeholders = PlaceholderTesting.detached();
        plugin = PlaceholderTesting.plugin("VystormPortals");
    }

    private void apply(boolean core, boolean on, boolean manual) {
        PortalsPlaceholders.rankings(placeholders.placeholders(), plugin, core, on, manual, counts, () -> portals, counts::nameOf, null, null);
    }

    private List<String> ids() { return placeholders.rankings().stream().map(PlaceholderRanking::id).sorted().toList(); }

    @Test void givenTheFixture_whenDeclared_thenTripsCountedPerPlayerOfflineIncluded() {
        apply(true, true, true);
        assertEquals(List.of("portals:built", "portals:travels"), ids());
        List<RankingSource.Row> rows = placeholders.top("portals:travels", 10);
        assertEquals(List.of(SAM, ALEX), rows.stream().map(RankingSource.Row::player).toList(), "Kim never travelled and is not listed");
        assertEquals(List.of(4.0, 2.0), rows.stream().map(RankingSource.Row::value).toList());
        assertEquals("Sam", placeholders.resolve(null, "%vystorm_portals_top_travels_1_name%"));
        assertEquals("4", placeholders.resolve(null, "{portals:top_travels:1:value}"));
        assertEquals("rankings.travels.label", placeholders.ranking("portals:travels").orElseThrow().info().label());
        assertEquals(List.of(), placeholders.warnings());
    }

    @Test void givenPortalsOfThreeOwners_whenBuiltIsRead_thenPrivatePortalsCountAndUnknownNamesShowAQuestionMark() {
        apply(true, true, true);
        List<RankingSource.Row> rows = placeholders.top("portals:built", 10);
        assertEquals(List.of(KIM, ALEX, UUID.fromString("00000000-0000-0000-0000-0000000000ff")), rows.stream().map(RankingSource.Row::player).toList());
        assertEquals(List.of(3.0, 1.0, 1.0), rows.stream().map(RankingSource.Row::value).toList());
        assertEquals(List.of("Kim", "Alex", "?"), rows.stream().map(RankingSource.Row::name).toList());
        assertEquals("Kim", placeholders.resolve(null, "%vystorm_portals_top_built_1_name%"));
        assertEquals("", placeholders.resolve(null, "%vystorm_portals_top_built_4_name%"));
    }

    @Test void givenANewTripAndPortal_whenReadAgain_thenTheRankingsFollow() {
        apply(true, true, true);
        for (int i = 0; i < 3; i++) counts.travelled(ALEX, "Alex");
        portals.put("f", portal("f", ALEX, true));
        portals.put("g", portal("g", ALEX, true));
        portals.put("h", portal("h", ALEX, true));
        placeholders.advanceTicks(1);
        assertEquals(ALEX, placeholders.top("portals:travels", 1).getFirst().player());
        assertEquals(ALEX, placeholders.top("portals:built", 1).getFirst().player());
    }

    @Test void givenTrips_whenCounted_thenTheFileIsNotRewrittenPerTripAndOneWriteTakesThemAll() throws Exception {
        String before = Files.readString(dir.resolve("players.yml"), StandardCharsets.UTF_8);
        assertNull(counts.takeChanges(), "nothing changed since the restart");
        counts.name(SAM, "Sam");
        assertNull(counts.takeChanges(), "a known name writes nothing");
        counts.travelled(SAM, "Sam");
        counts.travelled(SAM, "Sam");
        assertEquals(before, Files.readString(dir.resolve("players.yml"), StandardCharsets.UTF_8));
        PlayerCounts.Snapshot older = counts.takeChanges();
        assertNotNull(older);
        assertNull(counts.takeChanges());
        counts.travelled(SAM, "Sam");
        counts.write(counts.takeChanges());
        counts.write(older);
        assertEquals(7, new PlayerCounts(dir.resolve("players.yml"), AtomicFilesInterface.DEFAULT).travels(SAM), "an older snapshot never overwrites a newer one");
    }

    @Test void givenRankingsOrManualPortalsSwitchedOff_whenApplied_thenNotDeclaredOrRemoved() {
        apply(true, false, true);
        assertEquals(List.of(), ids());
        apply(true, true, true);
        assertEquals(2, ids().size());
        apply(true, true, false);
        assertEquals(List.of("portals:travels"), ids(), "manual-portals.enabled off: no built ranking");
        apply(true, false, true);
        assertEquals(List.of(), ids(), "a reload with rankings.enabled off removes both");
    }

    @Test void givenACoreWithoutTheCapability_whenApplied_thenNoDeclarationAndNoError() {
        assertDoesNotThrow(() -> apply(false, true, true));
        assertEquals(List.of(), ids());
        assertDoesNotThrow(() -> PortalsPlaceholders.rankings(null, plugin, true, true, true, counts, () -> portals, counts::nameOf, null, null));
    }

    @Test void givenTheNamespaceOwnedByAnotherPlugin_whenApplied_thenRefusedQuietly() {
        placeholders.register(PlaceholderTesting.plugin("Other"), "portals");
        assertDoesNotThrow(() -> apply(true, true, true));
        assertEquals(List.of(), ids());
    }

    @Test void givenABrokenFile_whenLoaded_thenSetAsideAndNothingIsCountedOrWritten() throws Exception {
        Path file = dir.resolve("broken").resolve("players.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "players: [unclosed", StandardCharsets.UTF_8);
        PlayerCounts store = new PlayerCounts(file, AtomicFilesInterface.DEFAULT);
        assertNotNull(store.problem());
        store.travelled(ALEX, "Alex");
        assertNull(store.takeChanges());
        try (var listing = Files.list(file.getParent())) { assertEquals(1, listing.count(), "the broken file is kept"); }
    }

    @Test void givenEveryLanguage_whenRead_thenRankingsAndTheirSwitchHaveTexts() {
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String key : List.of("travels", "built"))
                for (String part : List.of("label", "description"))
                    assertFalse(lang.getString("rankings." + key + "." + part, "").isBlank(), code + " rankings." + key + "." + part);
            assertFalse(lang.getString(PortalSwitches.labelKey(PortalSwitches.RANKINGS), "").isBlank(), code + " switch name");
            assertFalse(lang.getString(PortalSwitches.descriptionKey(PortalSwitches.RANKINGS), "").isBlank(), code + " switch description");
        }
        assertTrue(YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml")).getBoolean(PortalSwitches.RANKINGS, false));
    }
}
