package at.esoren.vystormportals;

import Vystorm.vystorm_core.packet.ClientBiomes;
import Vystorm.vystorm_core.visual.*;
import java.util.*;
import java.util.function.Function;
import org.bukkit.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Today's {@link PortalView.Window}: Core {@code BlockView} fake blocks for one viewer, with a per-view sampling cache;
 * every tick drains at most 512 visible/restore changes.
 */
final class PortalPreview implements PortalView.Window {
    private final Vystorm.vystorm_core.visual.VisualsInterface visuals;
    private final Vystorm.vystorm_core.packet.ClientBiomesInterface biomeViews;
    static final int BLOCK_BUDGET = 512;
    static final int VIEW_DEPTH = 16;
    private final Plugin owner;
    private final Player player;
    private final BlockView view;
    private Object entry, exit;
    private Point3 eye;
    private Object aperture = Set.of();
    private long sampled = Long.MIN_VALUE;
    private Map<BlockPosition, BlockData> desired = Map.of();
    private final Material rim;

    PortalPreview(Vystorm.vystorm_core.API core, Plugin owner, Player player) { this(core, owner, player, Material.BLACK_CONCRETE); }

    /** {@code rim}: block of the client-only rim around the opening (travel gates use a portal-like frame); null = no rim. */
    PortalPreview(Vystorm.vystorm_core.API core, Plugin owner, Player player, Material rim) {
        this.visuals = core.particle().visuals(); this.biomeViews = core.packages().clientBiomes();
        this.owner = owner; this.player = player; this.rim = rim; view = visuals.open(owner, player);
    }
    @Override public boolean isClosed() { return view.isClosed(); }
    @Override public boolean covers(BlockPosition p) { return view.covers(p); }

    @Override public void upright(ViewFrame entrance, ViewFrame destination, Point3 eye, Set<BlockPosition> opening, long tick) {
        var air = Material.AIR.createBlockData();
        Map<BlockPosition, BlockData> open = new LinkedHashMap<>();
        for (BlockPosition p : opening) open.put(p, air);
        gate(entrance, destination, eye, open, tick);
    }

    /** An upright opening whose own cells show the given blocks (air, or 1.28.0 the door of a door-look travel gate). */
    @Override public void gate(ViewFrame entrance, ViewFrame destination, Point3 eye, Map<BlockPosition, BlockData> shape, long tick) {
        Set<BlockPosition> opening = shape.keySet();
        if (resample(entrance, destination, eye, Map.copyOf(shape), tick)) {
            Set<BlockPosition> border = PortalBorder.upright(entrance, opening);
            Map<BlockPosition, BlockData> blocks = new LinkedHashMap<>();
            var air = Material.AIR.createBlockData();
            // Open the actual aperture first, instead of queueing it behind the terrain.
            opening.stream().sorted(Comparator.comparingDouble(p -> p.centre().distanceSquared(eye)))
                    .forEach(p -> blocks.put(p, shape.get(p)));
            visuals.projection(entrance, destination, eye, 8, VIEW_DEPTH, 4096 - opening.size() - border.size()).forEach((p, data) -> {
                if (!opening.contains(p)) blocks.put(p, data.getMaterial() == Material.NETHER_PORTAL ? air : data);
            });
            addBorder(blocks, border);
            sample(blocks, opening, eye, destination.world(), p -> entrance.through(destination, p));
        }
        view.replacePrioritized(desired, BLOCK_BUDGET);
    }

    /**
     * 1.28.0 door portals: the cells behind the doorway show the destination for this viewer; the door's own cells
     * ({@code keep}) and the wall around it stay real (no rim, no opened cells).
     */
    @Override public void doorway(ViewFrame entrance, ViewFrame destination, Point3 eye, Set<BlockPosition> keep, long tick) {
        if (resample(entrance, destination, eye, keep, tick)) {
            Map<BlockPosition, BlockData> blocks = new LinkedHashMap<>();
            var air = Material.AIR.createBlockData();
            visuals.projection(entrance, destination, eye, 8, VIEW_DEPTH, 4096).forEach((p, data) -> {
                if (keep.contains(p)) return;
                // the destination door seen from behind would stand in front of the viewer's own door: show air there
                blocks.put(p, data.getMaterial() == Material.NETHER_PORTAL || Tag.DOORS.isTagged(data.getMaterial()) ? air : data);
            });
            sample(blocks, Set.of(), eye, destination.world(), p -> entrance.through(destination, p));
        }
        view.replacePrioritized(desired, BLOCK_BUDGET);
    }

    @Override public boolean horizontal(HorizontalFrame entrance, HorizontalFrame destination, Point3 eye,
            Set<BlockPosition> opening, long tick) {
        if (resample(entrance, destination, eye, opening, tick)) {
            Set<BlockPosition> border = rim == null ? Set.of() : PortalBorder.horizontal(opening);
            var blocks = new LinkedHashMap<>(visuals.projection(entrance, destination, eye, 8, VIEW_DEPTH, 4096 - border.size(), opening));
            if (blocks.values().stream().noneMatch(data -> !data.getMaterial().isAir())) return false;
            addBorder(blocks, border);
            sample(blocks, opening, eye, destination.world(), p -> entrance.through(destination, p));
        }
        view.replacePrioritized(desired, BLOCK_BUDGET);
        return true;
    }

