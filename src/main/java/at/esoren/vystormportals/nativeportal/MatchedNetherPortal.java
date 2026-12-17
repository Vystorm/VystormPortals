package at.esoren.vystormportals.nativeportal;

import Vystorm.vystorm_core.visual.BlockPosition;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Axis;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Orientable;
import org.bukkit.entity.Player;
import org.bukkit.event.world.PortalCreateEvent;

/** Places the obsidian sill on the ground, preserving the blocks that support the frame. */
record MatchedNetherPortal(Axis axis, int width, int height) {
    record Site(BlockPosition origin, boolean platform) {}

    MatchedNetherPortal {
        if (width < 2 || height < 3 || width > NetherSurface.MAX_INNER_SIZE || height > NetherSurface.MAX_INNER_SIZE)
            throw new IllegalArgumentException("Invalid Nether portal opening");
    }

    Site find(World world, int x, int y, int z, int radius) {
        int dx = axis == Axis.X ? 1 : 0, dz = axis == Axis.Z ? 1 : 0;
        int min = world.getMinHeight();
        int ceiling = Math.min(world.getMaxHeight(), min + world.getLogicalHeight());
        Site best = null, platform = null;
        int platformY = Math.max(Math.max(70, min + 1), Math.min(y, ceiling - Math.max(10, height + 1)));
        int platformDistance = Integer.MAX_VALUE;
        double distance = Double.POSITIVE_INFINITY;
        // Visit nearby columns first. Once a site is found, skip columns and levels farther away.
        for (int ring = 0; ring <= radius && ring * ring < distance; ring++) {
            for (int ox = -ring; ox <= ring; ox++) for (int oz = -ring; oz <= ring; oz++) {
                if (Math.max(Math.abs(ox), Math.abs(oz)) != ring) continue;
                int horizontal = ox * ox + oz * oz;
                int bx = x + ox, bz = z + oz;
                if (horizontal >= distance || !columnLoaded(world, bx, bz)
                        || !withinBorder(world, bx - dx, bz - dz)
                        || !withinBorder(world, bx + width * dx, bz + width * dz)) continue;
                int top = Math.min(ceiling - height - 1, world.getHighestBlockYAt(bx, bz) + 2);
                // Vanilla builds a landing platform at a clamped height when it lacks natural footing.
                if (best == null && horizontal < platformDistance && platformY >= min + 1
                        && platformY + Math.max(9, height) < ceiling
                        && platformFits(world, bx, platformY, bz)) {
                    platform = new Site(new BlockPosition(bx, platformY, bz), true);
                    platformDistance = horizontal;
                }
                boolean clearAbove = true;
                for (int by = top; by >= min + 2; by--) {
                    double vertical = (double) by - y;
                    double d = horizontal + vertical * vertical;
                    if (d >= distance) {
                        if (by <= y) break;
                        continue;
                    }
                    boolean solid = solid(world.getBlockAt(bx, by - 2, bz));
                    if (clearAbove && solid && fits(world, bx, by, bz, false)) {
                        distance = d;
                        best = new Site(new BlockPosition(bx, by, bz), false);
                    }
                    clearAbove = !solid;
                }
            }
        }
        return best != null ? best : platform;
    }

    private static boolean columnLoaded(World world, int x, int z) {
        return world.isChunkLoaded(x >> 4, z >> 4);
    }

    private static boolean withinBorder(World world, int x, int z) {
        return world.getWorldBorder().isInside(new Location(world, x + .5, 0, z + .5));
    }

    private boolean platformFits(World world, int x, int y, int z) {
        return fits(world, x, y, z, true) && landings(world, x, y, z, null);
    }

    private static boolean solid(Block block) {
        try { return block.isSolid(); }
        catch (NoSuchMethodError missing) { return block.getType().isSolid(); }
    }

    // Only the forced platform may replace a fluid source, and only with obsidian.
    static boolean available(World world, int x, int y, int z, boolean allowSource) {
        Block block = world.getBlockAt(x, y, z);
        if (block.isEmpty()) return true;
        try {
            if (!block.isReplaceable()) return false;
            var fluid = world.getFluidData(x, y, z);
            return fluid.getLevel() == 0 || allowSource && block.isLiquid() && fluid.isSource();
        } catch (LinkageError missing) {
            var data = block.getBlockData();
            if (block.isLiquid())
                return allowSource && data instanceof org.bukkit.block.data.Levelled level && level.getLevel() == 0;
            if (data instanceof org.bukkit.block.data.Waterlogged wet && wet.isWaterlogged()) return false;
            return org.bukkit.Tag.REPLACEABLE.isTagged(block.getType());
        }
    }

    private boolean fits(World world, int x, int y, int z, boolean platform) {
        for (int u = -1; u <= width; u++) {
            int bx = x + (axis == Axis.X ? u : 0), bz = z + (axis == Axis.Z ? u : 0);
            if (!columnLoaded(world, bx, bz) || !withinBorder(world, bx, bz)) return false;
            if (!platform && !solid(world.getBlockAt(bx, y - 2, bz))) return false;
            for (int v = -1; v <= height; v++) {
                if (!available(world, bx, y + v, bz, platform && v == -1)) return false;
            }
        }
        return true;
    }

    // Vanilla's forced site has a landing and three clear blocks on both sides of the opening.
    private boolean landings(World world, int x, int y, int z, List<BlockState> changes) {
        for (int side : new int[]{-1, 1}) for (int u = 0; u < width; u++) {
            int bx = x + (axis == Axis.X ? u : side), bz = z + (axis == Axis.Z ? u : side);
            if (!columnLoaded(world, bx, bz) || !withinBorder(world, bx, bz)) return false;
            for (int v = -1; v < 3; v++) {
                if (!available(world, bx, y + v, bz, v == -1)) return false;
                Block block = world.getBlockAt(bx, y + v, bz);
                if (changes != null && (v == -1 || !block.isEmpty())) {
                    BlockState state = block.getState();
                    state.setType(v == -1 ? Material.OBSIDIAN : Material.AIR);
                    changes.add(state);
                }
            }
        }
        return true;
    }

    boolean place(World world, Site site, Player actor) {
        BlockPosition at = site.origin();
        int dx = axis == Axis.X ? 1 : 0, dz = axis == Axis.Z ? 1 : 0;
        Orientable portal = (Orientable) actor.getServer().createBlockData(Material.NETHER_PORTAL);
        portal.setAxis(axis);
        List<BlockState> changes = new ArrayList<>();
        if (site.platform() && !landings(world, at.x(), at.y(), at.z(), changes)) return false;
        for (int u = -1; u <= width; u++) for (int v = -1; v <= height; v++) {
            BlockState state = world.getBlockAt(at.x() + dx * u, at.y() + v, at.z() + dz * u).getState();
            if (u == -1 || u == width || v == -1 || v == height) state.setType(Material.OBSIDIAN);
            else state.setBlockData(portal);
            changes.add(state);
        }
        var event = new PortalCreateEvent(List.copyOf(changes), world, actor, PortalCreateEvent.CreateReason.NETHER_PAIR);
        actor.getServer().getPluginManager().callEvent(event);
        // A listener can cancel or place a protected block during the callback.
        if (event.isCancelled() || !fits(world, at.x(), at.y(), at.z(), site.platform())
                || site.platform() && !landings(world, at.x(), at.y(), at.z(), null))
            return false;
        for (BlockState change : changes) change.update(true, false);
        return true;
    }
}
