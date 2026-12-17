package at.esoren.vystormportals.nativeportal;

import Vystorm.vystorm_core.visual.BlockPosition;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.Orientable;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class NativePortalsTest {
    @Test void litPortalDetectsBothAxesAndPreservesActualSize() {
        for (Axis axis : List.of(Axis.X, Axis.Z)) {
            Fixture f = new Fixture(); f.fill(axis, 2, 3);
            var portal = NetherSurface.detect(f.world, new BlockPosition(-1, 64, -1));
            assertNotNull(portal); assertEquals(6, portal.cells().size());
            assertEquals(axis, portal.axis()); assertEquals(1, portal.frame().halfWidth());
            assertEquals(3, portal.frame().height()); assertTrue(portal.intact(f.world));
            f.cells.remove(new BlockPosition(-1, 65, -1));
            assertFalse(portal.intact(f.world));
            assertNull(NetherSurface.detect(f.world, new BlockPosition(-1, 64, -1)));
        }
    }

    @Test void matchingUsesTheFullLitOpeningUpToTheVanillaLimit() {
        for (int size : List.of(4, 10, 21)) for (Axis axis : List.of(Axis.X, Axis.Z)) {
            Fixture f = new Fixture();
            f.fill(axis, size, size);
            var portal = NetherSurface.detect(f.world, new BlockPosition(-1, 64, -1));
            assertEquals(size, portal.width());
            assertEquals(size, portal.height());
            assertEquals(axis, portal.axis());
        }
    }

    @Test void largerFrameSearchKeepsSolidBlocksAndCanUseANearbySiteOnEitherAxis() {
        for (Axis axis : List.of(Axis.X, Axis.Z)) {
            Fixture f = new Fixture();
            when(f.world.getMinHeight()).thenReturn(62);
            when(f.world.getLogicalHeight()).thenReturn(9);
            when(f.world.getHighestBlockYAt(anyInt(), anyInt())).thenReturn(67);
            var border = mock(WorldBorder.class);
            when(f.world.getWorldBorder()).thenReturn(border);
            when(border.isInside(any(Location.class))).thenReturn(true);
            // One supported strip with a chest blocking the initial site.
            for (int i = -1; i <= 4; i++) {
                f.solid.add(new BlockPosition(axis == Axis.X ? i : 0, 62, axis == Axis.Z ? i : 0));
                f.solid.add(new BlockPosition(axis == Axis.X ? i : 1, 62, axis == Axis.Z ? i : 1));
            }
            f.solid.add(new BlockPosition(0, 67, 0));
            var frame = new MatchedNetherPortal(axis, 4, 5);
            assertNull(frame.find(f.world, 0, 64, 0, 0));
            assertEquals(new BlockPosition(axis == Axis.Z ? 1 : 0, 64, axis == Axis.X ? 1 : 0),
                    frame.find(f.world, 0, 64, 0, 1).origin());
        }
    }

    @Test void unloadedOrOversizedPortalNeverForcesChunks() {
        Fixture f = new Fixture(); f.fill(Axis.X, 22, 3);
        assertNull(NetherSurface.detect(f.world, new BlockPosition(-1, 64, -1)));
        when(f.world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        clearInvocations(f.world);
        assertNull(NetherSurface.detect(f.world, new BlockPosition(-1, 64, -1)));
        verify(f.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        verify(f.world, never()).getChunkAt(anyInt(), anyInt());
    }

    @Test void placementStagesOnlyTheRimAndOpeningAndHonoursCancellation() {
        for (Axis axis : List.of(Axis.X, Axis.Z)) {
            Fixture f = new Fixture();
            f.fill(axis, 4, 5);
            var source = NetherSurface.detect(f.world, new BlockPosition(-1, 64, -1));
            var target = mock(World.class);
            var border = mock(WorldBorder.class);
            when(target.getWorldBorder()).thenReturn(border);
            when(border.isInside(any(Location.class))).thenReturn(true);
            var actor = mock(org.bukkit.entity.Player.class, RETURNS_DEEP_STUBS);
            var data = mock(Orientable.class);
            when(actor.getServer().createBlockData(Material.NETHER_PORTAL)).thenReturn(data);
            Map<BlockPosition, org.bukkit.block.BlockState> states = new HashMap<>();
            Block air = mock(Block.class), ground = mock(Block.class);
            when(air.isEmpty()).thenReturn(true);
            when(ground.isSolid()).thenReturn(true);
            when(target.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            when(target.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
                BlockPosition p = new BlockPosition(call.getArgument(0), call.getArgument(1), call.getArgument(2));
                if (p.y() == 62) return ground;
                var state = states.computeIfAbsent(p, unused -> mock(org.bukkit.block.BlockState.class));
                doReturn(state).when(air).getState();
                return air;
            });
            var site = new MatchedNetherPortal.Site(new BlockPosition(0, 64, 0), false);
            var frame = new MatchedNetherPortal(axis, source.width(), source.height());
            assertTrue(frame.place(target, site, actor));
            verify(data).setAxis(axis);
            assertEquals(42, states.size());
            for (int u = -1; u <= 4; u++) for (int v = -1; v <= 5; v++) {
                var state = states.get(new BlockPosition(axis == Axis.X ? u : 0, 64 + v, axis == Axis.Z ? u : 0));
                if (u == -1 || u == 4 || v == -1 || v == 5) verify(state).setType(Material.OBSIDIAN);
                else verify(state).setBlockData(data);
                verify(state).update(true, false);
            }
            var manager = actor.getServer().getPluginManager();
            doAnswer(call -> {
                var event = call.getArgument(0, org.bukkit.event.world.PortalCreateEvent.class);
                assertEquals(org.bukkit.event.world.PortalCreateEvent.CreateReason.NETHER_PAIR, event.getReason());
                assertSame(actor, event.getEntity());
                event.setCancelled(true);
                return null;
            }).when(manager).callEvent(any());
            assertFalse(frame.place(target, site, actor));
            for (var state : states.values()) verify(state, times(1)).update(true, false);
        }
    }

    @Test void narrowCaveOnlyFitsVanillaSizeAndForcedPlatformOnlyUsesSourceFluidsForObsidian() {
        var world = mock(World.class);
        var border = mock(WorldBorder.class);
        when(world.getWorldBorder()).thenReturn(border);
        when(border.isInside(any(Location.class))).thenReturn(true);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getMaxHeight()).thenReturn(128);
        when(world.getLogicalHeight()).thenReturn(128);
        when(world.getHighestBlockYAt(0, 0)).thenReturn(62);
        var ground = mock(Block.class);
        var air = mock(Block.class);
        var water = mock(Block.class);
        when(ground.isSolid()).thenReturn(true);
        when(air.isEmpty()).thenReturn(true);
        when(water.isReplaceable()).thenReturn(true);
        when(water.isLiquid()).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            int x = call.getArgument(0), y = call.getArgument(1);
            return x > 2 || y <= 62 ? ground : air;
        });
        var large = new MatchedNetherPortal(Axis.X, 4, 5);
        assertNull(large.find(world, 0, 64, 0, 0));
        var small = new MatchedNetherPortal(Axis.X, 2, 3).find(world, 0, 64, 0, 0);
        assertEquals(new MatchedNetherPortal.Site(new BlockPosition(0, 64, 0), false), small);

        doReturn(air).when(world).getBlockAt(anyInt(), anyInt(), anyInt());
        doReturn(water).when(world).getBlockAt(0, 69, 0);
        var fluid = mock(io.papermc.paper.block.fluid.FluidData.class);
        when(world.getFluidData(anyInt(), anyInt(), anyInt())).thenReturn(fluid);
        when(fluid.getLevel()).thenReturn(8);
        when(fluid.isSource()).thenReturn(true);
        assertTrue(large.find(world, 0, 70, 0, 0).platform());
        when(fluid.isSource()).thenReturn(false);
        assertNull(large.find(world, 0, 70, 0, 0));
        when(fluid.isSource()).thenReturn(true);
        doReturn(water).when(world).getBlockAt(0, 70, 0);
        assertNull(large.find(world, 0, 70, 0, 0));
    }

    public record Position(int getX, int getY, int getZ) {}
    public static class Rectangle { public Position minCorner = new Position(3, 65, 7); }
    public static class Forcer {
        public Optional<Position> findClosestPortalPosition(Position at, Object border, int radius) { return Optional.empty(); }
        public Optional<Rectangle> createPortal(Position at, Axis axis, Object entity, int radius) { return Optional.empty(); }
    }
    public interface Actor extends org.bukkit.entity.Player { Object getHandle(); }

    @Test void existingCounterpartWinsAndOnlySwitchOffUsesUncheckedVanillaCreation() throws Exception {
        Fixture f = new Fixture();
        f.fill(Axis.Z, 4, 5);
        var source = NetherSurface.detect(f.world, new BlockPosition(-1, 64, -1));
        var target = mock(World.class);
        var forcer = mock(Forcer.class);
        var actor = mock(Actor.class);
        var logger = mock(java.util.logging.Logger.class);
        var at = new Position(0, 64, 0);
        var plan = new NativePortalAccess.Plan(target, null, at, null, forcer, 0, 0, 16, 0);
        var access = new NativePortalAccess(null);
        when(forcer.findClosestPortalPosition(at, null, 16)).thenReturn(Optional.of(at));
        assertEquals(new BlockPosition(0, 64, 0), access.resolve(plan, source, actor, true, true, logger));
        verifyNoInteractions(target, actor, logger);

        when(forcer.findClosestPortalPosition(at, null, 16)).thenReturn(Optional.empty());
        when(forcer.createPortal(at, Axis.Z, null, 0)).thenReturn(Optional.of(new Rectangle()));
        assertEquals(new BlockPosition(3, 65, 7), access.resolve(plan, source, actor, true, false, logger));
        verifyNoInteractions(target, logger);
        assertNull(access.resolve(plan, source, actor, true, true, logger));
        verify(forcer, times(1)).createPortal(at, Axis.Z, null, 0);
        verify(logger).fine(contains("4x5"));
    }

    @Test void preparationAreaIsBoundedAndIncludesNegativeCoordinateBorders() {
        var chunks = PortalPreparation.area(-1, -1, 128);
        assertEquals(361, chunks.size());
        assertTrue(chunks.contains(new PortalPreparation.ChunkKey(-10, -10)));
        assertTrue(chunks.contains(new PortalPreparation.ChunkKey(8, 8)));
        assertThrows(IllegalArgumentException.class, () -> PortalPreparation.area(0, 0, 129));
    }

    @Test void dimensionFamiliesAndExplicitWorldLinksDoNotPickUnrelatedWorlds() {
        World source = world("survival", World.Environment.NORMAL);
        World nether = world("survival_nether", World.Environment.NETHER);
        World other = world("creative_nether", World.Environment.NETHER);
        assertSame(nether, NativeWorlds.destination(source, World.Environment.NETHER, List.of(other, nether), null));
        assertSame(other, NativeWorlds.destination(source, World.Environment.NETHER, List.of(other, nether), "creative_nether"));
        assertNull(NativeWorlds.destination(source, World.Environment.NETHER, List.of(other), null));
        assertNull(NativeWorlds.destination(source, World.Environment.NETHER, List.of(nether), "missing"));
    }

    @Test void endPlatformPreparationRejectsPlayerBlocksAndUnloadedChunks() {
        Fixture f = new Fixture(); when(f.world.getEnvironment()).thenReturn(World.Environment.THE_END);
        assertTrue(EndArrivalPlatform.emptyAndLoaded(f.world));
        f.solid.add(new BlockPosition(100, 49, 0));
        assertFalse(EndArrivalPlatform.emptyAndLoaded(f.world));
        f.solid.clear(); when(f.world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        clearInvocations(f.world);
        assertFalse(EndArrivalPlatform.emptyAndLoaded(f.world));
        verify(f.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    static World world(String name, World.Environment environment) {
        World world = mock(World.class);
        when(world.getName()).thenReturn(name); when(world.getEnvironment()).thenReturn(environment);
        when(world.getKey()).thenReturn(new NamespacedKey("test", name)); return world;
    }

    private static final class Fixture {
        final World world = mock(World.class);
        final Map<BlockPosition, Axis> cells = new HashMap<>();
        final Set<BlockPosition> solid = new HashSet<>();
        Fixture() {
            when(world.getUID()).thenReturn(UUID.randomUUID());
            when(world.getMinHeight()).thenReturn(-64); when(world.getMaxHeight()).thenReturn(320);
            when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
                BlockPosition p = new BlockPosition(call.getArgument(0), call.getArgument(1), call.getArgument(2));
                Block block = mock(Block.class); Axis axis = cells.get(p);
                when(block.getType()).thenReturn(axis == null ? solid.contains(p) ? Material.STONE : Material.AIR : Material.NETHER_PORTAL);
                when(block.isEmpty()).thenReturn(axis == null && !solid.contains(p));
                when(block.isSolid()).thenReturn(solid.contains(p));
                when(block.isReplaceable()).thenReturn(axis == null && !solid.contains(p));
                if (axis != null) { Orientable data = mock(Orientable.class); when(data.getAxis()).thenReturn(axis); when(block.getBlockData()).thenReturn(data); }
                return block;
            });
        }
        void fill(Axis axis, int width, int height) {
            for (int x = 0; x < width; x++) for (int y = 0; y < height; y++)
                cells.put(new BlockPosition(-1 + (axis == Axis.X ? x : 0), 64 + y, -1 + (axis == Axis.Z ? x : 0)), axis);
        }
    }
}
