package at.esoren.vystormportals.view;

import at.esoren.vystormportals.portal.Regions;
import at.esoren.vystormportals.portal.internal.PortalBorder;
import at.esoren.vystormportals.view.internal.StableView;
import at.esoren.vystormportals.view.internal.ViewShell;

import Vystorm.vystorm_core.packet.ClientBiomes;
import Vystorm.vystorm_core.visual.*;
import java.util.*;
import java.util.function.Function;
import org.bukkit.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Today's {@link PortalView.Window}: Core {@code BlockView} fake blocks for one viewer; every tick drains at most 512
 * visible/restore changes. 1.28.2: the cells come from a {@link StableView} fixed per portal pair (fixed depth, the
 * shell on fixed cells, hysteresis when the viewer moves), so a shown cell keeps its block while the viewer moves. Internal, not API. */
public final class PortalPreview implements PortalView.Window {
    private final Vystorm.vystorm_core.visual.VisualsInterface visuals;
    private final Vystorm.vystorm_core.packet.ClientBiomesInterface biomeViews;
    /** Internal, not API. */
    public static final int BLOCK_BUDGET = 512;
    /** Internal, not API. */
    public static final int VIEW_DEPTH = 16;
    /** Cells copied to each side of the opening (Core's projection radius). Internal, not API. */
    public static final int RADIUS = 8;
    /** Ticks between two reads of the copied blocks (changes at the destination show up within this time). */
    static final int REFRESH = 10;
    private final Plugin owner;
    private final Player player;
    private final BlockView view;
    private Object key;
    private Point3 eye;
    private long sampled = Long.MIN_VALUE;
    private StableView lattice;
    /** Opening and rim cells: always sent, never part of the lattice. */
    private Map<BlockPosition, BlockData> fixed = Map.of();
    /** Lattice cells sent at the last sample (hysteresis input). */
    private Set<BlockPosition> shown = Set.of();
    /** Copied destination blocks by cell, read again every {@link #REFRESH} ticks. */
    private final Map<BlockPosition, BlockData> copied = new HashMap<>();
    /** Cells whose source block was not loaded at the last read (dark until the next refresh). */
    private final Set<BlockPosition> missing = new HashSet<>();
    private Set<BlockPosition> biomeQuarts = Set.of();
    private org.bukkit.block.structure.StructureRotation rotation;
    private Map<BlockPosition, BlockData> desired = Map.of();
    /** 1.29.0: which cells of the portal plane hide what lies behind them (read again with every refresh). */
    private final Map<BlockPosition, Boolean> solid = new HashMap<>();
    private final Material rim;
    /** 1.28.1: the block of the dark shell (config views.shell-block), asked at every sampling; null = no shell. */
    private final java.util.function.Supplier<Material> shell;
    /** Folia (2026-12): reads the destination through its region (directly where this thread owns it: always on Paper). */
    private final ChunkReads reads;
    /** Direct reads only (Paper, Purpur, Spigot and unit tests). */
    static final ChunkReads LIVE = new ChunkReads(Regions.NONE);

    PortalPreview(Vystorm.vystorm_core.API core, Plugin owner, Player player) { this(core, owner, player, Material.BLACK_CONCRETE); }

    /** {@code rim}: block of the client-only rim around the opening (travel gates use a portal-like frame); null = no rim. */
    PortalPreview(Vystorm.vystorm_core.API core, Plugin owner, Player player, Material rim) { this(core, owner, player, rim, () -> null); }

    /** {@code shell}: the block that closes the view where the copied destination ends ({@link ViewShell}); null = none. */
    PortalPreview(Vystorm.vystorm_core.API core, Plugin owner, Player player, Material rim, java.util.function.Supplier<Material> shell) {
        this(core, owner, player, rim, shell, LIVE);
    }

