package at.esoren.vystormportals;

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

class PortalFlagsTest {
    @TempDir Path folder;

    @Test void missingCapabilityAllowsEveryCheckWithoutAccessingTheAreaApi() {
        API core = mock(API.class);
        try (var api = mockStatic(CoreApi.class)) {
            PortalFlags flags = PortalFlags.register(core, null, null);
            api.verify(() -> CoreApi.has("area-flags"));
            for (var key : PortalFlags.Key.values()) {
                assertTrue(flags.allowed(key, null, null, true));
                assertTrue(flags.allowed(key, null, null, false));
            }
            verifyNoInteractions(core);
        }
    }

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

    @Test void crossingItemChecksOnlyTheEntranceAndDoesNotStartTransferOnDenial() {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        plugin.flags = mock(PortalFlags.class);
        World world = mock(World.class);
        UUID id = UUID.randomUUID(), owner = UUID.randomUUID();
        when(world.getUID()).thenReturn(id);
        Portal source = new Portal("a", owner, new ViewFrame(id, new Point3(.5,64,.5),0,1.5,3),"b",true,0);
        Portal target = new Portal("b", owner, new ViewFrame(UUID.randomUUID(), new Point3(20,64,.5),0,1.5,3),"a",true,0);
        when(plugin.destination(source)).thenReturn(target);
        when(plugin.routeOpen(source, target)).thenReturn(true);
        when(plugin.active(source)).thenReturn(true);
        when(plugin.reachable(target)).thenReturn(true);
        Item item = mock(Item.class);
        when(item.getUniqueId()).thenReturn(UUID.randomUUID());
        when(item.getLocation()).thenReturn(new Location(world,.5,64,.8), new Location(world,.5,64,.2));
        when(world.isChunkLoaded(0,0)).thenReturn(true);
        when(world.getNearbyEntities(any(BoundingBox.class))).thenReturn(List.of(item));
        EntityTravel travel = new EntityTravel(plugin, EntityTravel.Options.read(new YamlConfiguration()));
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld(id)).thenReturn(world);
            travel.tick(1, List.of(source));
            verifyNoInteractions(plugin.flags);
            travel.tick(2, List.of(source));
            verify(plugin.flags).allowed(PortalFlags.Key.ENTITIES, null, new Location(world,.5,64,.5), false);
            bukkit.verify(() -> Bukkit.getWorld(target.frame().world()), never());
        }
    }
}
