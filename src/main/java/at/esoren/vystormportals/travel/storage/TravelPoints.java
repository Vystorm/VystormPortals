package at.esoren.vystormportals.travel.storage;


import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Homes (per player) and warps (server-wide) for travel gates (1.21.0), stored in {@code travel.yml}. Names are
 * 1–32 lowercase letters, digits, underscores or hyphens. Server thread. Internal, not API. */
public final class TravelPoints {
    /** A saved place: world UUID, feet position and view. Internal, not API. */
    public record Point(UUID world, double x, double y, double z, float yaw, float pitch) {}

    static final String NAME = "[a-z0-9_-]{1,32}";
    private final Path file;
    private volatile Map<UUID, TreeMap<String, Point>> homes = new HashMap<>();
    private volatile TreeMap<String, Point> warps = new TreeMap<>();

    private final Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files;
    /** @param files Core's file part, {@code api.data().files()} Internal, not API. */
    public TravelPoints(Path file, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files, Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles) {
        this.files = files;
        this.file = file;
        if (!Files.isRegularFile(file)) return;
        YamlConfiguration yaml = yamlFiles.loadData(file.toFile(), java.util.logging.Logger.getLogger("VystormPortals"));
        ConfigurationSection h = yaml.getConfigurationSection("homes");
        if (h != null) for (String owner : h.getKeys(false)) {
            try {
                UUID id = UUID.fromString(owner);
                ConfigurationSection mine = h.getConfigurationSection(owner);
                if (mine != null) for (String name : mine.getKeys(false)) read(mine.getConfigurationSection(name))
                        .ifPresent(p -> homes.computeIfAbsent(id, k -> new TreeMap<>()).put(name, p));
            } catch (IllegalArgumentException ignored) { }
        }
        ConfigurationSection w = yaml.getConfigurationSection("warps");
        if (w != null) for (String name : w.getKeys(false)) read(w.getConfigurationSection(name)).ifPresent(p -> warps.put(name, p));
    }

    /** A saved point; 1.28.0: a point without yaw or pitch (hand-written or imported) keeps the traveller's own view (NaN). */
    static Optional<Point> read(ConfigurationSection s) {
        if (s == null) return Optional.empty();
        try {
            return Optional.of(new Point(UUID.fromString(s.getString("world", "")), s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
                    s.isSet("yaw") ? (float) s.getDouble("yaw") : Float.NaN, s.isSet("pitch") ? (float) s.getDouble("pitch") : Float.NaN));
        } catch (IllegalArgumentException broken) { return Optional.empty(); }
    }

    static void write(ConfigurationSection s, Point p) {
        s.set("world", p.world().toString()); s.set("x", p.x()); s.set("y", p.y()); s.set("z", p.z());
        if (!Float.isNaN(p.yaw())) s.set("yaw", (double) p.yaw());
        if (!Float.isNaN(p.pitch())) s.set("pitch", (double) p.pitch());
    }

    /** Internal, not API. */
    public static boolean validName(String name) { return name != null && name.matches(NAME); }

    /** Internal, not API. */
    public SortedMap<String, Point> homes(UUID owner) { return Collections.unmodifiableSortedMap(homes.getOrDefault(owner, new TreeMap<>())); }
    /** Internal, not API. */
    public SortedMap<String, Point> warps() { return Collections.unmodifiableSortedMap(warps); }

    /** Internal, not API. */
    public synchronized void setHome(UUID owner, String name, Point point) throws IOException {
        addAll(Map.of(owner, Map.of(name, point)), Map.of());
    }
    /** Internal, not API. */
    public synchronized boolean deleteHome(UUID owner, String name) throws IOException {
        TreeMap<String,Point> mine = new TreeMap<>(homes(owner));
        if (mine.remove(name) == null) return false;
        Map<UUID,TreeMap<String,Point>> next = new HashMap<>(homes);
        if (mine.isEmpty()) next.remove(owner); else next.put(owner,mine);
        save(next,warps);
        return true;
    }
    /** Internal, not API. */
    public void setWarp(String name, Point point) throws IOException { addAll(Map.of(),Map.of(name,point)); }
    /** Internal, not API. */
    public synchronized boolean deleteWarp(String name) throws IOException {
        TreeMap<String,Point> next = new TreeMap<>(warps);
        if (next.remove(name) == null) return false;
        save(homes,next);
        return true;
    }

    /** Internal, not API. */
    public synchronized void addAll(Map<UUID, Map<String, Point>> newHomes, Map<String, Point> newWarps) throws IOException {
        Map<UUID,TreeMap<String,Point>> next = new HashMap<>(homes);
        newHomes.forEach((owner, additions) -> {
            TreeMap<String,Point> mine = new TreeMap<>(homes(owner));
            mine.putAll(additions);
            next.put(owner,mine);
        });
        TreeMap<String,Point> destinations = new TreeMap<>(warps);
        destinations.putAll(newWarps);
        save(next,destinations);
    }

    private void save(Map<UUID,TreeMap<String,Point>> homes, TreeMap<String,Point> warps) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        homes.forEach((owner, mine) -> mine.forEach((name, p) -> write(yaml.createSection("homes." + owner + "." + name), p)));
        warps.forEach((name, p) -> write(yaml.createSection("warps." + name), p));
        Files.createDirectories(file.getParent());
        files.write(file, yaml);
        this.homes = homes;
        this.warps = warps;
    }
}
