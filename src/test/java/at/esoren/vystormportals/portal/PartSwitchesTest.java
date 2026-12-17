package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.command.PortalCommands;
import at.esoren.vystormportals.portal.internal.DoorPortals;
import at.esoren.vystormportals.portal.internal.FlatPortals;
import at.esoren.vystormportals.travel.TravelGates;
import at.esoren.vystormportals.view.PortalView;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.AbstractMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.junit.jupiter.api.Test;

/**
 * 1.28.0: every part can be switched off on its own and then does no work; "only spawn" (everything else off) is a
 * valid configuration.
 */
class PartSwitchesTest {
    @Test void setupPresetsApplyTheAdvertisedSwitches() throws Exception {
        var setup = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/resources/setup.yml"))).getAsJsonObject();
        var questions = new java.util.HashMap<String,com.google.gson.JsonObject>();
        for (var entry : setup.getAsJsonArray("questions")) {
            var q = entry.getAsJsonObject();
            questions.put(q.get("id").getAsString(),q);
        }
        var preset = questions.get("spawn-only").getAsJsonArray("options").get(0).getAsJsonObject().getAsJsonObject("set");
        assertTrue(preset.get("config.yml:spawn.enabled").getAsBoolean());
        assertFalse(preset.get("config.yml:nether-portals.enabled").getAsBoolean());
        assertFalse(preset.get("config.yml:manual-portals.enabled").getAsBoolean());
        var objects = questions.get("entities").getAsJsonArray("options").get(1).getAsJsonObject().getAsJsonObject("set");
        assertTrue(objects.get("config.yml:entity-travel.objects").getAsBoolean());
        assertFalse(objects.get("config.yml:entity-travel.tnt-and-falling-blocks").getAsBoolean());
        assertEquals("off",questions.get("prepare-worlds").get("recommended").getAsString());
    }

