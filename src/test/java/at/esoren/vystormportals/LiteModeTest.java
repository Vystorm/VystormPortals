package at.esoren.vystormportals;

import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiteModeTest {
    @Test void entryPointEnablesWithNoCoreOnClasspath() throws Exception {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("Vystorm.vystorm_core.API"));
        PluginDescriptionFile descriptor;
        try (var stream = LiteModeTest.class.getResourceAsStream("/plugin.yml")) {
            descriptor = new PluginDescriptionFile(stream);
        }
        assertTrue(descriptor.getSoftDepend().contains("vystorm_core"));
        assertFalse(descriptor.getDepend().contains("vystorm_core"));
        Class<?> main = Class.forName(descriptor.getMain());
        JavaPlugin plugin = (JavaPlugin) mock(main, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        PluginManager manager = mock(PluginManager.class);
        doReturn(server).when(plugin).getServer();
        Logger log = mock(Logger.class);
        doReturn(log).when(plugin).getLogger();
        when(server.getPluginManager()).thenReturn(manager);
        plugin.onEnable();
        verify(manager).registerEvents(isA(LiteMode.class), same(plugin));
        verify(log).info(LiteMode.NOTICE);
        plugin.onDisable();

        Plugin oldCore = mock(Plugin.class);
        when(manager.getPlugin("vystorm_core")).thenReturn(oldCore);
        when(oldCore.isEnabled()).thenReturn(true);
        when(oldCore.getDescription()).thenReturn(new PluginDescriptionFile("vystorm_core", "0.65.9", "example.OldCore"));
        plugin.onEnable();
        verify(manager, times(2)).registerEvents(isA(LiteMode.class), same(plugin));
        plugin.onDisable();
    }

    @Test void coreVersionUsesNumericComponentsAndAcceptsReleaseLabels() {
        assertFalse(PortalsBootstrap.compatible("0.9.9"));
        assertFalse(PortalsBootstrap.compatible("unknown"));
        assertTrue(PortalsBootstrap.compatible("0.66.0-Vystorm-Core-26.2"));
        assertTrue(PortalsBootstrap.compatible("1.0.0"));
    }

    @Test void arrivalNeedsAnIntactLodestoneWithTwoClearBlocks() {
        World world = mock(World.class);
        WorldBorder border = mock(WorldBorder.class);
        when(world.getWorldBorder()).thenReturn(border);
        when(border.isInside(any())).thenReturn(true);
        when(world.getMaxHeight()).thenReturn(320);
        Block base = mock(Block.class), feet = mock(Block.class), head = mock(Block.class);
        when(world.getBlockAt(4, 70, -5)).thenReturn(base);
        when(world.getBlockAt(4, 71, -5)).thenReturn(feet);
        when(world.getBlockAt(4, 72, -5)).thenReturn(head);
        when(base.getType()).thenReturn(Material.LODESTONE);
        when(feet.isEmpty()).thenReturn(true);
        when(head.isEmpty()).thenReturn(true);
        UUID worldId = UUID.randomUUID();
        when(world.getUID()).thenReturn(worldId);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld(worldId)).thenReturn(world);
            Location destination = new Location(world, 4, 70, -5);
            assertEquals(new Location(world, 4.5, 71, -4.5), LiteMode.arrival(destination));

            Player player = mock(Player.class);
            ItemFrame frame = mock(ItemFrame.class);
            ItemStack item = mock(ItemStack.class);
            CompassMeta compass = mock(CompassMeta.class);
            when(frame.getItem()).thenReturn(item);
            when(item.getType()).thenReturn(Material.COMPASS);
            when(item.getItemMeta()).thenReturn(compass);
            when(compass.hasLodestone()).thenReturn(true);
            when(compass.getLodestone()).thenReturn(destination);
            when(player.isSneaking()).thenReturn(true);
            when(player.getLocation()).thenReturn(new Location(world, 50, 75, 4, 90, 12));
            var event = new PlayerInteractEntityEvent(player, frame, EquipmentSlot.HAND);
            LiteMode lite = new LiteMode();
            lite.use(event);
            assertFalse(event.isCancelled());
            verify(player, never()).teleport(any(Location.class));
            when(player.hasPermission("vystormportals.use")).thenReturn(true);
            lite.use(event);
            assertTrue(event.isCancelled());
            verify(player).teleport(new Location(world, 4.5, 71, -4.5, 90, 12));

            when(head.isEmpty()).thenReturn(false);
            assertNull(LiteMode.arrival(destination));
            when(head.isEmpty()).thenReturn(true);
            when(base.getType()).thenReturn(Material.STONE);
            assertNull(LiteMode.arrival(destination));
        }
    }

    @Test void onlyOperatorsReceiveTheJoinNotice() {
        Player player = mock(Player.class);
        PlayerJoinEvent join = mock(PlayerJoinEvent.class);
        when(join.getPlayer()).thenReturn(player);
        LiteMode lite = new LiteMode();
        lite.join(join);
        verify(player, never()).sendMessage(LiteMode.NOTICE);
        when(player.isOp()).thenReturn(true);
        lite.join(join);
        verify(player).sendMessage(LiteMode.NOTICE);
    }
}
