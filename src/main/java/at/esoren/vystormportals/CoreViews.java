package at.esoren.vystormportals;

import java.util.Set;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Today's {@link PortalView} (1.28.0): Core 0.66+ {@code BlockView} fake blocks and block display surfaces. */
final class CoreViews implements PortalView {
    private final Vystorm.vystorm_core.API core;
    private final Plugin plugin;
    private final FlatSurfaces surfaces;

    CoreViews(Vystorm.vystorm_core.API core, Plugin plugin) { this.core = core; this.plugin = plugin; surfaces = new FlatSurfaces(plugin); }

    @Override public Window window(Player viewer, Material rim) { return new PortalPreview(core, plugin, viewer, rim); }
    @Override public void surface(Portal portal, boolean shown) { surfaces.sync(portal, shown); }
    @Override public void retainSurfaces(Set<String> keep) { surfaces.retain(keep); }
    @Override public void close() { surfaces.close(); }
}
