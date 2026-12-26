package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.portal.internal.FlatPortals;
import at.esoren.vystormportals.portal.storage.UnlitPortals;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.visual.BlockPosition;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** T-325 in the plugin: a flat portal whose frame broke stays out after the block comes back, until it is lit again. */
class FramesOutTest {
    private static void set(Object target, String name, Object value) throws Exception {
        Field field = PortalsPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test void givenLitFlatPortal_whenAFrameBlockIsBrokenAndPutBack_thenItStaysOutUntilRelit(@TempDir Path dir) throws Exception {
        UUID worldId = UUID.randomUUID();
        FlatPortals.Hole hole = new FlatPortals.Hole(0, 64, 0, 2, 2);
        Map<BlockPosition, Material> blocks = new HashMap<>();
        World world = mock(World.class);
        when(world.getUID()).thenReturn(worldId);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        for (BlockPosition cell : hole.cells()) blocks.put(cell, Material.AIR);
        Server server = mock(Server.class);
        when(server.getWorld(worldId)).thenReturn(world);

        PortalsPlugin plugin = TestCore.mode(CALLS_REAL_METHODS);
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new java.io.File("src/main/resources/config.yml"));
        doReturn(config).when(plugin).getConfig();
        doReturn(Logger.getLogger("frames-test")).when(plugin).getLogger();
        doReturn(server).when(plugin).getServer();
        doReturn(new FlatPortals.Probe() {
            public boolean open(int x, int y, int z) { return blocks.getOrDefault(new BlockPosition(x, y, z), Material.OBSIDIAN) == Material.AIR; }
            public boolean solid(int x, int y, int z) { return !open(x, y, z); }
        }).when(plugin).frameProbe(world);
        Portal flat = new Portal("flat-1", UUID.randomUUID(), hole.frame(worldId), null, true, 0, Set.of(), false, Portal.Shape.FLOOR);
        set(plugin, "portals", Map.of("flat-1", flat));
        set(plugin, "core", TestCore.api());
        for (String field : List.of("views", "pending", "corrections", "cooldown")) set(plugin, field, new HashMap<>());
        set(plugin, "unlit", new UnlitPortals(dir.resolve("unlit.yml"), AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT));

        plugin.checkFrames();
        assertTrue(plugin.active(flat), "intact frame stays lit");

        BlockPosition side = hole.sides().getFirst();
        blocks.put(side, Material.AIR);          // broken (by hand, TNT, a piston: the block is gone)
        plugin.checkFrames();
        blocks.remove(side);                     // and put back
        plugin.checkFrames();
        assertFalse(plugin.active(flat), "a Nether portal does not come back when the frame block is replaced");
        assertFalse(plugin.reachable(flat), "nobody arrives at an out portal");
        assertTrue(new UnlitPortals(dir.resolve("unlit.yml"), AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT).out("flat-1"), "survives a restart");

        Method relight = PortalsPlugin.class.getDeclaredMethod("relight", World.class, FlatPortals.Hole.class);
        relight.setAccessible(true);
        assertTrue((boolean) relight.invoke(plugin, world, hole));
        assertTrue(plugin.active(flat), "lit again with its old name and link");
        assertFalse((boolean) relight.invoke(plugin, world, hole), "a lit portal is not lit twice");
    }
}
