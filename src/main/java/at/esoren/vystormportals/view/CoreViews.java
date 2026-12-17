package at.esoren.vystormportals.view;

import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.portal.Regions;

import java.util.Set;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Today's {@link PortalView} (1.28.0): Core 0.66+ {@code BlockView} fake blocks and block display surfaces. Internal, not API. */
public final class CoreViews implements PortalView {
    private final Vystorm.vystorm_core.API core;
    private final Plugin plugin;
    private final FlatSurfaces surfaces;

    /** Folia (2026-12): destination blocks are read through their region; null = directly (Paper). */
    private final ChunkReads reads;

    CoreViews(Vystorm.vystorm_core.API core, Plugin plugin) { this(core, plugin, null, null); }

    /** Folia (2026-12): windows close on their viewer's thread. */
    private final Regions regions;

    /** Internal, not API. */
    public CoreViews(Vystorm.vystorm_core.API core, Plugin plugin, ChunkReads reads, Regions regions) {
        this.core = core; this.plugin = plugin; this.reads = reads; this.regions = Regions.or(regions); surfaces = new FlatSurfaces(plugin, regions);
    }

    @Override public Window window(Player viewer, Material rim) {
        return new PortalPreview(core, plugin, viewer, rim, () -> shellBlock(plugin.getConfig()), reads, regions::forViewer);
    }
    @Override public void surface(Portal portal, boolean shown) { surfaces.sync(portal, shown); }
    @Override public void retainSurfaces(Set<String> keep) { surfaces.retain(keep); }
    @Override public void close() { surfaces.close(); }

    /**
     * 1.28.1: the block of the dark shell around every view (views.shell, views.shell-block), read from the live
     * config at every sampling; null when the shell is off. An unknown name or a non-block falls back to black concrete. Internal, not API. */
    public static Material shellBlock(ConfigurationSection config) {
        if (config != null && !config.getBoolean("views.shell", true)) return null;
        String name = config == null ? null : config.getString("views.shell-block", "BLACK_CONCRETE");
        Material material = name == null ? null : Material.matchMaterial(name.trim());
        return material != null && material.isBlock() && !material.isAir() ? material : Material.BLACK_CONCRETE;
    }
}