    private void addBorder(Map<BlockPosition, BlockData> blocks, Set<BlockPosition> border) {
        if (rim == null) return;
        World world = player.getWorld();
        BlockData concrete = rim.createBlockData();
        for (BlockPosition p : border) {
            if (p.y() >= world.getMinHeight() && p.y() < world.getMaxHeight()
                    && world.isChunkLoaded(p.x() >> 4, p.z() >> 4)) blocks.put(p, concrete);
        }
    }

    private boolean resample(Object entry, Object exit, Point3 eye, Object aperture, long tick) {
        if (entry.equals(this.entry) && exit.equals(this.exit) && eye.equals(this.eye)
                && aperture.equals(this.aperture) && tick - sampled < 10) return false;
        this.entry = entry; this.exit = exit; this.eye = eye; this.aperture = aperture; sampled = tick;
        return true;
    }

    private void sample(Map<BlockPosition, BlockData> blocks, Set<BlockPosition> opening, Point3 eye,
            UUID target, Function<Point3, Point3> transform) {
        World world = Bukkit.getWorld(target);
        if (world != null) maskBuried(blocks, world, transform);
        desired = prioritize(blocks, opening, eye);
        Map<BlockPosition, NamespacedKey> biomes = new LinkedHashMap<>();
        if (world != null) for (BlockPosition p : desired.keySet()) {
            BlockPosition quart = new BlockPosition(p.x() & ~3, p.y() & ~3, p.z() & ~3);
            if (biomes.containsKey(quart)) continue;
            BlockPosition sample = BlockPosition.containing(transform.apply(new Point3(quart.x() + 2, quart.y() + 2, quart.z() + 2)));
            if (sample.y() < world.getMinHeight() || sample.y() >= world.getMaxHeight()
                    || !world.isChunkLoaded(sample.x() >> 4, sample.z() >> 4)) continue;
            biomes.put(quart, ((Keyed) world.getBiome(sample.x(), sample.y(), sample.z())).getKey());
        }
        biomeViews.project(owner, player, biomes);
    }

    /**
     * 1.28.0 fix: a preview copies up to 16 blocks deep of the destination, so ores buried in solid rock there reached the
     * viewer's client (an x-ray client could read them, also where Vystorm AntiXray hides the destination). An ore or
     * ancient debris whose six neighbours at the destination are all full blocks is shown as the block below it.
     */
    static void maskBuried(Map<BlockPosition, BlockData> blocks, World world, Function<Point3, Point3> transform) {
        for (Map.Entry<BlockPosition, BlockData> e : blocks.entrySet()) {
            if (!hidden(e.getValue().getMaterial())) continue;
            BlockPosition s = BlockPosition.containing(transform.apply(e.getKey().centre()));
            BlockData fill = buriedFill(world, s);
            if (fill != null) e.setValue(fill);
        }
    }

    /** Materials an x-ray client looks for. */
    static boolean hidden(Material material) {
        String name = material.name();   // by name: TRIAL_SPAWNER does not exist on 1.20.6
        return name.endsWith("_ORE") || name.equals("ANCIENT_DEBRIS") || name.equals("SPAWNER") || name.equals("TRIAL_SPAWNER")
                || name.equals("BUDDING_AMETHYST");
    }

    /**
     * The most common of the six neighbours (stone, deepslate, netherrack ...) when all of them are occluding and
     * loaded, else null (the block is exposed and may be shown).
     */
    private static BlockData buriedFill(World world, BlockPosition s) {
        int[][] around = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        Map<Material, Integer> count = new HashMap<>();
        BlockData best = null;
        int most = 0;
        for (int[] d : around) {
            int x = s.x() + d[0], y = s.y() + d[1], z = s.z() + d[2];
            if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return null;
            var block = world.getBlockAt(x, y, z);
            if (!block.getType().isOccluding()) return null;
            if (hidden(block.getType())) continue;
            int n = count.merge(block.getType(), 1, Integer::sum);
            if (n > most) { most = n; best = block.getBlockData(); }
        }
        return best == null ? Material.STONE.createBlockData() : best.clone();
    }

    /** Unchanged cells cost no budget in Core, so newly revealed near-side cells win immediately. */
    static Map<BlockPosition, BlockData> prioritize(Map<BlockPosition, BlockData> blocks,
            Set<BlockPosition> opening, Point3 eye) {
        List<BlockPosition> positions = new ArrayList<>(blocks.keySet());
        positions.sort(Comparator.<BlockPosition>comparingInt(p -> opening.contains(p) ? 0 : 1)
                .thenComparingDouble(p -> p.centre().distanceSquared(eye)));
        Map<BlockPosition, BlockData> result = new LinkedHashMap<>();
        for (BlockPosition p : positions) result.put(p, blocks.get(p));
        return result;
    }

    @Override public void close() {
        view.close(); biomeViews.clearProjection(owner, player);
    }
}
