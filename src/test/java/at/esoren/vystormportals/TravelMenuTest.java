package at.esoren.vystormportals;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TravelMenuTest {
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "it", "pt_br", "ru", "zh_cn");
    @TempDir Path dir;

    private static TravelMenu.View view(boolean homesOn, boolean warpsOn, boolean manage, List<TravelMenu.Entry> warps) {
        return new TravelMenu.View(homesOn, List.of(new TravelMenu.Entry("base", true, true)), 3, warpsOn, manage, warps, true);
    }

    private static JsonObject render(TravelMenu.View v, String code) throws Exception {
        Lang lang = PortalPanelTest.lang();
        return PanelTesting.render(TravelMenu.build(v, (k, args) -> lang.plain(code, k, args), mock(TravelMenu.Actions.class)));
    }

    @Test void givenManager_whenRendered_thenHomesAndWarpsHaveTravelSetAndConfirmedDelete() throws Exception {
        JsonObject doc = render(view(true, true, true, List.of(new TravelMenu.Entry("spawn", true, true))), "en");
        List<String> ids = PanelTesting.ids(doc);
        assertTrue(ids.containsAll(List.of("homes", "set-home", "home/base", "home-delete/base", "warps", "set-warp", "warp/spawn",
                "warp-delete/spawn", "portals", "close")), ids.toString());
        for (String id : List.of("home-delete/base", "warp-delete/spawn")) assertNotNull(PanelTesting.find(doc, id).get("confirm"), id);
        for (String section : List.of("homes", "warps")) assertEquals("list", PanelTesting.find(doc, section).get("layout").getAsString(), section);
        assertEquals("input", PanelTesting.find(doc, "set-home").get("type").getAsString());
        assertEquals("base", PanelTesting.plain(PanelTesting.find(doc, "home/base").get("label")));
        assertTrue(doc.toString().contains("Homes (1/3)"), doc.toString());
    }

    @Test void givenPlayerWithoutWarpManage_whenRendered_thenOnlyTravelToWarps() throws Exception {
        List<String> ids = PanelTesting.ids(render(view(true, true, false, List.of(new TravelMenu.Entry("spawn", true, false))), "en"));
        assertTrue(ids.contains("warp/spawn"));
        for (String id : List.of("set-warp", "warp-delete/spawn")) assertFalse(ids.contains(id), id);
    }

    @Test void givenManagerAndAWarpTheyMayNotUse_whenRendered_thenOnlyItsDeleteRow() throws Exception {
        List<String> ids = PanelTesting.ids(render(view(true, true, true, List.of(new TravelMenu.Entry("vip", false, true))), "en"));
        assertTrue(ids.contains("warp-delete/vip"));
        assertFalse(ids.contains("warp/vip"));
    }

    @Test void givenHomesOff_whenRendered_thenNoHomesSection() throws Exception {
        List<String> ids = PanelTesting.ids(render(view(false, true, false, List.of()), "en"));
        for (String id : List.of("homes", "set-home", "home/base")) assertFalse(ids.contains(id), id);
        assertTrue(ids.contains("warps"));
    }

    @Test void givenEveryLanguage_whenRendered_thenNoKeysAreLeftAndTheTileNameFits() throws Exception {
        Lang lang = PortalPanelTest.lang();
        for (String code : LANGUAGES) {
            String doc = render(view(true, true, true, List.of(new TravelMenu.Entry("spawn", true, true))), code).toString();
            assertFalse(doc.contains("travel.") || doc.contains("{name}") || doc.contains("{count}") || doc.contains("{max}"), code + doc);
            String tile = lang.plain(code, "travel.entry");
            assertTrue(tile.length() <= 14 && !tile.isBlank(), code + " tile label: " + tile);
        }
    }

    @Test void givenNamesOutsideTheIdRule_whenIdsAreMade_thenTheyStayValid() {
        assertEquals("home/base", TravelMenu.id("home", "base"));
        String odd = TravelMenu.id("warp", "Spawn Point!");
        assertTrue(odd.matches("[a-z0-9][a-z0-9_.:/-]{0,63}"), odd);
        assertEquals(odd, TravelMenu.id("warp", "Spawn Point!"));
    }

    @Test void givenView_whenChestSlotsAreListed_thenHomesComeFirstAndLoreFollowsTheRights() {
        TravelMenu.View v = view(true, true, true, List.of(new TravelMenu.Entry("spawn", true, true), new TravelMenu.Entry("vip", false, true)));
        List<TravelChest.Slot> slots = TravelChest.slots(v);
        assertEquals(List.of(TravelGates.Kind.HOME, TravelGates.Kind.WARP, TravelGates.Kind.WARP), slots.stream().map(TravelChest.Slot::kind).toList());
        assertEquals("travel.travel-delete-lore", TravelChest.lore(slots.get(0).entry()));
        assertEquals("travel.delete-only-lore", TravelChest.lore(slots.get(2).entry()));
        assertEquals("travel.travel-lore", TravelChest.lore(new TravelMenu.Entry("x", true, false)));
        assertEquals(1, TravelChest.pages(45));
        assertEquals(2, TravelChest.pages(46));
    }

    // ---- the shared code path: the menu gets the answer the command sends -------------------------------------------

    private TravelGates gates(PortalsPlugin plugin, YamlConfiguration config) throws Exception {
        TravelGates gates = mock(TravelGates.class, CALLS_REAL_METHODS);
        for (var field : List.of("plugin", "settings", "points")) {
            var f = TravelGates.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(gates, switch (field) {
                case "plugin" -> plugin;
                case "settings" -> TravelGates.Settings.read(config);
                default -> new TravelPoints(dir.resolve("travel.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
            });
        }
        return gates;
    }

    private static PortalsPlugin plugin(YamlConfiguration config) {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.plain(any(), anyString())).thenAnswer(i -> i.getArgument(1));
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        return plugin;
    }

    private static Player player(boolean manage) {
        Player player = mock(Player.class);
        World world = mock(World.class);
        UUID worldId = UUID.randomUUID();
        when(world.getUID()).thenReturn(worldId);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 1, 64, 2, 90, 0));
        when(player.hasPermission(anyString())).thenAnswer(i -> {
            String node = i.getArgument(0);
            if (node.startsWith("vystormportals.homes.")) return false;   // no extra homes: travel-gates.homes.max applies
            return manage || !node.equals("vystormportals.warp.manage");
        });
        return player;
    }

    @Test void givenHomeLimit_whenSetFromTheMenu_thenTheCommandsChecksAndAnswersApply() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.set("travel-gates.homes.max", 1);
        PortalsPlugin plugin = plugin(config);
        TravelGates gates = gates(plugin, config);
        Player player = player(false);
        TravelGates.Msg first = gates.setHomeMsg(player, "Base");
        assertTrue(first.ok());
        assertEquals("gate.home-set", first.key());
        assertEquals("base", first.args()[0]);
        TravelGates.Msg second = gates.setHomeMsg(player, "farm");
        assertFalse(second.ok());
        assertEquals("gate.home-limit", second.key());
        assertEquals("gate.invalid-name", gates.setHomeMsg(player, "no way").key());
        assertEquals("gate.unknown-home", gates.deleteHomeMsg(player, "farm").key());
        assertTrue(gates.deleteHomeMsg(player, "base").ok());
        // the command sends the same answer as its chat line
        gates.setHome(player, "farm");
        verify(plugin).say(player, "gate.home-set", "farm");
    }

    @Test void givenNoManagePermission_whenWarpIsSet_thenDeniedLikeTheCommand() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        PortalsPlugin plugin = plugin(config);
        TravelGates gates = gates(plugin, config);
        Player player = player(false);
        assertEquals("denied", gates.setWarpMsg(player, "spawn").key());
        assertEquals("denied", gates.deleteWarpMsg(player, "spawn").key());
        gates.setWarp(player, "spawn");
        verify(plugin).say(player, "denied");
        Player admin = player(true);
        assertTrue(gates.setWarpMsg(admin, "spawn").ok());
        assertEquals(List.of("spawn"), List.copyOf(gates.points().warps().keySet()));
    }

    @Test void givenSwitchesOff_whenSetFromTheMenu_thenTheSameRefusalAsTheCommand() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.set(PortalSwitches.HOMES, false);
        PortalsPlugin plugin = plugin(config);
        TravelGates gates = gates(plugin, config);
        Player player = player(true);
        assertEquals(PortalSwitches.OFF, gates.setHomeMsg(player, "base").key());
        config.set(PortalSwitches.HOMES, true);
        config.set(PortalSwitches.TRAVEL_GATES, false);
        TravelGates off = gates(plugin, config);
        TravelGates.Msg needs = off.setHomeMsg(player, "base");
        assertEquals(PortalSwitches.NEEDS, needs.key());
        assertArrayEquals(new Object[]{PortalSwitches.labelKey(PortalSwitches.TRAVEL_GATES), PortalSwitches.TRAVEL_GATES}, needs.args());
    }

    /** Load-time trap (LESSONS 2026-11-24): the menu classes name no Core 0.71.0 type, so Core 0.66.0 still loads them. */
    @Test void givenOlderCore_whenMenuClassesLoad_thenTheyNameNoNewCoreType() throws Exception {
        for (Class<?> type : List.of(TravelMenu.class, TravelChest.class, PortalPanels.class, PortalMenu.class, PortalsPlugin.class)) {
            String pool;
            try (InputStream in = type.getResourceAsStream(type.getSimpleName() + ".class")) {
                pool = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
            }
            for (String newer : List.of("vystorm_core/picker/", "FallbackContext")) assertFalse(pool.contains(newer), type.getSimpleName() + " names " + newer);
        }
    }
}
