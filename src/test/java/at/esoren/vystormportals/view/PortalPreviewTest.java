package at.esoren.vystormportals.view;

import at.esoren.vystormportals.portal.TestCore;
import at.esoren.vystormportals.portal.internal.PortalBorder;
import at.esoren.vystormportals.view.internal.StableView;

import Vystorm.vystorm_core.visual.*;
import Vystorm.vystorm_core.packet.ClientBiomes;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.block.data.BlockData;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PortalPreviewTest {
    /** A loaded world stand-in whose every block is {@code data} (and an own biome); {@code reads} counts block reads. */
    private static org.bukkit.World world(UUID id, BlockData data, int[] reads) {
        org.bukkit.World world = mock(org.bukkit.World.class);
        when(world.getUID()).thenReturn(id);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        org.bukkit.block.Block block = mock(org.bukkit.block.Block.class);
        when(block.getBlockData()).thenAnswer(i -> { reads[0]++; return data; });
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(block);
        return world;
    }

    private static BlockData block(Material material) {
        BlockData data = mock(BlockData.class);
        when(data.getMaterial()).thenReturn(material);
        when(data.clone()).thenReturn(data);
        return data;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<BlockPosition, BlockData>> sent(BlockView view, int times) {
        org.mockito.ArgumentCaptor<Map<BlockPosition, BlockData>> c = org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(view, times(times)).replacePrioritized(c.capture(), eq(512));
        return c.getAllValues();
    }

    @Test void stationaryViewDrainsEveryTickButDoesNotResampleUnchangedTerrainEveryTick() {
        Plugin owner = mock(Plugin.class); Player player = mock(Player.class); BlockView view = mock(BlockView.class);
        UUID here = UUID.randomUUID(), there = UUID.randomUUID();
        var source = new HorizontalFrame(here, new Point3(0, 64.75, 0), 1, 1);
        var target = new HorizontalFrame(there, new Point3(100, 64.75, 0), 1, 1);
        var eye = new Point3(0, 66, 0);
        var opening = Set.of(new BlockPosition(-1, 64, -1), new BlockPosition(0, 64, -1), new BlockPosition(-1, 64, 0), new BlockPosition(0, 64, 0));
        int[] reads = {0};
        BlockData data = block(Material.STONE);
        org.bukkit.World own = world(here, data, new int[1]), destination = world(there, data, reads);
        when(player.getWorld()).thenReturn(own);
        BlockData concrete = mock(BlockData.class);
        try (var visuals = mockStatic(Visuals.class); var biomes = mockStatic(ClientBiomes.class); var bukkit = mockStatic(Bukkit.class)) {
            visuals.when(() -> Visuals.open(owner, player)).thenReturn(view);
            bukkit.when(() -> Bukkit.getWorld(there)).thenReturn(destination);
            bukkit.when(() -> Bukkit.createBlockData(Material.BLACK_CONCRETE)).thenReturn(concrete);
            BlockData air = block(Material.AIR);
            bukkit.when(() -> Bukkit.createBlockData(Material.AIR)).thenReturn(air);
            PortalPreview preview = new PortalPreview(TestCore.api(), owner, player);
            assertTrue(preview.horizontal(source, target, eye, opening, 1));
            int first = reads[0];
            assertTrue(first > 0);
            assertTrue(preview.horizontal(source, target, eye, opening, 2));
            assertEquals(first, reads[0], "same eye, no refresh due: nothing is read again");
            assertTrue(preview.horizontal(source, target, eye, opening, 11));
            assertEquals(2 * first, reads[0], "the refresh reads the copied blocks again");
            List<Map<BlockPosition, BlockData>> all = sent(view, 3);
            assertEquals(all.get(0), all.get(1));
            assertEquals(all.get(0), all.get(2));
            assertTrue(all.get(0).keySet().containsAll(opening));
            PortalBorder.horizontal(opening).forEach(p -> assertSame(concrete, all.get(0).get(p)));
            preview.close(); verify(view).close(); biomes.verify(() -> ClientBiomes.clearProjection(owner, player));
        }
    }

    /** 1.28.1/1.28.2: with a shell block the upright view also sends the dark shell, inside Core's limit and never on the viewer. */
    @Test void givenAShellBlock_whenAnUprightViewSamples_thenTheShellClosesItOutsideTheViewersBody() {
        Plugin owner = mock(Plugin.class); Player player = mock(Player.class); BlockView view = mock(BlockView.class);
        UUID here = UUID.randomUUID(), there = UUID.randomUUID();
        var entrance = new ViewFrame(here, new Point3(.5, 64, .5), 0, 1.5, 3);
        var exit = new ViewFrame(there, new Point3(100.5, 64, .5), 2, 1.5, 3);
        var eye = new Point3(.5, 65.62, 1.1);
        BlockData data = block(Material.STONE);
        org.bukkit.World own = world(here, data, new int[1]), destination = world(there, data, new int[1]);
        when(player.getWorld()).thenReturn(own);
        // a body that reaches into the first layer behind the plane (leaning through): those cells must stay real
        var body = new org.bukkit.util.BoundingBox(.2, 64, -.6, .8, 65.8, 0);
        when(player.getBoundingBox()).thenReturn(body);
        BlockData concrete = mock(BlockData.class), dark = mock(BlockData.class);
        try (var visuals = mockStatic(Visuals.class); var biomes = mockStatic(ClientBiomes.class); var bukkit = mockStatic(Bukkit.class)) {
            visuals.when(() -> Visuals.open(owner, player)).thenReturn(view);
            bukkit.when(() -> Bukkit.getWorld(there)).thenReturn(destination);
            bukkit.when(() -> Bukkit.createBlockData(Material.BLACK_CONCRETE)).thenReturn(concrete);
            bukkit.when(() -> Bukkit.createBlockData(Material.BLACK_WOOL)).thenReturn(dark);
            BlockData air = block(Material.AIR);
            bukkit.when(() -> Bukkit.createBlockData(Material.AIR)).thenReturn(air);
            PortalPreview preview = new PortalPreview(TestCore.api(), owner, player, Material.BLACK_CONCRETE, () -> Material.BLACK_WOOL);
            preview.upright(entrance, exit, eye, Set.of(), 1);
            Map<BlockPosition, BlockData> desired = sent(view, 1).getFirst();
            assertTrue(desired.size() <= 4096);
            StableView lattice = StableView.upright(entrance, 8, 16, 4096 - PortalBorder.upright(entrance, Set.of()).size(), true);
            long shell = desired.values().stream().filter(d -> d == dark).count();
            assertTrue(shell > 100, "shell cells: " + shell);
            for (var e : desired.entrySet()) {
                if (e.getValue() == concrete) continue;   // the rim lies in the opening plane, as before
                assertFalse(PortalPreview.inside(body, e.getKey()), "not in the viewer: " + e.getKey());
                assertTrue(e.getKey().z() < 0, "behind the opening plane: " + e.getKey());
                // the shell sits only on the ring and the back wall; everything else is the copied destination
                assertEquals(lattice.shell(e.getKey()), e.getValue() == dark, e.getKey().toString());
                if (e.getValue() != dark) assertSame(data, e.getValue());
            }
            assertSame(data, desired.get(new BlockPosition(0, 65, -2)));
            assertNull(desired.get(new BlockPosition(0, 65, -1)), "the cell the viewer leans into");
            assertSame(dark, desired.get(new BlockPosition(0, 65, -lattice.depth())), "the back wall");
            PortalBorder.upright(entrance, Set.of()).forEach(p -> assertSame(concrete, desired.get(p), p.toString()));
            preview.close(); verify(view).close();
        }
    }

    /** 1.28.2: a head turn changes nothing; a small step keeps every shown cell with its block (no flips, no moving wall). */
    @Test void givenASmallStep_whenTheViewSamplesAgain_thenEveryShownCellKeepsItsBlock() {
        Plugin owner = mock(Plugin.class); Player player = mock(Player.class); BlockView view = mock(BlockView.class);
        UUID here = UUID.randomUUID(), there = UUID.randomUUID();
        var entrance = new ViewFrame(here, new Point3(.5, 64, .5), 0, 1.5, 3);
        var exit = new ViewFrame(there, new Point3(100.5, 64, .5), 2, 1.5, 3);
        BlockData data = block(Material.STONE);
        org.bukkit.World own = world(here, data, new int[1]), destination = world(there, data, new int[1]);
        when(player.getWorld()).thenReturn(own);
        try (var visuals = mockStatic(Visuals.class); var biomes = mockStatic(ClientBiomes.class); var bukkit = mockStatic(Bukkit.class)) {
            visuals.when(() -> Visuals.open(owner, player)).thenReturn(view);
            bukkit.when(() -> Bukkit.getWorld(there)).thenReturn(destination);
            Map<Material, BlockData> made = new HashMap<>();
            bukkit.when(() -> Bukkit.createBlockData(any(Material.class))).thenAnswer(i -> made.computeIfAbsent(i.getArgument(0), m -> block(m)));
            PortalPreview preview = new PortalPreview(TestCore.api(), owner, player, Material.BLACK_CONCRETE, () -> Material.BLACK_CONCRETE);
            Point3 eye = new Point3(.5, 65.62, 4.5);
            preview.upright(entrance, exit, eye, Set.of(), 1);
            preview.upright(entrance, exit, eye, Set.of(), 2);   // head turn: the eye does not move
            for (int i = 1; i <= 8; i++) preview.upright(entrance, exit, new Point3(.5 + .05 * i, 65.62, 4.5 - .03 * i), Set.of(), 2 + i);
            List<Map<BlockPosition, BlockData>> all = sent(view, 10);
            assertEquals(all.get(0), all.get(1));
            for (int i = 1; i < all.size(); i++) {
                Map<BlockPosition, BlockData> before = all.get(i - 1), now = all.get(i);
                for (var e : before.entrySet()) assertEquals(e.getValue(), now.get(e.getKey()), "cell " + e.getKey() + " changed at step " + i);
            }
        }
    }

    @Test void movementPrioritizesTheNewlyVisibleSideAndKeepsApertureFirst() {
        var left = new BlockPosition(-3, 64, -2);
        var right = new BlockPosition(3, 64, -2);
        var opening = new BlockPosition(0, 64, 0);
        var data = mock(BlockData.class);
        var blocks = Map.of(left, data, right, data, opening, data);
        assertEquals(List.of(opening, left, right), new ArrayList<>(PortalPreview.prioritize(
                blocks, Set.of(opening), new Point3(-4, 65, 3)).keySet()));
        assertEquals(List.of(opening, right, left), new ArrayList<>(PortalPreview.prioritize(
                blocks, Set.of(opening), new Point3(4, 65, 3)).keySet()));
    }

    /**
     * Folia (2026-12, bot test): a travel gate breaking down on the global thread closed its viewers' windows there,
     * and closing reads the world around the viewer. The close must go to the viewer's thread; the window counts as
     * closed at once and draws nothing more, and a second close queues nothing.
     */
    @Test void givenAViewerOnAnotherThread_whenTheWindowCloses_thenTheRestoreRunsOnHisThreadOnly() {
        Plugin owner = mock(Plugin.class); Player player = mock(Player.class); BlockView view = mock(BlockView.class);
        UUID here = UUID.randomUUID();
        var source = new HorizontalFrame(here, new Point3(0, 64.75, 0), 1, 1);
        org.bukkit.World own = world(here, block(Material.STONE), new int[1]);
        when(player.getWorld()).thenReturn(own);
        List<Runnable> queued = new ArrayList<>();
        List<Player> on = new ArrayList<>();
        try (var visuals = mockStatic(Visuals.class); var biomes = mockStatic(ClientBiomes.class)) {
            visuals.when(() -> Visuals.open(owner, player)).thenReturn(view);
            PortalPreview preview = new PortalPreview(TestCore.api(), owner, player, null, () -> null, PortalPreview.LIVE,
                    (viewer, work) -> { on.add(viewer); queued.add(work); });
            preview.close();
            verify(view, never()).close();
            biomes.verify(() -> ClientBiomes.clearProjection(owner, player), never());
            assertTrue(preview.isClosed(), "closed for the caller at once");
            assertFalse(preview.horizontal(source, source, new Point3(0, 66, 0), Set.of(new BlockPosition(0, 64, 0)), 1));
            verify(view, never()).replacePrioritized(any(), anyInt());
            preview.close();
            assertEquals(List.of(player), on, "one close, for this viewer");
            queued.getFirst().run();
            verify(view).close();
            biomes.verify(() -> ClientBiomes.clearProjection(owner, player));
        }
    }
}