    private static YamlConfiguration shipped() { return YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml")); }

    /** Every switch off, spawn on: a server that only wants /spawn. */
    static YamlConfiguration onlySpawn() {
        YamlConfiguration c = shipped();
        for (String key : PortalSwitches.all()) c.set(key, false);
        c.set(PortalSwitches.SPAWN, true);
        c.set("spawn.short-commands", true);
        c.set("spawn.use-gate", true);
        return c;
    }

    /** A portal map that fails the test when anything reads it. */
    private static final Map<String, Portal> UNTOUCHABLE = new AbstractMap<>() {
        @Override public Set<Entry<String, Portal>> entrySet() { throw new AssertionError("portals were looked at"); }
        @Override public java.util.Collection<Portal> values() { throw new AssertionError("portals were looked at"); }
        @Override public Portal get(Object key) { throw new AssertionError("portals were looked at"); }
    };

    private static void set(Object target, Class<?> type, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static PortalsPlugin plugin(YamlConfiguration config) throws Exception {
        PortalsPlugin plugin = TestCore.mode(CALLS_REAL_METHODS);
        doReturn(config).when(plugin).getConfig();
        doReturn(Logger.getLogger("parts-test")).when(plugin).getLogger();
        set(plugin, PortalsPlugin.class, "portals", UNTOUCHABLE);
        set(plugin, PortalsPlugin.class, "core", TestCore.api());
        for (String field : List.of("views", "pending", "corrections", "cooldown"))
            set(plugin, PortalsPlugin.class, field, new HashMap<>());
        return plugin;
    }

    @Test void givenOnlySpawn_thenEveryCommandButSpawnAndSetspawnIsOffAndTheyAreOn() throws Exception {
        PortalsPlugin plugin = plugin(onlySpawn());
        for (String sub : PortalCommands.SWITCHED) {
            boolean spawn = sub.equals("spawn") || sub.equals("setspawn");
            assertEquals(!spawn, plugin.offNow(sub), sub);
        }
        assertTrue(PortalSwitches.spawn(onlySpawn()));
        for (String part : List.of(PortalSwitches.MANUAL, PortalSwitches.FLAT, PortalSwitches.DOORS, PortalSwitches.TRAVEL_GATES, PortalSwitches.HOMES, PortalSwitches.WARPS))
            assertFalse(onlySpawn().getBoolean(part), part);
    }

    @Test void givenShippedConfig_thenNewPartsShipOnAndJoinTeleportsOff() {
        YamlConfiguration c = shipped();
        for (String key : List.of(PortalSwitches.SPAWN, PortalSwitches.FLAT, PortalSwitches.DOORS, "doors.view", "spawn.use-gate", "spawn.energy", "spawn.short-commands"))
            assertTrue(c.getBoolean(key), key);
        for (String key : List.of("spawn.on-first-join", "spawn.on-join", "spawn.on-respawn")) {
            assertTrue(c.isBoolean(key), key);
            assertFalse(c.getBoolean(key), key + " ships off");
        }
        assertEquals("server", c.getString("spawn.scope"));
        assertEquals("portal", c.getString("travel-gates.look"));
    }

    @Test void givenOnlySpawn_whenPlayersMove_thenNoPortalIsLookedAt() throws Exception {
        PortalsPlugin plugin = plugin(onlySpawn());
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getPassengers()).thenReturn(List.of());
        PlayerMoveEvent event = mock(PlayerMoveEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getTo()).thenReturn(mock(Location.class));
        assertDoesNotThrow(() -> plugin.move(event));
        verify(player, never()).getWorld();
    }

    @Test void givenFlatPortalsOff_whenFlintAndSteelIsUsed_thenTheEventIsNotEvenRead() throws Exception {
        PortalsPlugin plugin = plugin(onlySpawn());
        PlayerInteractEvent event = mock(PlayerInteractEvent.class);
        plugin.light(event);
        verifyNoInteractions(event);
        YamlConfiguration flatOnly = onlySpawn();
        flatOnly.set(PortalSwitches.MANUAL, true);
        assertFalse(PortalSwitches.flat(flatOnly), "flat portals off by their own switch");
        flatOnly.set(PortalSwitches.FLAT, true);
        flatOnly.set(PortalSwitches.MANUAL, false);
        assertFalse(PortalSwitches.flat(flatOnly), "and with manual portals off");
    }

    @Test void givenDoorsOrFlatOff_whenAPortalIsAskedWhetherItWorks_thenNoBlockIsRead() throws Exception {
        PortalsPlugin plugin = plugin(onlySpawn());
        UUID world = UUID.randomUUID(), owner = UUID.randomUUID();
        Portal door = new Portal("d", owner, DoorPortals.frame(world, 0, 64, 0, (x, y, z) -> new DoorPortals.Door(0, 64, 0, 0, false, true)),
                null, true, 0, Set.of(), false, Portal.Shape.DOOR);
        Portal flat = new Portal("f", owner, new FlatPortals.Hole(0, 64, 0, 2, 2).frame(world), null, true, 0, Set.of(), false, Portal.Shape.FLOOR);
        assertFalse(plugin.active(door));
        assertFalse(plugin.active(flat));
        verify(plugin, never()).getServer();
    }

    @Test void givenFlatPortalsOff_whenSurfacesAreSynced_thenAllGoWithoutLookingAtPortals() throws Exception {
        PortalsPlugin plugin = plugin(onlySpawn());
        PortalView view = mock(PortalView.class);
        set(plugin, PortalsPlugin.class, "shown", view);
        Method sync = PortalsPlugin.class.getDeclaredMethod("syncSurfaces");
        sync.setAccessible(true);
        sync.invoke(plugin);
        verify(view).retainSurfaces(Set.of());
        verify(view, never()).surface(any(), anyBoolean());
    }

    @Test void givenSpawnOffOrJoinSwitchesOff_thenNoJoinOrRespawnTeleport() throws Exception {
        PortalsPlugin plugin = plugin(shipped());
        TravelGates gates = mock(TravelGates.class, CALLS_REAL_METHODS);
        set(gates, TravelGates.class, "plugin", plugin);
        Player player = mock(Player.class);
        assertNull(gates.joinSpawn(player, true), "shipped: all join switches off");
        assertNull(gates.respawnSpawn(mock(org.bukkit.World.class), false));
        verifyNoInteractions(player);
        YamlConfiguration off = shipped();
        off.set(PortalSwitches.SPAWN, false);
        off.set("spawn.on-join", true);
        off.set("spawn.on-respawn", true);
        doReturn(off).when(plugin).getConfig();
        assertNull(gates.joinSpawn(player, true), "spawn part off");
        assertNull(gates.respawnSpawn(mock(org.bukkit.World.class), false));
        assertEquals(PortalSwitches.OFF, gates.spawnRefusal(player, "vystormportals.spawn").key());
        off.set(PortalSwitches.SPAWN, true);
        assertNull(gates.respawnSpawn(mock(org.bukkit.World.class), true), "a bed or anchor wins");
        when(player.hasPermission("vystormportals.spawn")).thenReturn(false);
        assertEquals("denied", gates.spawnRefusal(player, "vystormportals.spawn").key());
        when(player.hasPermission("vystormportals.spawn")).thenReturn(true);
        assertNull(gates.spawnRefusal(player, "vystormportals.spawn"), "spawn needs no travel-gates.enabled");
    }
}
