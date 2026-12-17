package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.portal.DestinationChunks;
import at.esoren.vystormportals.portal.PortalFlags;
import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.portal.TestCore;
import at.esoren.vystormportals.travel.internal.TravelGateTest;
import java.util.Set;
import at.esoren.vystormportals.travel.internal.TravelGate;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Checks gate endpoints and access decisions. Server thread only. */
class TravelGatesTest {
    @TempDir Path folder;
    static final UUID W = TravelGateTest.W;

    static TravelGateTest.World flat() { return new TravelGateTest.World(Set.of()); }

    @Test void commandsCheckThePlayersOriginBeforeResolvingAnyDestination() {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin);
        World world = mock(World.class);
        Player player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(true);
        Location origin = new Location(world, 4, 64, 8);
        when(player.getLocation()).thenReturn(origin);
        gates.home(player, null);
        gates.warp(player, "market");
        gates.spawn(player);
        verify(plugin.flags, times(3)).allowed(PortalFlags.Key.COMMANDS, player, origin, true);
        verify(player, never()).getWorld();
        verify(plugin, never()).say(eq(player), anyString(), any(Object[].class));
        assertTrue(gates.gates().isEmpty());
    }

    private TravelGates gates(PortalsPlugin plugin) {
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(plugin.getDataFolder()).thenReturn(folder.toFile());
        when(plugin.core()).thenReturn(TestCore.api());
        plugin.flags = mock(PortalFlags.class);
        return new TravelGates(plugin, mock(DestinationChunks.class), () -> 0);
    }

    @Test void deniedGateStaysUnusedAndRepeatedMovesDoNotRepeatTheLookup() throws Exception {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin);
        World world = mock(World.class);
        UUID worldId = UUID.randomUUID(), owner = UUID.randomUUID();
        when(world.getUID()).thenReturn(worldId);
        Player player = mock(Player.class);
        when(player.getWorld()).thenReturn(world);
        when(player.getUniqueId()).thenReturn(owner);
        TravelGate shape = new TravelGate(worldId, new BlockPosition(3,64,4), 0, false);
        var gate = new TravelGates.Gate(shape, owner, TravelGates.Kind.HOME, "home",
                new TravelPoints.Point(worldId, 80,64,0,0,0), 200, 0);
        var field = TravelGates.class.getDeclaredField("gates");
        field.setAccessible(true);
        @SuppressWarnings("unchecked") var active = (Map<UUID, TravelGates.Gate>)field.get(gates);
        active.put(owner, gate);
        Location to = new Location(world,3.5,64,4.5);
        assertFalse(gates.enter(player, to));
        assertFalse(gates.enter(player, to));
        verify(plugin.flags).allowed(PortalFlags.Key.GATES, player, new Location(world,3,64,4), false);
        verify(plugin, never()).getServer();
        assertFalse(gate.used);
    }

    @Test
    void aGateHasTwoEndsAndEachShowsWhereItLeads() {
        TravelGate shape = TravelGate.place(W, 0, 64, 0, 0, flat());
        UUID opener = UUID.randomUUID();
        TravelPoints.Point home = new TravelPoints.Point(W, 100.5, 70, 100.5, 90f, 0f);
        TravelGates.Gate gate = new TravelGates.Gate(shape, opener, TravelGates.Kind.HOME, "home", home, 100, 300, 0, TravelGate.Size.DOOR);
        assertSame(home, gate.ends[1].arrival, "walking in at the first end arrives at the home");
        assertNull(gate.ends[1].shape, "the far gate is placed once the home is loaded");
        TravelPoints.Point back = gate.ends[0].arrival;
        assertEquals(0.5, back.x(), 1e-9);
        assertEquals(1.5, back.z(), 1e-9, "one block in front of the gate at z 2");
        assertEquals(64, back.y(), 1e-9);
        assertEquals(180f, back.yaw(), "looking away from the gate");
        assertFalse(Float.isNaN(back.yaw()));
        assertEquals(gate.exit, gate.exitFrame(0), "the first end still shows the home as before");
        gate.ends[1].shape = TravelGate.placeBehind(W, home.x(), home.y(), home.z(), home.yaw(), TravelGate.Size.DOOR, flat());
        Point3 seen = gate.exitFrame(1).global(new Point3(0, 0, .8));
        assertEquals(back.x(), seen.x(), 1e-9);
        assertEquals(back.z(), seen.z(), 1e-9, "the far end shows the place where the way back ends");
        assertEquals(new TravelGates.Side(gate, 0).other(), gate.ends[1]);
    }
}
