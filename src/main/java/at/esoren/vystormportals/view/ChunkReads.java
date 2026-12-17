package at.esoren.vystormportals.view;

import at.esoren.vystormportals.portal.Regions;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;

/**
 * Folia (2026-12): block reads of a destination for portal views. A view copies blocks of the destination for the
 * viewer; on Folia the destination usually belongs to another region, whose blocks the viewer's thread may not read.
 * Such chunks are read from a {@link ChunkSnapshot} that the owning region takes (again after {@link #FRESH_MS}); a
 * chunk without a snapshot yet counts as not loaded, so the view shows the dark shell there until the next refresh,
 * as it always did for chunks that are not loaded. Where this thread owns the chunk (always on Paper, Purpur and
 * Spigot) the block is read directly, exactly as before. Internal, not API. */
public final class ChunkReads {
    /** A snapshot older than this is taken again (about the view refresh of ten ticks). */
    static final long FRESH_MS = 500;
    /** Snapshots not asked for this long are dropped. */
    static final long KEEP_MS = 10_000;
    static final int MAX_CHUNKS = 128;
    private record Key(UUID world, int x, int z) {}
    private record Snap(ChunkSnapshot chunk, long taken, long used) {}
    private final Map<Key, Snap> snaps = new ConcurrentHashMap<>();
    private final Set<Key> asked = ConcurrentHashMap.newKeySet();
    private final Regions regions;

    /** Internal, not API. */
    public ChunkReads(Regions regions) { this.regions = regions; }

    /** The reader of one world for one sampling pass (remembers per chunk whether this thread owns it). */
    Reader of(World world) { return new Reader(world); }

    final class Reader {
        private final World world;
        private final Map<Long, Boolean> owned = new java.util.HashMap<>();
        Reader(World world) { this.world = world; }

        /** Whether the cell is inside the world and its chunk is loaded. */
        boolean loaded(int x, int y, int z) {
            return y >= world.getMinHeight() && y < world.getMaxHeight() && world.isChunkLoaded(x >> 4, z >> 4);
        }

        /** The block (a copy you may change), or null when it is not loaded or not readable yet. */
        BlockData data(int x, int y, int z) {
            if (!loaded(x, y, z)) return null;
            if (own(x >> 4, z >> 4)) return world.getBlockAt(x, y, z).getBlockData().clone();
            ChunkSnapshot chunk = snapshot(x >> 4, z >> 4);
            return chunk == null ? null : chunk.getBlockData(x & 15, y, z & 15).clone();
        }

        /** The biome (a Keyed value), or null when it is not loaded or not readable yet. */
        Object biome(int x, int y, int z) {
            if (!loaded(x, y, z)) return null;
            if (own(x >> 4, z >> 4)) return world.getBiome(x, y, z);
            ChunkSnapshot chunk = snapshot(x >> 4, z >> 4);
            return chunk == null ? null : chunk.getBiome(x & 15, y, z & 15);
        }

        private boolean own(int cx, int cz) {
            if (!regions.threaded()) return true;
            return owned.computeIfAbsent(((long) cx << 32) ^ (cz & 0xffffffffL), k -> regions.owns(new Location(world, (cx << 4) + 8, 64, (cz << 4) + 8)));
        }

        private ChunkSnapshot snapshot(int cx, int cz) {
            Key key = new Key(world.getUID(), cx, cz);
            long now = System.currentTimeMillis();
            Snap snap = snaps.get(key);
            if (snap == null || now - snap.taken() >= FRESH_MS) ask(world, key);
            if (snap == null) return null;
            if (now - snap.used() > 1000) snaps.put(key, new Snap(snap.chunk(), snap.taken(), now));
            return snap.chunk();
        }
    }

    private void ask(World world, Key key) {
        if (regions == Regions.NONE && regions.threaded()) return;   // no task group: another region cannot be read
        if (!asked.add(key)) return;
        regions.at(world, key.x(), key.z(), () -> {
            try {
                if (!world.isChunkLoaded(key.x(), key.z())) { snaps.remove(key); return; }
                long now = System.currentTimeMillis();
                snaps.put(key, new Snap(world.getChunkAt(key.x(), key.z()).getChunkSnapshot(false, true, false), now, now));
                trim(now);
            } finally { asked.remove(key); }
        });
    }

    private void trim(long now) {
        snaps.entrySet().removeIf(e -> now - e.getValue().used() > KEEP_MS);
        while (snaps.size() > MAX_CHUNKS) {
            Key oldest = null; long best = Long.MAX_VALUE;
            for (var e : snaps.entrySet()) if (e.getValue().used() < best) { best = e.getValue().used(); oldest = e.getKey(); }
            if (oldest == null) break;
            snaps.remove(oldest);
        }
    }

    /** Internal, not API. */
    public void clear() { snaps.clear(); asked.clear(); }
}
