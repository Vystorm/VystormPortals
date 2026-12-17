package at.esoren.vystormportals.view;

import at.esoren.vystormportals.Portal;

import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.HorizontalFrame;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Everything Portals shows that is not a real block of the world (1.28.0), in one place: the per-player windows into
 * a destination (manual portals, doors, travel gates, native Nether, End and gateway views) and the lying surfaces of
 * flat portals. Today's only implementation is {@link CoreViews}: windows are Core {@code Visuals.BlockView} fake
 * blocks sent with block updates ({@link PortalPreview}), surfaces are block display entities
 * ({@link FlatSurfaces}). A later packet-view service of Core becomes a second implementation; no caller changes.
 * Server thread. Internal, not API. */
public interface PortalView extends AutoCloseable {
    /**
     * Opens a window for one viewer ({@code rim}: the client-only rim block around the opening, null for none).
     * @throws IllegalStateException when the viewer already has a window of another plugin
     */
    Window window(Player viewer, Material rim);

    /** Shows or keeps the lying surface of a flat portal for everybody near it; {@code shown = false} removes it. */
    void surface(Portal portal, boolean shown);

    /** Removes every surface that is not in {@code keep} (portal ids). */
    void retainSurfaces(Set<String> keep);

    /** Removes everything this view shows. */
    @Override void close();

    /** A fake-block window for one viewer. */
    interface Window extends AutoCloseable {
        boolean isClosed();
        /** Whether a fake block covers the position for this viewer now (clicks there must be refused). */
        boolean covers(BlockPosition position);
        /** An upright opening; {@code opening} cells are shown as air. */
        void upright(ViewFrame entrance, ViewFrame destination, Point3 eye, Set<BlockPosition> opening, long tick);
        /** An upright opening whose own cells show the given blocks instead of air (door-look travel gates). */
        void gate(ViewFrame entrance, ViewFrame destination, Point3 eye, java.util.Map<BlockPosition, org.bukkit.block.data.BlockData> opening, long tick);
        /** A flat opening seen from above; false when nothing is to be seen. */
        boolean horizontal(HorizontalFrame entrance, HorizontalFrame destination, Point3 eye, Set<BlockPosition> opening, long tick);
        /** An upright opening through real blocks that stay as they are ({@code keep}: the door itself). */
        void doorway(ViewFrame entrance, ViewFrame destination, Point3 eye, Set<BlockPosition> keep, long tick);
        @Override void close();
    }
}
