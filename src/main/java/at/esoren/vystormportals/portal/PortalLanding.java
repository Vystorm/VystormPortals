package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.portal.internal.PreciseArrival;
import at.esoren.vystormportals.travel.TravelGates;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Checks collision shapes and safe standing room at an arrival. Server thread only. */
final class PortalLanding {
    private final PortalsPlugin runtime;

    PortalLanding(PortalsPlugin runtime) { this.runtime = runtime; }

    boolean safe(Location location, double height) {
        World w = location.getWorld();
        if (!w.getWorldBorder().isInside(location) || location.getY() < w.getMinHeight() + 1 || location.getY() + height >= w.getMaxHeight()) return false;
        int minX = (int)Math.floor(location.getX() - .3), maxX = (int)Math.floor(location.getX() + .3);
        int minZ = (int)Math.floor(location.getZ() - .3), maxZ = (int)Math.floor(location.getZ() + .3);
        int minY = location.getBlockY(), maxY = (int)Math.floor(location.getY() + height);
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            if (!w.isChunkLoaded(x>>4, z>>4)) return false;
            Material floor = w.getBlockAt(x, minY - 1, z).getType();
            if (!floor.isSolid() || floor == Material.MAGMA_BLOCK || floor == Material.CAMPFIRE || floor == Material.SOUL_CAMPFIRE || floor == Material.CACTUS) return false;
            for (int y = minY; y <= maxY; y++) {
                var block = w.getBlockAt(x, y, z);
                if (!block.isPassable() || block.isLiquid() || block.getType() == Material.FIRE || block.getType() == Material.SOUL_FIRE) return false;
            }
        }
        return true;
    }
    /**
     * Precise arrival (1.28.0) at a stored point of spawn, first spawn, homes and warps: the exact point when it is safe
     * (PreciseArrival), else the first safe point up to three blocks straight above it (the caller says so with
     * "gate.moved"), else null. Loads the chunk of the point first; yaw and pitch stay as stored.
     */
    TravelGates.Msg standingRoom(TravelPoints.Point point, double height) {
        World world = runtime.getServer().getWorld(point.world());
        if (world == null) return new TravelGates.Msg(false, "unavailable");
        Location at = new Location(world, point.x(), point.y(), point.z());
        Location arrival = settle(at, height);
        return arrival != null && arrival.getY() == point.y() ? null : new TravelGates.Msg(false, "gate.unsafe-save");
    }

    Location settle(Location exact, double height) {
        World world = exact.getWorld();
        if (world == null || !world.getWorldBorder().isInside(exact) || exact.getY() < world.getMinHeight() + 1 || exact.getY() + height >= world.getMaxHeight()) return null;
        world.getChunkAt(exact.getBlockX() >> 4, exact.getBlockZ() >> 4);
        double y = PreciseArrival.settle(exact.getX(), exact.getY(), exact.getZ(), height, arrivalProbe(world));
        if (Double.isNaN(y)) return null;
        Location at = exact.clone();
        at.setY(y);
        return at;
    }

    static PreciseArrival.Probe arrivalProbe(World world) {
        return (x, y, z) -> {
            if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return PreciseArrival.Cell.UNLOADED;
            org.bukkit.block.Block b = world.getBlockAt(x, y, z);
            Material type = b.getType();
            boolean inside = type == Material.FIRE || type == Material.SOUL_FIRE || type == Material.POWDER_SNOW || type == Material.SWEET_BERRY_BUSH;
            boolean floor = type == Material.MAGMA_BLOCK || type == Material.CAMPFIRE || type == Material.SOUL_CAMPFIRE || type == Material.CACTUS;
            double top = -1;
            if (!b.isPassable()) for (org.bukkit.util.BoundingBox box : b.getCollisionShape().getBoundingBoxes()) top = Math.max(top, box.getMaxY());
            return new PreciseArrival.Cell(true, b.isLiquid(), inside, floor, top);
        };
    }
}
