package at.esoren.vystormportals.ui;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.portal.TestCore;
import at.esoren.vystormportals.travel.TravelGates;
import at.esoren.vystormportals.travel.storage.GateUpgrades;
import at.esoren.vystormportals.travel.storage.TravelPoints;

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
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el", "it", "pt_br", "ru", "zh_cn");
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

    @Test void givenRandomClasses_whenRendered_thenRandomTabHasOneButtonPerClassInEveryLanguage() throws Exception {
        TravelMenu.View base = view(true, false, false, List.of());
        TravelMenu.View v = new TravelMenu.View(base.homesOn(), base.homes(), base.maxHomes(), false, false, List.of(), true, false, false, false,
                List.of(), 0, List.of(new TravelMenu.RandomOffer("near", 300, 1000), new TravelMenu.RandomOffer("far", 5000, 20000)));
        for (String code : LANGUAGES) {
            JsonObject doc = render(v, code);
            List<String> ids = PanelTesting.ids(doc);
            assertTrue(ids.containsAll(List.of("random-list", "rtp/near", "rtp/far")), code + " " + ids);
            String label = PanelTesting.plain(PanelTesting.find(doc, "rtp/far").get("label"));
            assertTrue(label.contains("far") && label.contains("5000") && label.contains("20000"), code + " " + label);
        }
    }

    @Test void givenNoRandomClasses_whenRendered_thenNoRandomTab() throws Exception {
        assertFalse(PanelTesting.ids(render(view(true, true, true, List.of()), "en")).contains("random-list"));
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

    @Test void menuPolish_travelScreenHasShortTabsNoRepeatsAndTheMainActionsFirst() throws Exception {
        Lang lang = PortalPanelTest.lang();
        TravelMenu.View v = new TravelMenu.View(true, List.of(new TravelMenu.Entry("base", true, true)), 3, true, true,
                List.of(new TravelMenu.Entry("spawn", true, true)), true, true, true, true,
                List.of(new TravelMenu.Offer(GateUpgrades.Track.OPEN, "10", "20", 5, 0, 2)), 7);
        List<Vystorm.vystorm_core.panel.Ui.Button> lead = List.of(Vystorm.vystorm_core.panel.Ui.button("section").label("Warps").onClick(a -> Vystorm.vystorm_core.panel.Result.ok()),
                Vystorm.vystorm_core.panel.Ui.button("next").label("Next").onClick(a -> Vystorm.vystorm_core.panel.Result.ok()));
        for (String code : LANGUAGES) {
            JsonObject doc = PanelTesting.render(TravelMenu.build(v, (k, args) -> lang.plain(code, k, args), mock(TravelMenu.Actions.class),
                    TravelGates.Kind.HOME, v.homes(), null, lead));
            String text = doc.toString();
            assertFalse(text.contains("travel.") || text.contains("{count}") || text.contains("{levels}"), code + text);
            // the tab carries name and count, the list itself no heading repeating it
            assertTrue(PanelTesting.find(doc, "travel-tabs").toString().contains(lang.plain(code, "travel.tab-homes", "count", 1, "max", 3)), code);
            for (String section : List.of("homes", "spawn-list"))
                assertEquals("", PanelTesting.find(doc, section).has("title") ? PanelTesting.plain(PanelTesting.find(doc, section).get("title")) : "", code + section);
            for (String key : List.of("travel.tab-upgrades", "qol.homes"))
                assertTrue(lang.plain(code, key).length() <= 10, code + " " + key + ": " + lang.plain(code, key));
            assertTrue(lang.plain(code, "travel.new-home").length() <= 16 && lang.plain(code, "travel.go-spawn").length() <= 16, code);
            assertTrue(text.contains(lang.plain(code, "travel.your-levels", "levels", 7)), code);
        }
        JsonObject doc = PanelTesting.render(TravelMenu.build(v, (k, args) -> lang.plain("en", k, args), mock(TravelMenu.Actions.class),
                TravelGates.Kind.HOME, v.homes(), null, lead));
        assertEquals("New home", PanelTesting.plain(PanelTesting.find(doc, "set-home").get("label")));
        assertEquals("Go to spawn", PanelTesting.plain(PanelTesting.find(doc, "spawn").get("label")));
        assertTrue(PanelTesting.find(doc, "spawn").toString().contains("primary"), "the spawn gate is the main action of its tab");
        assertTrue(PanelTesting.find(doc, "home-delete/base").toString().contains("danger"));
        assertTrue(PanelTesting.find(doc, "portals").toString().contains("ghost"), "Portals is the quiet way back");
        List<String> ids = PanelTesting.ids(doc);
        assertTrue(ids.indexOf("section") < ids.indexOf("next") && ids.indexOf("next") < ids.indexOf("portals")
                && ids.indexOf("portals") < ids.indexOf("close"), ids.toString());
        assertFalse(ids.contains("filter"), "no filter field without a filter");
    }

    @Test void givenNamesOutsideTheIdRule_whenIdsAreMade_thenTheyStayValid() {
        assertEquals("home/base", TravelMenu.id("home", "base"));
        String odd = TravelMenu.id("warp", "Spawn Point!");
        assertTrue(odd.matches("[a-z0-9][a-z0-9_.:/-]{0,63}"), odd);
        assertEquals(odd, TravelMenu.id("warp", "Spawn Point!"));
    }

    @Test void givenWarpView_whenChestSlotsAreListed_thenOnlyWarpsAppearAndLoreFollowsTheRights() {
        TravelMenu.View v = view(true, true, true, List.of(new TravelMenu.Entry("spawn", true, true), new TravelMenu.Entry("vip", false, true)));
        List<TravelChest.Slot> slots = TravelChest.slots(v,new TravelMenu.Browse(TravelGates.Kind.WARP,"",0));
        assertEquals(List.of(TravelGates.Kind.WARP, TravelGates.Kind.WARP), slots.stream().map(TravelChest.Slot::kind).toList());
        assertEquals("travel.travel-delete-lore", TravelChest.lore(slots.get(0).entry()));
        assertEquals("travel.delete-only-lore", TravelChest.lore(slots.get(1).entry()));
        assertEquals("travel.travel-lore", TravelChest.lore(new TravelMenu.Entry("x", true, false)));
        assertEquals(1, TravelChest.pages(43));
        assertEquals(2, TravelChest.pages(44));
    }

    // ---- the shared code path: the menu gets the answer the command sends -------------------------------------------

    private TravelGates gates(PortalsPlugin plugin, YamlConfiguration config) throws Exception {
        TravelGates gates = TestCore.gates();
        for (var field : List.of("plugin", "settings", "points")) {
            var f = TravelGates.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(gates, switch (field) {
                case "plugin" -> plugin;
                case "settings" -> TravelGates.Settings.read(config);
                default -> new TravelPoints(dir.resolve("travel.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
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

    @Test void homeAndWarpReplacementSaveOnlyThePreviewedPointAfterConfirmation() throws Exception {
        var config=new YamlConfiguration();
        var plugin=plugin(config);
        var gates=gates(plugin,config);
        var player=player(true);
        var world=player.getWorld();
        var server=mock(org.bukkit.Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getWorld(world.getUID())).thenReturn(world);
        when(world.getName()).thenReturn("world");
        for(var kind:List.of(TravelGates.Kind.HOME,TravelGates.Kind.WARP)) {
            when(player.getLocation()).thenReturn(new Location(world,1,64,2));
            gates.requestSet(player,kind,"base",()->{});
            when(player.getLocation()).thenReturn(new Location(world,30,70,20));
            gates.requestSet(player,kind,"base",()->{});
            var yes=org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(plugin).confirm(eq(player),eq(kind==TravelGates.Kind.HOME?"travel.set-home":"travel.set-warp"),contains("30.00"),yes.capture(),any());
            var entries=kind==TravelGates.Kind.HOME?gates.points().homes(player.getUniqueId()):gates.points().warps();
            assertEquals(1,entries.get("base").x());
            when(player.getLocation()).thenReturn(new Location(world,99,70,20));
            yes.getValue().run();
            assertEquals(30,(kind==TravelGates.Kind.HOME?gates.points().homes(player.getUniqueId()):gates.points().warps()).get("base").x());
        }
    }

    @Test void chestSpawnAndUpgradeActionsWaitForConfirmation() throws Exception {
        var config=new YamlConfiguration();
        var plugin=plugin(config);
        var gates=mock(TravelGates.class);
        when(plugin.travelGates()).thenReturn(gates);
        var viewer=player(true);
        var menu=new TravelMenu(plugin,PortalPanelTest.lang());
        when(viewer.locale()).thenReturn(java.util.Locale.US);
        var saved=new TravelPoints.Point(viewer.getWorld().getUID(),4,5,6,0,0);
        when(gates.firstSpawnPoint(viewer.getWorld())).thenReturn(java.util.Optional.of(saved));
        when(gates.spawnPoint(viewer.getWorld())).thenReturn(saved);
        when(gates.describe(saved)).thenReturn("world (4,5,6)");
        for(boolean first:List.of(false,true)) {
            var yes=org.mockito.ArgumentCaptor.forClass(Runnable.class);
            TravelChest.confirmSpawn(menu,viewer,first,first,()->{});
            String point=first?"first":null, action=first?"clear":null;
            verify(plugin,never()).setSpawnCommand(viewer,point,action);
            verify(plugin).confirm(eq(viewer),eq(first?"travel.clear-first-title":"travel.set-spawn-title"),contains("4,5,6"),yes.capture(),any());
            yes.getValue().run();
            verify(plugin).setSpawnCommand(viewer,point,action);
        }
        var offer=new TravelMenu.Offer(GateUpgrades.Track.SIZE,"1x2","2x2",10,0,3);
        try(var menus=mockStatic(TravelMenu.class)) {
            menus.when(()->TravelMenu.offers(gates,viewer)).thenReturn(List.of(offer));
            when(gates.upgradeMsg(viewer,offer.track())).thenReturn(new TravelGates.Msg(true,"bought"));
            UpgradeChest.confirm(menu,viewer,offer,()->{});
            verify(gates,never()).upgradeMsg(any(),any());
            var yes=org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(plugin).confirm(eq(viewer),eq("travel.upgrade-title"),contains("10"),yes.capture(),any());
            yes.getValue().run();
            verify(gates).upgradeMsg(viewer,offer.track());
        }
    }

    @Test void browsingFiltersOnlyTheSelectedSectionBeforePaging() {
        var warps=java.util.stream.IntStream.range(0,20).mapToObj(i->new TravelMenu.Entry("warp-"+i,true,true)).toList();
        var view=view(true,true,true,warps);
        var matching=new TravelMenu.Browse(TravelGates.Kind.WARP,"ARP-1",1).matches(view);
        assertEquals(11,matching.size());
        assertEquals("warp-19",matching.getLast().name());
        assertTrue(new TravelMenu.Browse(TravelGates.Kind.HOME,"warp",0).matches(view).isEmpty());
    }

    @Test void warpPanelDisplaysTheRequestedFilteredPageAndResetsForHomes() throws Exception {
        var viewer=player(true);
        var lang=PortalPanelTest.lang();
        var menu=spy(new TravelMenu(mock(PortalsPlugin.class),lang));
        var warps=java.util.stream.IntStream.range(0,20).mapToObj(i->new TravelMenu.Entry("warp-"+i,true,true)).toList();
        doReturn(view(true,true,true,warps)).when(menu).view(viewer);
        menu.browse(viewer,TravelGates.Kind.WARP,"arp-1",1);
        var doc=PanelTesting.render(menu.panel(viewer,(k,args)->lang.plain("en",k,args)));
        var ids=PanelTesting.ids(doc);
        assertTrue(ids.containsAll(List.of("warp/warp-12","warp/warp-13","warp/warp-14","filter","previous","next")),ids.toString());
        assertFalse(ids.contains("home/base") || ids.contains("warp/warp-11"));
        menu.browse(viewer,TravelGates.Kind.HOME,"",0);
        ids=PanelTesting.ids(PanelTesting.render(menu.panel(viewer,(k,args)->lang.plain("en",k,args))));
        assertTrue(ids.contains("home/base"));
        assertFalse(ids.contains("warps") || ids.contains("next"));
    }

    @Test void doorAppearanceRejectsSizePurchaseAndHidesOnlyThatOffer() throws Exception {
        var config = new YamlConfiguration();
        config.set("travel-gates.look","door");
        var plugin = plugin(config);
        var gates = gates(plugin,config);
        var upgrades = new GateUpgrades(dir.resolve("upgrades.yml"),GateUpgrades.Rules.read(config), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        var field = TravelGates.class.getDeclaredField("upgrades");
        field.setAccessible(true);
        field.set(gates,upgrades);
        var player = player(true);
        assertFalse(gates.upgradeMsg(player,GateUpgrades.Track.SIZE).ok());
        assertEquals(List.of(GateUpgrades.Track.BUILD,GateUpgrades.Track.OPEN),
                TravelMenu.offers(gates,player).stream().map(TravelMenu.Offer::track).toList());
        verify(player,never()).giveExpLevels(anyInt());
    }

    @Test void unsafeStandingRoomRejectsBothDestinationsBeforePersistence() throws Exception {
        var config = new YamlConfiguration();
        var plugin = plugin(config);
        var gates = gates(plugin,config);
        var player = player(true);
        when(plugin.standingRoom(any(),anyDouble())).thenReturn(new TravelGates.Msg(false,"gate.unsafe-save"));
        assertEquals("gate.unsafe-save",gates.setHomeMsg(player,"base").key());
        assertEquals("gate.unsafe-save",gates.setWarpMsg(player,"town").key());
        assertTrue(gates.points().homes(player.getUniqueId()).isEmpty());
        assertTrue(gates.points().warps().isEmpty());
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
