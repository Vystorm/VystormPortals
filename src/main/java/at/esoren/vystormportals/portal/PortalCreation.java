package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.internal.DoorPortals;
import at.esoren.vystormportals.portal.internal.FlatPortals;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Validates build access and pairs newly lit flat and door portals. Server thread only. */
final class PortalCreation {
    private final PortalsPlugin runtime;

    PortalCreation(PortalsPlugin runtime) { this.runtime = runtime; }

    /** The closed hole the player looks into: at the top face of its bottom block (looking down) or the bottom face of the block above (looking up). */
    FlatPortals.Hole lookedAtHole(Player player) {
        org.bukkit.util.RayTraceResult hit;
        try { hit = player.rayTraceBlocks(6); } catch (RuntimeException noTrace) { return null; }
        if (hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() == null) return null;
        org.bukkit.block.BlockFace face = hit.getHitBlockFace();
        if (face != org.bukkit.block.BlockFace.UP && face != org.bukkit.block.BlockFace.DOWN) return null;
        org.bukkit.block.Block cell = hit.getHitBlock().getRelative(face);
        FlatPortals.Probe probe = PortalFrames.flatProbe(player.getWorld());
        FlatPortals.Hole hole = FlatPortals.detect(cell.getX(), cell.getY(), cell.getZ(), probe);
        if (hole == null || !FlatPortals.standalone(hole, face == org.bukkit.block.BlockFace.UP, probe)) return null;
        Location feet = player.getLocation();
        if (feet.getBlockY() == hole.y() && hole.inside(feet.getX(), feet.getZ())) return null;   // never a hole you stand in
        if (!mayBuild(player, hit.getHitBlock())) throw new PortalInputException("protected", "You may not build here");
        return hole;
    }

    /**
     * Review fix: whether the player may build at a block, asked the way protection plugins answer it: a right click on
     * the block (claims and regions deny it there). The test event is handed to the other plugins only; nothing in the
     * world changes.
     */
    boolean mayBuild(Player player, org.bukkit.block.Block block) {
        if (player.hasPermission("vystormportals.admin")) return true;
        PlayerInteractEvent probe = new PlayerInteractEvent(player, org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, null, block, org.bukkit.block.BlockFace.UP);
        try { runtime.getServer().getPluginManager().callEvent(probe); }
        catch (RuntimeException failure) { runtime.getLogger().fine("Build check failed: " + failure); return false; }
        return probe.useInteractedBlock() != Event.Result.DENY;
    }

    /**
     * Whether a portal can be arrived at now: flat and door portals need their part switched on, a flat portal its
     * hole open, a door portal its door still there (open or closed: you come out beside it).
     */
    boolean reachable(Portal portal) {
        if (portal.shape() != Portal.Shape.UPRIGHT && runtime.unlit != null && runtime.unlit.out(portal.id())) return false;
        return switch (portal.shape()) {
            case UPRIGHT -> true;
            case FLOOR, CEILING -> runtime.active(portal);
            case DOOR -> {
                World world = PortalSwitches.doors(runtime.getConfig()) ? runtime.getServer().getWorld(portal.frame().world()) : null;
                if (world != null && !runtime.regions().owns(PortalFrames.place(world, portal)))
                    yield runtime.frames.elsewhere("intact:" + portal.id(), portal, world, () -> DoorPortals.intact(portal.frame(), PortalFrames.doorProbe(world)));
                yield world != null && DoorPortals.intact(portal.frame(), PortalFrames.doorProbe(world));
            }
        };
    }

    /** A new flat portal of the hole: a floor portal when looked into from above, a ceiling portal from below. */
    Portal flatPortal(String id, Player player, FlatPortals.Hole hole) {
        for (Portal other : runtime.portals.values())
            if (other.flat() && other.frame().world().equals(player.getWorld().getUID()) && FlatPortals.Hole.of(other.frame()).equals(hole))
                throw new PortalInputException("flat-taken", "That hole is already portal " + other.id(), other.id());
        boolean floor = player.getEyeLocation().getY() > hole.y() + FlatPortals.PLANE;
        return new Portal(id, player.getUniqueId(), hole.frame(player.getWorld().getUID()), null, true, 0, Set.of(), false,
                floor ? Portal.Shape.FLOOR : Portal.Shape.CEILING);
    }

    /** The player's last new unlinked flat or door portal of the last ten minutes, to link a new one with. */
    private record Pairing(String id, long until) {}
    private final Map<UUID, Pairing> pairing = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Pairs a new flat or door portal: when the player made another one of the same kind in the last ten minutes that
     * is still unlinked, returns its id. The caller records the pairing after saving.
     */
    String partner(Player player, boolean door) {
        Pairing last = pairing.get(player.getUniqueId());
        Portal other = last == null ? null : runtime.portals.get(last.id());
        if (other != null && System.currentTimeMillis() < last.until() && other.target() == null
                && other.owner().equals(player.getUniqueId()) && (other.shape() == Portal.Shape.DOOR) == door) return other.id();
        return null;
    }

    void rememberPair(Player player, String id, String partner) {
        if (partner == null) pairing.put(player.getUniqueId(), new Pairing(id, System.currentTimeMillis() + 600_000));
        else pairing.remove(player.getUniqueId());
    }

    boolean mayCreate(Player player, ViewFrame frame) {
        if (runtime.flags == PortalFlags.NONE) return true;
        World world = runtime.getServer().getWorld(frame.world());
        return runtime.flags.allowed(PortalFlags.Key.CREATE, player, PortalFlags.origin(world, frame), true);
    }

    /** One use of durability, as vanilla lighting costs. */
    static void wear(org.bukkit.inventory.ItemStack item, Player player, org.bukkit.inventory.EquipmentSlot slot) {
        if (!(item.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable meta)) return;
        if (meta.isUnbreakable()) return;
        try {
            player.damageItemStack(slot, 1);
            return;
        } catch (LinkageError olderServer) {
            int unbreaking = item.getEnchantments().entrySet().stream().filter(e -> Set.of("unbreaking","durability").contains(e.getKey().getKey().getKey())).mapToInt(Map.Entry::getValue).max().orElse(0);
            if (java.util.concurrent.ThreadLocalRandom.current().nextDouble() * (unbreaking + 1.0) >= 1) return;
            var event = new PlayerItemDamageEvent(player,item,1);
            player.getServer().getPluginManager().callEvent(event);
            if (event.isCancelled() || event.getDamage() <= 0) return;
            applyWear(item,player,meta,event.getDamage());
        }
    }

    private static void applyWear(org.bukkit.inventory.ItemStack item, Player player, org.bukkit.inventory.meta.Damageable meta, int amount) {
        int damage = meta.getDamage() + amount;
        if (damage >= item.getType().getMaxDurability()) { item.setAmount(0); player.playSound(player.getLocation(), "minecraft:entity.item.break", 1f, 1f); return; }
        meta.setDamage(damage);
        item.setItemMeta(meta);
    }
}
