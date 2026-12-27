package at.esoren.vystormportals.ui;

import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.portal.storage.PortalHours;
import at.esoren.vystormportals.portal.storage.PortalStyles;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Internal, not API. */
public class PortalPanelTest {
    /** Internal, not API. */
    public static Lang lang() throws Exception {
        Map<String, String> files = new HashMap<>();
        for (String code : List.of("en", "de", "fr", "es", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el", "it", "pt_br", "ru", "zh_cn")) {
            try (var in = PortalPanelTest.class.getResourceAsStream("/lang/" + code + ".yml")) {
                files.put(code, new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return Lang.create("vystormportals", files);
    }
    static Portal portal(String id, UUID owner) {
        return new Portal(id, owner, new ViewFrame(UUID.randomUUID(), new Point3(0.5, 64, 0.5), 0, 1.5, 3), "home", true, 40);
    }
    private PortalPanel.Row row(boolean editable, PortalHours.Schedule hours) {
        return new PortalPanel.Row(portal("market", UUID.randomUUID()), "Overworld", "Alex", editable,
                new PortalStyles.Style("end_rod", "bell", "sparkle"), hours);
    }
    private JsonObject render(PortalPanel.Row r, String code) throws Exception {
        var o = new PortalPanel.Overview(List.of(r), r, 1, 3, r.editable(), List.of(r), "home", 0, 2);
        Lang lang = lang();
        return PanelTesting.render(PortalPanel.panel((k, args) -> lang.plain(code, k, args), o, mock(PortalPanel.Actions.class, CALLS_REAL_METHODS)));
    }
    @Test void pauseIsOnTheInitialDetailTabBetweenAccessAndWarmup() throws Exception {
        var doc = render(row(true, null), "en");
        var first = PanelTesting.find(doc, "portal-tabs").getAsJsonArray("tabs").get(0).getAsJsonObject();
        var rows = PanelTesting.find(first, "settings").getAsJsonArray("children");
        assertEquals("public", rows.get(0).getAsJsonObject().get("id").getAsString());
        assertEquals("paused", rows.get(1).getAsJsonObject().get("id").getAsString());
        assertEquals("warmup", rows.get(2).getAsJsonObject().get("id").getAsString());
        assertFalse(rows.get(1).getAsJsonObject().has("confirm"));
    }

    @Test void givenEditablePortal_whenRendered_thenAllMenusHaveControlsAndDestructiveConfirmations() throws Exception {
        JsonObject doc = render(row(true, PortalHours.Schedule.DEFAULT), "en");
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("portals", "details", "public", "paused", "warmup", "delete", "targets",
                "link", "unlink", "particle", "sound", "arrival", "preview", "always", "day-0", "day-6", "time-open", "time-close", "create", "close", "page-next", "page-previous", "target-page-next")));
        assertNotNull(PanelTesting.find(doc,"unlink").get("confirm"));
        assertEquals("number", PanelTesting.find(doc, "warmup").get("type").getAsString());
        String text = doc.toString();
        for (String value : List.of("Overworld", "Alex", "market", "White sparks", "Bell echo", "Opens", "08:00", "Closes", "22:00")) assertTrue(text.contains(value), text);
    }
    @Test void menuPolish_shortLabelsMainActionsFirstAndNearby() throws Exception {
        JsonObject doc = render(row(true, PortalHours.Schedule.DEFAULT), "en");
        assertEquals("New portal", PanelTesting.plain(PanelTesting.find(doc, "create").get("label")));
        assertEquals("Opens", PanelTesting.plain(PanelTesting.find(doc, "time-open").get("label")));
        assertNotNull(PanelTesting.find(doc, "nearby"));
        assertTrue(doc.toString().contains("Page 2 of 3"), "more than one page: the counter");
        String tabs = PanelTesting.find(doc, "portal-tabs").toString();
        assertTrue(tabs.contains("\"Manage\"") && tabs.contains("\"Hours\"") && tabs.contains("\"Style\""), tabs);
        Lang lang = lang();
        var single = new PortalPanel.Overview(List.of(), null, 0, 1, true, List.of(), null, 0, 1);
        String one = PanelTesting.render(PortalPanel.panel((k, args) -> lang.plain("en", k, args), single, mock(PortalPanel.Actions.class, CALLS_REAL_METHODS))).toString();
        assertFalse(one.contains("Portals (1/1)") || one.contains("Page 1 of 1"), one);
        for (String code : List.of("en", "de", "fr", "es", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el", "it", "pt_br", "ru", "zh_cn"))
            for (String key : List.of("panel.nearby", "panel.create", "panel.tab-edit", "panel.tab-hours", "panel.hours-open", "panel.hours-close")) {
                String label = lang.plain(code, key);
                assertTrue(!label.equals(key) && label.length() <= 15, code + " " + key + " " + label);
            }
    }
    @Test void givenEditablePortal_whenRendered_thenSettingsStyleAndHoursAreListsWithNamesAndDescriptions() throws Exception {
        for (String code : List.of("en", "de", "fr", "es", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el", "it", "pt_br", "ru", "zh_cn")) {
            JsonObject doc = render(row(true, PortalHours.Schedule.DEFAULT), code);
            for (String section : List.of("settings", "style-settings", "hours-settings"))
                assertEquals("list", PanelTesting.find(doc, section).get("layout").getAsString(), code + " " + section);
            for (String toggle : List.of("public", "paused", "always", "day-0", "day-6"))
                assertFalse(PanelTesting.plain(PanelTesting.find(doc, toggle).get("description")).isBlank(), code + " " + toggle);
            for (String control : List.of("warmup", "particle", "sound", "arrival", "time-open"))
                assertFalse(PanelTesting.find(doc, control).get("tooltip").toString().isBlank(), code + " " + control);
            assertFalse(doc.toString().contains("panel.setting"), code + " unresolved key");
        }
        JsonObject en = render(row(true, PortalHours.Schedule.DEFAULT), "en");
        assertEquals("Warmup in ticks", PanelTesting.plain(PanelTesting.find(en, "warmup").get("label")));
        assertEquals("Monday", PanelTesting.plain(PanelTesting.find(en, "day-0").get("label")));
    }
    @Test void givenVisitor_whenRendered_thenOnlyDetailsAndLocateAreAvailable() throws Exception {
        var ids = PanelTesting.ids(render(row(false, null), "en"));
        assertTrue(ids.containsAll(List.of("portals", "details", "locate", "close")));
        for (String id : List.of("delete", "create", "public", "warmup", "targets", "particle", "always")) assertFalse(ids.contains(id), id);
    }
    @Test void givenAlwaysOpenPortal_whenRendered_thenDayAndTimeControlsAreHidden() throws Exception {
        var doc = render(row(true, null), "en");
        assertTrue(PanelTesting.find(doc, "always").get("value").getAsBoolean());
        assertNull(PanelTesting.find(doc, "day-0"));
        assertNull(PanelTesting.find(doc, "time-open"));
    }
    @Test void givenEmptyOverview_whenRendered_thenEmptyStateHasNoPortalActions() throws Exception {
        Lang lang = lang();
        var o = new PortalPanel.Overview(List.of(), null, 0, 1, false, List.of(), null, 0, 1);
        var doc = PanelTesting.render(PortalPanel.panel((k, args) -> lang.plain("en", k, args), o, mock(PortalPanel.Actions.class, CALLS_REAL_METHODS)));
        assertTrue(doc.toString().contains("No portals yet"));
        assertNull(PanelTesting.find(doc, "delete"));
        assertNull(PanelTesting.find(doc, "page-next"));
    }
    @Test void givenTravelMenuAccess_whenRendered_thenTheFooterLeadsToHomesAndWarps() throws Exception {
        Lang lang = lang();
        var without = new PortalPanel.Overview(List.of(), null, 0, 1, false, List.of(), null, 0, 1);
        assertNull(PanelTesting.find(PanelTesting.render(PortalPanel.panel((k, args) -> lang.plain("en", k, args), without, mock(PortalPanel.Actions.class, CALLS_REAL_METHODS))), "travel"));
        var with = new PortalPanel.Overview(List.of(), null, 0, 1, false, List.of(), null, 0, 1, true);
        JsonObject button = PanelTesting.find(PanelTesting.render(PortalPanel.panel((k, args) -> lang.plain("en", k, args), with, mock(PortalPanel.Actions.class, CALLS_REAL_METHODS))), "travel");
        assertNotNull(button);
        assertEquals("Homes & warps", PanelTesting.plain(button.get("label")));
        assertTrue(button.toString().contains("travel"), button.toString());
    }
    @Test void givenEveryLanguage_whenRendered_thenAllTabsValidateWithoutUnresolvedKeysOrPlaceholders() throws Exception {
        for (String code : List.of("en", "de", "fr", "es", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el", "it", "pt_br", "ru", "zh_cn")) {
            String doc = render(row(true, PortalHours.Schedule.DEFAULT), code).toString();
            assertFalse(doc.contains("panel.") || doc.contains("{name}") || doc.contains("{value}") || doc.contains("{time}"), code + doc);
        }
    }
    @Test void givenLargeCollection_whenPaged_thenEveryRowIsReachableAndShrinkingPagesClamp() {
        List<Integer> rows = IntStream.range(0, 256).boxed().toList();
        List<Integer> seen = new ArrayList<>();
        for (int page = 0; page < PortalPanel.pages(rows.size()); page++) {
            var slice = PortalPanel.slice(rows, page); assertTrue(slice.size() <= 9); seen.addAll(slice);
        }
        assertEquals(rows, seen);
        assertEquals(List.of(1), PortalPanel.slice(List.of(1), 90));
        assertEquals(List.of(), PortalPanel.slice(List.of(), -1));
    }
}
