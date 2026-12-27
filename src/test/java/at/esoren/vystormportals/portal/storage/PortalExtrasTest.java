package at.esoren.vystormportals.portal.storage;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.PortalCommandActions;
import at.esoren.vystormportals.portal.PortalsPlugin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** More destinations and entry commands per portal (1.33.0). */
class PortalExtrasTest {
    private static PortalExtras extras(Path dir, Random random) throws Exception {
        AtomicFilesInterface files = mock(AtomicFilesInterface.class);
        doAnswer(call -> { Files.writeString((Path) call.getArgument(0), ((YamlConfiguration) call.getArgument(1)).saveToString()); return null; })
                .when(files).write(any(Path.class), any(YamlConfiguration.class));
        return new PortalExtras(dir.resolve("portal-extras.yml"), files, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT, random);
    }

    @Test void withoutMoreDestinationsThePortalLeadsToItsLink(@TempDir Path dir) throws Exception {
        PortalExtras extras = extras(dir, new Random(1));
        assertEquals("b", extras.pick("a", "b", id -> true));
        assertNull(extras.pick("a", "b", id -> false), "an unusable link gives nothing");
    }

    @Test void rotateVisitsTheLinkAndEveryDestinationInTurn(@TempDir Path dir) throws Exception {
        PortalExtras extras = extras(dir, new Random(1));
        extras.set("a", new PortalExtras.Extra(List.of("c", "d"), PortalExtras.Mode.ROTATE, List.of()));
        List<String> seen = new ArrayList<>();
        for (int i = 0; i < 6; i++) seen.add(extras.pick("a", "b", id -> true));
        assertEquals(List.of("b", "c", "d", "b", "c", "d"), seen);
    }

    @Test void randomOnlyPicksUsableDestinations(@TempDir Path dir) throws Exception {
        PortalExtras extras = extras(dir, new Random(7));
        extras.set("a", new PortalExtras.Extra(List.of("c", "d", "e"), PortalExtras.Mode.RANDOM, List.of()));
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) seen.add(extras.pick("a", "b", id -> !id.equals("d")));
        assertEquals(Set.of("b", "c", "e"), seen, "d is closed or not allowed, every other one comes up");
    }

    @Test void leadsToAcceptsOnlyTheLinkAndTheDestinations(@TempDir Path dir) throws Exception {
        PortalExtras extras = extras(dir, new Random(1));
        extras.set("a", new PortalExtras.Extra(List.of("c"), PortalExtras.Mode.RANDOM, List.of()));
        assertTrue(extras.leadsTo("a", "b", "b"));
        assertTrue(extras.leadsTo("a", "b", "c"));
        assertFalse(extras.leadsTo("a", "b", "x"));
        assertFalse(extras.leadsTo("z", "b", "c"));
    }

    @Test void savedAndLoadedAgainWithRenameAndDelete(@TempDir Path dir) throws Exception {
        PortalExtras extras = extras(dir, new Random(1));
        extras.set("a", new PortalExtras.Extra(List.of("c", "d"), PortalExtras.Mode.ROTATE,
                List.of(new PortalExtras.Command(true, "/give {player} bread"), new PortalExtras.Command(false, "spawn"))));
        extras.rename("c", "harbor");
        extras.retain(Set.of("a", "harbor"));
        PortalExtras loaded = extras(dir, new Random(1));
        PortalExtras.Extra e = loaded.of("a");
        assertEquals(List.of("harbor"), e.destinations(), "renamed along, the deleted d is gone");
        assertEquals(PortalExtras.Mode.ROTATE, e.mode());
        assertEquals(List.of(new PortalExtras.Command(true, "give {player} bread"), new PortalExtras.Command(false, "spawn")), e.commands());
        extras.retain(Set.of("harbor"));
        assertEquals(PortalExtras.Extra.NONE, extras(dir, new Random(1)).of("a"), "a deleted portal loses its entry");
    }

    @Test void commandLinesAndFields() {
        assertEquals(new PortalExtras.Command(true, "say hi"), PortalExtras.Command.parse("console: /say hi"));
        assertEquals(new PortalExtras.Command(false, "spawn"), PortalExtras.Command.parse("Player:spawn"));
        assertEquals(new PortalExtras.Command(true, "say plain"), PortalExtras.Command.parse("say plain"));
        assertThrows(IllegalArgumentException.class, () -> new PortalExtras.Command(true, " / "));
        assertEquals("give Kim bread 1 at harbor",
                PortalExtras.fill("give {player} bread 1 at {destination}", Map.of("player", "Kim", "destination", "harbor")));
    }

    @Test void theSwitchesAreListed() {
        assertTrue(PortalSwitches.all().containsAll(List.of(PortalSwitches.MORE_DESTINATIONS, PortalSwitches.ENTRY_COMMANDS, PortalsPlugin.RIDERS)));
    }
    @Test void theViewHintNamesHowThePortalPicksInEveryLanguage() {
        assertEquals("extras.mode-random", PortalCommandActions.modeKey(PortalExtras.Mode.RANDOM));
        assertEquals("extras.mode-rotate", PortalCommandActions.modeKey(PortalExtras.Mode.ROTATE));
        for (String code : List.of("en", "de", "fr", "es", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el", "it", "pt_br", "ru", "zh_cn")) {
            var lang = YamlConfiguration.loadConfiguration(Path.of("src/main/resources/lang/" + code + ".yml").toFile());
            String hint = lang.getString("extras.view-hint", "");
            for (String arg : List.of("{0}", "{1}", "{2}")) assertTrue(hint.contains(arg), code + " view-hint needs " + arg);
            assertFalse(lang.getString("extras.mode-random", "").isBlank(), code);
            assertFalse(lang.getString("extras.mode-rotate", "").isBlank(), code);
        }
    }
}