    /** {@code reads}: how destination blocks are read (Folia: through the destination's region). */
    PortalPreview(Vystorm.vystorm_core.API core, Plugin owner, Player player, Material rim, java.util.function.Supplier<Material> shell, ChunkReads reads) {
        this(core, owner, player, rim, shell, reads, HERE);
    }

    /**
     * Folia (2026-12): where the window of one viewer is closed. Closing restores his real blocks and biomes, which
     * reads the world around him, so it must run on his own thread, also when a global or region timer closes it.
     */
    interface ViewerThread { void run(Player viewer, Runnable work); }

    /** Closes at once (Paper, Purpur, Spigot and unit tests: the caller is on the main thread). */
    static final ViewerThread HERE = (viewer, work) -> work.run();

    private final ViewerThread viewerThread;
    /** Set by the first {@link #close()}; the window counts as closed from then on, even while the close is queued. */
    private final java.util.concurrent.atomic.AtomicBoolean closing = new java.util.concurrent.atomic.AtomicBoolean();

    /** {@code viewerThread}: runs the closing on the viewer's thread ({@link Regions#forViewer} on Folia). */
    PortalPreview(Vystorm.vystorm_core.API core, Plugin owner, Player player, Material rim, java.util.function.Supplier<Material> shell, ChunkReads reads,
            ViewerThread viewerThread) {
        this.viewerThread = viewerThread == null ? HERE : viewerThread;
        this.reads = reads == null ? LIVE : reads;
        this.visuals = core.particle().visuals(); this.biomeViews = core.packages().clientBiomes();
        this.owner = owner; this.player = player; this.rim = rim; this.shell = shell; view = visuals.open(owner, player);
    }
    @Override public boolean isClosed() { return closing.get() || view.isClosed(); }
    @Override public boolean covers(BlockPosition p) { return view.covers(p); }

    @Override public void upright(ViewFrame entrance, ViewFrame destination, Point3 eye, Set<BlockPosition> opening, long tick) {
        var air = Material.AIR.createBlockData();
        Map<BlockPosition, BlockData> open = new LinkedHashMap<>();
        for (BlockPosition p : opening) open.put(p, air);
        gate(entrance, destination, eye, open, tick);
    }

    /** An upright opening whose own cells show the given blocks (air, or 1.28.0 the door of a door-look travel gate). */
    @Override public void gate(ViewFrame entrance, ViewFrame destination, Point3 eye, Map<BlockPosition, BlockData> shape, long tick) {
        if (closing.get()) return;
        Set<BlockPosition> opening = shape.keySet();
        Material dark = shell.get();
        if (rekey(List.of(entrance, destination, Map.copyOf(shape), String.valueOf(dark)))) {
            Set<BlockPosition> border = PortalBorder.upright(entrance, opening);
            fixed = new LinkedHashMap<>();
            // Open the actual aperture first, instead of queueing it behind the terrain.
            for (BlockPosition p : opening) fixed.put(p, shape.get(p));
            // 1.29.0: the rim only fills air around the opening; a real frame (obsidian, a wall) stays as it is
            if (rim != null) { BlockData concrete = rim.createBlockData(); for (BlockPosition p : border) if (!realFrame(player.getWorld(), p)) fixed.putIfAbsent(p, concrete); }
            lattice = StableView.upright(entrance, RADIUS, VIEW_DEPTH, ViewShell.CELL_CAP - opening.size() - border.size(), dark != null);
            rotation = rotation(entrance, destination);
        }
        if (resample(eye, tick)) refresh(eye, dark, Set.of(), destination.world(), p -> entrance.through(destination, p), false, opening);
        view.replacePrioritized(desired, BLOCK_BUDGET);
    }

