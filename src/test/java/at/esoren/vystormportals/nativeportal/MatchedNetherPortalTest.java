package at.esoren.vystormportals.nativeportal;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MatchedNetherPortalTest {
    @Test void spigotOnlyAllowsAFluidSourceInThePlatform() {
        World world = mock(World.class);
        Block block = mock(Block.class);
        Levelled water = mock(Levelled.class);
        when(world.getBlockAt(1, 2, 3)).thenReturn(block);
        when(block.isReplaceable()).thenThrow(new NoSuchMethodError());
        when(block.isLiquid()).thenReturn(true);
        when(block.getBlockData()).thenReturn(water);
        when(water.getLevel()).thenReturn(0);
        assertFalse(MatchedNetherPortal.available(world, 1, 2, 3, false));
        assertTrue(MatchedNetherPortal.available(world, 1, 2, 3, true));
        when(water.getLevel()).thenReturn(1);
        assertFalse(MatchedNetherPortal.available(world, 1, 2, 3, true));
    }
}
