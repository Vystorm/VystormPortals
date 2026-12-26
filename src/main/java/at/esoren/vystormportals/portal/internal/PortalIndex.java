package at.esoren.vystormportals.portal.internal;

import at.esoren.vystormportals.Portal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The portals a body at a point may be crossing, looked up by world and chunk instead of walking every portal on
 * every move. Each portal is listed in every chunk its reach (half width + height + 3 blocks around the origin, the
 * distance the move check uses) touches, in the order of the portal map. The index is rebuilt when the portal map is
 * replaced (the plugin swaps in a new immutable map on every change) or changes its size. Any thread. Internal, not API.
 */
public final class PortalIndex {
    private record Key(UUID world, int chunkX, int chunkZ) {}
    private record Built(Map<String, Portal> source, int size, Map<Key, List<Portal>> cells) {}

    private volatile Built built = new Built(Map.of(), 0, Map.of());

    /** How far from its origin a portal is checked for crossings, in blocks. Internal, not API. */
    public static double reach(Portal portal) {
        return portal.frame().halfWidth() + portal.frame().height() + 3;
    }

    /** The portals of {@code portals} whose reach touches the chunk of block x/z in this world; empty when none. */
    public List<Portal> near(Map<String, Portal> portals, UUID world, double x, double z) {
        Built current = built;
        if (current.source != portals || current.size != portals.size()) built = current = build(portals);
        List<Portal> found = current.cells.get(new Key(world, (int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4));
        return found == null ? List.of() : found;
    }

    private static Built build(Map<String, Portal> portals) {
        Map<Key, List<Portal>> cells = new HashMap<>();
        for (Portal portal : portals.values()) {
            double reach = reach(portal), ox = portal.frame().origin().x(), oz = portal.frame().origin().z();
            int minX = (int) Math.floor(ox - reach) >> 4, maxX = (int) Math.floor(ox + reach) >> 4;
            int minZ = (int) Math.floor(oz - reach) >> 4, maxZ = (int) Math.floor(oz + reach) >> 4;
            for (int cx = minX; cx <= maxX; cx++) for (int cz = minZ; cz <= maxZ; cz++)
                cells.computeIfAbsent(new Key(portal.frame().world(), cx, cz), k -> new ArrayList<>(2)).add(portal);
        }
        cells.replaceAll((k, list) -> List.copyOf(list));
        return new Built(portals, portals.size(), Map.copyOf(cells));
    }
}