    /**
     * 1.28.0 door portals: the cells behind the doorway show the destination for this viewer; the door's own cells
     * ({@code keep}) and the wall around it stay real (no rim, no opened cells).
     */
    @Override public void doorway(ViewFrame entrance, ViewFrame destination, Point3 eye, Set<BlockPosition> keep, long tick) {
        if (closing.get()) return;
        Material dark = shell.get();
        if (rekey(List.of(entrance, destination, Set.copyOf(keep), String.valueOf(dark)))) {
            fixed = new LinkedHashMap<>();
            lattice = StableView.upright(entrance, RADIUS, VIEW_DEPTH, ViewShell.CELL_CAP, dark != null);
            rotation = rotation(entrance, destination);
        }
        if (resample(eye, tick)) refresh(eye, dark, keep, destination.world(), p -> entrance.through(destination, p), true, Set.of());
        view.replacePrioritized(desired, BLOCK_BUDGET);
    }

    @Override public boolean horizontal(HorizontalFrame entrance, HorizontalFrame destination, Point3 eye,
            Set<BlockPosition> opening, long tick) {
        if (closing.get()) return false;
        Material dark = shell.get();
        if (rekey(List.of(entrance, destination, Set.copyOf(opening), String.valueOf(dark)))) {
            Set<BlockPosition> border = rim == null ? Set.of() : PortalBorder.horizontal(opening);
            fixed = new LinkedHashMap<>();
            if (rim != null) { BlockData concrete = rim.createBlockData(); for (BlockPosition p : border) if (!realFrame(player.getWorld(), p)) fixed.put(p, concrete); }
            lattice = StableView.horizontal(entrance, opening, RADIUS, VIEW_DEPTH, ViewShell.CELL_CAP - border.size(), dark != null);
            rotation = null;
        }
        if (resample(eye, tick)) {
            // nothing but air to see below (an empty pit at the other side): no view, as before
            if (!refresh(eye, dark, Set.of(), destination.world(), p -> entrance.through(destination, p), false, opening)) return false;
        }
        view.replacePrioritized(desired, BLOCK_BUDGET);
        return true;
    }

    /** A new portal pair, opening or shell block: a new lattice (and depth), nothing kept from the old one. */
    private boolean rekey(Object key) {
        if (key.equals(this.key)) return false;
        this.key = key; shown = Set.of(); copied.clear(); missing.clear(); solid.clear(); eye = null; sampled = Long.MIN_VALUE; biomeQuarts = Set.of();
        return true;
    }

    /** Whether to choose the cells again: the eye moved, or every {@link #REFRESH} ticks for changes at the destination. */
    private boolean resample(Point3 eye, long tick) {
        // never sampled (no eye yet) counts as due: tick - Long.MIN_VALUE would overflow
        boolean refreshDue = this.eye == null || tick - sampled >= REFRESH;
        if (!refreshDue && eye.equals(this.eye)) return false;
        if (refreshDue) { copied.clear(); missing.clear(); solid.clear(); sampled = tick; }
        this.eye = eye;
        return true;
    }

