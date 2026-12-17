package at.esoren.vystormportals.trips.storage;

import at.esoren.vystormportals.trips.PortalTrip;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;

/** Internal, not API. */
public final class TripStore {
    private final Path file;
    private volatile Map<String, PortalTrip> trips = new LinkedHashMap<>();
    private final Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files;
    /** @param files Core's file part, {@code api.data().files()} Internal, not API. */
    public TripStore(Path file, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files) throws Exception {
        this.files = files;
        this.file = file; if (!Files.exists(file)) return;
        YamlConfiguration yaml = new YamlConfiguration(); yaml.load(file.toFile());
        if (!yaml.isInt("schema") || yaml.getInt("schema") != 1) throw new IOException("Unsupported trip schema");
        var root = yaml.getConfigurationSection("trips"); if (root == null) throw new IOException("Missing trips");
        for (String key : root.getKeys(false)) {
            var row = root.getConfigurationSection(key); if (row == null) throw new IOException("Invalid trip");
            if (!row.isString("id") || !row.isString("owner") || !row.isList("stops")
                    || row.getList("stops").stream().anyMatch(stop -> !(stop instanceof String)))
                throw new IOException("Invalid trip fields");
            PortalTrip trip = new PortalTrip(row.getString("id"), UUID.fromString(row.getString("owner")), row.getStringList("stops"));
            if (trips.put(key(trip.owner(),trip.id()),trip) != null || trips.size() > 256) throw new IOException("Duplicate/excess trips");
            if (all(trip.owner()).size() > 16) throw new IOException("Excess trips for player");
        }
    }
    private static String key(UUID owner,String id) { return owner + "/" + id; }
    /** Internal, not API. */
    public PortalTrip get(UUID owner,String id) { return trips.get(key(owner,id)); }
    /** Internal, not API. */
    public List<PortalTrip> all(UUID owner) { return trips.values().stream().filter(trip -> trip.owner().equals(owner)).toList(); }
    /** Internal, not API. */
    public int limit(UUID owner, String id) {
        if (get(owner,id) != null) return 0;
        if (all(owner).size() >= 16) return 16;
        return trips.size() >= 256 ? 256 : 0;
    }
    /** Internal, not API. */
    public synchronized Map<String,PortalTrip> renameStop(String old, String name) throws IOException {
        Map<String,PortalTrip> before = trips;
        Map<String,PortalTrip> next = new LinkedHashMap<>(trips);
        next.replaceAll((key, trip) -> trip.stops().contains(old)
                ? new PortalTrip(trip.id(), trip.owner(), trip.stops().stream().map(s -> s.equals(old) ? name : s).toList())
                : trip);
        if (next.equals(before)) return Map.of();
        save(next);
        return before;
    }
    /** Internal, not API. */
    public synchronized void restoreStops(Map<String,PortalTrip> before) throws IOException {
        if (!before.isEmpty()) save(before);
    }
    /** Internal, not API. */
    public synchronized void put(PortalTrip trip) throws IOException {
        Map<String,PortalTrip> next = new LinkedHashMap<>(trips); next.put(key(trip.owner(),trip.id()),trip);
        if (next.size() > 256 || next.values().stream().filter(t -> t.owner().equals(trip.owner())).count() > 16)
            throw new IllegalArgumentException("limit");
        save(next);
    }
    /** Internal, not API. */
    public synchronized void remove(PortalTrip trip) throws IOException {
        Map<String,PortalTrip> next = new LinkedHashMap<>(trips); next.remove(key(trip.owner(),trip.id())); save(next);
    }
    private void save(Map<String,PortalTrip> next) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration(); yaml.set("schema",1); yaml.createSection("trips"); int index = 0;
        for (PortalTrip trip : next.values()) {
            String p = "trips." + index++ + "."; yaml.set(p+"id",trip.id()); yaml.set(p+"owner",trip.owner().toString()); yaml.set(p+"stops",trip.stops());
        }
        Files.createDirectories(file.getParent()); files.write(file,yaml.saveToString().getBytes(StandardCharsets.UTF_8)); trips = next;
    }
}
