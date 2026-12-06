package at.esoren.vystormportals;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.plugin.Plugin;

final class LiteMode implements Listener {
    static final String NOTICE = "Running in Lite mode. Install Vystorm Core for menus, settings and more: "
            + "https://www.spigotmc.org/resources/vystorm-core.139848/";

    void enable(Plugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getLogger().info(NOTICE);
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        if (event.getPlayer().isOp()) event.getPlayer().sendMessage(NOTICE);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void use(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (event.getHand() != EquipmentSlot.HAND || !player.isSneaking()
                || !(event.getRightClicked() instanceof ItemFrame frame)
                || !player.hasPermission("vystormportals.use")) return;
        ItemStack item = frame.getItem();
        if (item.getType() != Material.COMPASS || !(item.getItemMeta() instanceof CompassMeta compass)
                || !compass.hasLodestone()) return;
        event.setCancelled(true);
        Location to = arrival(compass.getLodestone());
        if (to == null) {
            player.sendMessage("The destination needs a lodestone with two clear blocks above it.");
            return;
        }
        Location from = player.getLocation();
        to.setYaw(from.getYaw());
        to.setPitch(from.getPitch());
        player.teleport(to);
    }

    static Location arrival(Location target) {
        if (target == null || !target.isWorldLoaded()) return null;
        World world = target.getWorld();
        int x = target.getBlockX(), y = target.getBlockY(), z = target.getBlockZ();
        Location to = new Location(world, x + 0.5, y + 1, z + 0.5);
        if (y < world.getMinHeight() || y >= world.getMaxHeight() - 2
                || !world.getWorldBorder().isInside(to) || world.getBlockAt(x, y, z).getType() != Material.LODESTONE
                || !world.getBlockAt(x, y + 1, z).isEmpty() || !world.getBlockAt(x, y + 2, z).isEmpty()) return null;
        return to;
    }
}