    /**
     * Chooses the cells for {@code eye} ({@link StableView#select}, with the cells shown so far for the hysteresis),
     * fills them (copied block, or the shell block for the ring, the back wall and cells whose source is not loaded)
     * and orders them front to back. False when no copied cell holds anything but air (flat views stop then).
     */
    private boolean refresh(Point3 eye, Material dark, Set<BlockPosition> keep, UUID target, Function<Point3, Point3> transform, boolean doorway, Set<BlockPosition> opening) {
        World own = player.getWorld();
        World source = Bukkit.getWorld(target);
        ChunkReads.Reader sourceBlocks = source == null ? null : reads.of(source);
        org.bukkit.util.BoundingBox body = player.getBoundingBox();
        Set<BlockPosition> chosen = lattice.select(eye, shown, p -> fixed.containsKey(p) || keep.contains(p) || !sendable(own, p) || inside(body, p),
                p -> solid.computeIfAbsent(p, q -> hides(own, q, opening, keep)));
        BlockData block = dark == null ? null : dark.createBlockData();
        var air = Material.AIR.createBlockData();
        Map<BlockPosition, BlockData> blocks = new LinkedHashMap<>(fixed);
        Set<BlockPosition> kept = new LinkedHashSet<>();
        boolean any = false;
        for (BlockPosition p : chosen) {
            BlockData data;
            if (lattice.shell(p)) data = block;
            else {
                data = copied.get(p);
                if (data == null && !missing.contains(p)) {
                    data = copy(sourceBlocks, p, transform, doorway, air);
                    if (data == null) missing.add(p); else copied.put(p, data);
                }
                if (data == null) data = block;   // the source is not loaded: dark until the next refresh
                else if (!air(data.getMaterial())) any = true;
            }
            if (data == null) continue;
            blocks.put(p, data);
            kept.add(p);
        }
        shown = kept;
        desired = prioritize(blocks, opening, eye);
        // the lattice is sized to the cap; this only guards rounding
        if (desired.size() > ViewShell.CELL_CAP) {
            Map<BlockPosition, BlockData> capped = new LinkedHashMap<>();
            for (var e : desired.entrySet()) { if (capped.size() == ViewShell.CELL_CAP) break; capped.put(e.getKey(), e.getValue()); }
            desired = capped;
        }
        Set<BlockPosition> quarts = new HashSet<>();
        for (BlockPosition p : desired.keySet()) quarts.add(new BlockPosition(p.x() & ~3, p.y() & ~3, p.z() & ~3));
        if (!quarts.equals(biomeQuarts)) {
            biomeQuarts = quarts;
            Map<BlockPosition, NamespacedKey> biomes = new LinkedHashMap<>();
            if (source != null) for (BlockPosition quart : quarts) {
                BlockPosition sample = BlockPosition.containing(transform.apply(new Point3(quart.x() + 2, quart.y() + 2, quart.z() + 2)));
                Object biome = sourceBlocks.biome(sample.x(), sample.y(), sample.z());
                if (biome instanceof Keyed keyed) biomes.put(quart, keyed.getKey());
            }
            biomeViews.project(owner, player, biomes);
        }
        return any;
    }

    /**
     * Whether the block at {@code p} in the portal plane hides what lies behind it: the opening's own cells and a
     * door never do, our client rim does when its block is solid, else the real block when it is occluding.
     */
    private boolean hides(World world, BlockPosition p, Set<BlockPosition> opening, Set<BlockPosition> keep) {
        if (opening.contains(p) || keep.contains(p)) return false;
        BlockData rimData = fixed.get(p);
        if (rimData != null) return occluding(rimData.getMaterial());
        if (!sendable(world, p)) return false;
        return occluding(world.getBlockAt(p.x(), p.y(), p.z()).getType());
    }

    /** Whether a real, occluding block (a built frame, a wall) stands at {@code p}; unknown counts as none. */
    private static boolean realFrame(World world, BlockPosition p) {
        if (world == null || !sendable(world, p)) return false;
        try { Material m = world.getBlockAt(p.x(), p.y(), p.z()).getType(); return m != null && m.isOccluding(); }
        catch (RuntimeException | LinkageError unknown) { return false; }
    }

    /** A material that hides what lies behind it; unknown (no registry, as in unit tests) counts as hiding, as before 1.29.0. */
    private static boolean occluding(Material m) {
        if (m == null) return true;
        try { return m.isOccluding(); }
        catch (RuntimeException | LinkageError unknown) { return true; }
    }

    /**
     * The destination block for cell {@code p}: rotated like Core's projection, portal blocks and (doorway) doors as
     * air, buried ores masked; null when the source block is not loaded.
     */
    private BlockData copy(ChunkReads.Reader source, BlockPosition p, Function<Point3, Point3> transform, boolean doorway, BlockData air) {
        if (source == null) return null;
        BlockPosition s = BlockPosition.containing(transform.apply(p.centre()));
        BlockData data = source.data(s.x(), s.y(), s.z());
        if (data == null) return null;
        Material m = data.getMaterial();
        // the destination door seen from behind would stand in front of the viewer's own door: show air there
        if (m == Material.NETHER_PORTAL || (doorway && Tag.DOORS.isTagged(m))) return air;
        if (hidden(m)) { BlockData fill = buriedFill(source, s); if (fill != null) return fill; }
        if (rotation != null && rotation != org.bukkit.block.structure.StructureRotation.NONE) {
            try { data.rotate(rotation); } catch (LinkageError old) { rotation = null; }
        }
        return data;
    }

