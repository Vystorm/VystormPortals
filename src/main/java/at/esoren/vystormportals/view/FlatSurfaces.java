package at.esoren.vystormportals.view;

import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.portal.Regions;
import at.esoren.vystormportals.portal.internal.FlatPortals;

import Vystorm.vystorm_core.visual.BlockPosition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Axis;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.Orientable;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * The lying surface of a flat portal (1.28.0): one block display per hole cell showing a Nether portal block turned to
 * lie flat at the feet plane, so the swirling purple surface looks the same from above and from below. Displays have
 * no collision, cannot be broken, are never saved with the world (not persistent) and are untouched by block updates
 * and physics; only the plugin removes them. Server thread.
 */
final class FlatSurfaces {
    static final String TAG = "vystormportals.surface";
    private final Plugin plugin;
    // Folia (2026-12): each portal is synced on its own region thread; displays are removed on theirs
    private final Map<String, List<BlockDisplay>> shown = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Long> refused = new java.util.concurrent.ConcurrentHashMap<>();
    private final Regions regions;

    FlatSurfaces(Plugin plugin) { this(plugin, null); }

    FlatSurfaces(Plugin plugin, Regions regions) { this.plugin = plugin; this.regions = regions == null ? new Regions(null) : regions; }

    /** Spawns missing displays of the portal (chunk loaded), or removes them when {@code visible} is false. */
    void sync(Portal portal, boolean visible) {
        List<BlockDisplay> mine = shown.get(portal.id());
        World world = plugin.getServer().getWorld(portal.frame().world());
        if (!visible || world == null) { remove(portal.id()); return; }
        FlatPortals.Hole hole = FlatPortals.Hole.of(portal.frame());
        // only cells in loaded chunks get a display, so a hole over a chunk border with one side unloaded is not respawned every second
        long loaded = hole.cells().stream().filter(c -> world.isChunkLoaded(c.x() >> 4, c.z() >> 4)).count();
        if (mine != null && mine.size() == loaded && mine.stream().allMatch(Entity::isValid)) return;
        if (refused.getOrDefault(portal.id(), 0L) > System.currentTimeMillis()) return;
        remove(portal.id());
        List<BlockDisplay> created = new ArrayList<>();
        var data = Material.NETHER_PORTAL.createBlockData();
        if (data instanceof Orientable o) o.setAxis(Axis.X);
        for (BlockPosition cell : hole.cells()) {
            if (!world.isChunkLoaded(cell.x() >> 4, cell.z() >> 4)) continue;
            Location at = new Location(world, cell.x(), cell.y() + FlatPortals.PLANE, cell.z());
            BlockDisplay display = world.spawn(at, BlockDisplay.class, d -> {
                d.setPersistent(false);
                d.addScoreboardTag(TAG);
                d.setBlock(data);
                d.setBrightness(new Display.Brightness(15, 15));
                // the X-axis portal pane (z 6/16..10/16) turned 90 degrees about x lies flat, centred on the plane
                d.setTransformation(new Transformation(new Vector3f(0, .5f, 0), new AxisAngle4f((float) Math.toRadians(90), 1, 0, 0),
                        new Vector3f(1, 1, 1), new AxisAngle4f()));
            });
            // a display another plugin refused (spawn cancelled) is retried after a minute, not every second
            created.add(display);
        }
        shown.put(portal.id(), created);
        if (created.stream().anyMatch(d -> !d.isValid())) refused.put(portal.id(), System.currentTimeMillis() + 60_000);
    }

    boolean showing(String id) { return shown.containsKey(id); }

    void remove(String id) {
        List<BlockDisplay> old = shown.remove(id);
        if (old != null) for (BlockDisplay display : old) regions.with(display, display::remove);
    }

    void retain(Set<String> keep) {
        for (String id : List.copyOf(shown.keySet())) if (!keep.contains(id)) remove(id);
    }

    void close() { for (String id : List.copyOf(shown.keySet())) remove(id); }
}