    /** Air of any kind, by constant (Material.isAir needs the server registry in unit tests). */
    static boolean air(Material m) { return m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR; }

    /** The turn Core's projection applies to copied blocks of an upright pair. */
    static org.bukkit.block.structure.StructureRotation rotation(ViewFrame entrance, ViewFrame destination) {
        return switch (Math.floorMod(entrance.quarterTurns() - destination.quarterTurns() + 2, 4)) {
            case 1 -> org.bukkit.block.structure.StructureRotation.CLOCKWISE_90;
            case 2 -> org.bukkit.block.structure.StructureRotation.CLOCKWISE_180;
            case 3 -> org.bukkit.block.structure.StructureRotation.COUNTERCLOCKWISE_90;
            default -> org.bukkit.block.structure.StructureRotation.NONE;
        };
    }

    private static boolean sendable(World world, BlockPosition p) {
        return p.y() >= world.getMinHeight() && p.y() < world.getMaxHeight() && world.isChunkLoaded(p.x() >> 4, p.z() >> 4);
    }

    /** Whether cell {@code p} touches the viewer's body (with a small margin, so no client-only block pushes him). Internal, not API. */
    public static boolean inside(org.bukkit.util.BoundingBox body, BlockPosition p) {
        if (body == null) return false;
        double m = .2;
        return p.x() < body.getMaxX() + m && p.x() + 1 > body.getMinX() - m && p.y() < body.getMaxY() + m && p.y() + 1 > body.getMinY() - m
                && p.z() < body.getMaxZ() + m && p.z() + 1 > body.getMinZ() - m;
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
            BlockData fill = buriedFill(LIVE.of(world), s);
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
    private static BlockData buriedFill(ChunkReads.Reader world, BlockPosition s) {
        int[][] around = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        Map<Material, Integer> count = new HashMap<>();
        BlockData best = null;
        int most = 0;
        for (int[] d : around) {
            int x = s.x() + d[0], y = s.y() + d[1], z = s.z() + d[2];
            BlockData block = world.data(x, y, z);
            if (block == null) return null;
            Material type = block.getMaterial();
            if (!type.isOccluding()) return null;
            if (hidden(type)) continue;
            int n = count.merge(type, 1, Integer::sum);
            if (n > most) { most = n; best = block; }
        }
        return best == null ? Material.STONE.createBlockData() : best.clone();
    }

    /** Unchanged cells cost no budget in Core, so newly revealed near-side cells win immediately. Internal, not API. */
    public static Map<BlockPosition, BlockData> prioritize(Map<BlockPosition, BlockData> blocks,
            Set<BlockPosition> opening, Point3 eye) {
        List<BlockPosition> positions = new ArrayList<>(blocks.keySet());
        positions.sort(Comparator.<BlockPosition>comparingInt(p -> opening.contains(p) ? 0 : 1)
                .thenComparingDouble(p -> p.centre().distanceSquared(eye)));
        Map<BlockPosition, BlockData> result = new LinkedHashMap<>();
        for (BlockPosition p : positions) result.put(p, blocks.get(p));
        return result;
    }

    /**
     * Closes the window on the viewer's thread: at once where this thread owns him (always on Paper), else on his next
     * tick (Folia: a travel gate that breaks down on the global thread, a portal broken in another region).
     */
    @Override public void close() {
        if (!closing.compareAndSet(false, true)) return;
        viewerThread.run(player, () -> { view.close(); biomeViews.clearProjection(owner, player); });
    }
}
