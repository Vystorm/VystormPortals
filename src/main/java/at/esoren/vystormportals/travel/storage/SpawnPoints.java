package at.esoren.vystormportals.travel.storage;


import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The spawn points of {@code /setspawn} (1.28.0), stored in {@code spawn.yml}: the spawn and the optional first-join
 * spawn ({@code /setspawn first}), each one for the whole server and one per world. Until a spawn is set,
 * {@code /spawn} uses the world's own spawn; until a first-join spawn is set, new players go to the spawn. Points are
 * exact: position as doubles, yaw and pitch. Server thread. Internal, not API. */
public final class SpawnPoints {
    /** spawn.scope: one spawn for the server, or one per world. Internal, not API. */
    public enum Scope {
        SERVER, WORLD;
        /** Internal, not API. */
        public static Scope read(ConfigurationSection c) {
            return "world".equalsIgnoreCase(c == null ? null : c.getString("spawn.scope", "server")) ? WORLD : SERVER;
        }
    }

    /** Which point: the spawn of /spawn, or the first-join spawn. Internal, not API. */
    public enum Kind {
        SPAWN("server", "worlds"), FIRST("first-server", "first-worlds");
        final String serverKey, worldsKey;
        Kind(String serverKey, String worldsKey) { this.serverKey = serverKey; this.worldsKey = worldsKey; }
    }

    private final Path file;
    private final Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files;
    private final Map<Kind, TravelPoints.Point> server = new EnumMap<>(Kind.class);
    private final Map<Kind, Map<UUID, TravelPoints.Point>> worlds = new EnumMap<>(Kind.class);

    /** Internal, not API. */
    public SpawnPoints(Path file, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files, Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles) {
        this.file = file;
        this.files = files;
        for (Kind k : Kind.values()) worlds.put(k, new HashMap<>());
        if (file == null || !Files.isRegularFile(file)) return;
        YamlConfiguration yaml = yamlFiles.loadData(file.toFile(), java.util.logging.Logger.getLogger("VystormPortals"));
        for (Kind k : Kind.values()) {
            TravelPoints.read(yaml.getConfigurationSection(k.serverKey)).ifPresent(p -> server.put(k, p));
            ConfigurationSection w = yaml.getConfigurationSection(k.worldsKey);
            if (w != null) for (String key : w.getKeys(false)) {
                try { TravelPoints.read(w.getConfigurationSection(key)).ifPresent(p -> worlds.get(k).put(UUID.fromString(key), p)); }
                catch (IllegalArgumentException ignored) { }
            }
        }
    }

    /**
     * The spawn {@code /spawn} leads to for a player in {@code world}: with scope SERVER the server spawn, with WORLD the
     * spawn of that world; empty when none was set (the caller then uses the world's own spawn). Internal, not API. */
    public Optional<TravelPoints.Point> resolve(Scope scope, UUID world) { return resolve(Kind.SPAWN, scope, world); }

    /** Internal, not API. */
    public synchronized Optional<TravelPoints.Point> resolve(Kind kind, Scope scope, UUID world) {
        return Optional.ofNullable(scope == Scope.WORLD ? worlds.get(kind).get(world) : server.get(kind));
    }

    /** Sets the spawn for the scope (WORLD: of the point's world) and saves. */
    void set(Scope scope, TravelPoints.Point point) throws IOException { set(Kind.SPAWN, scope, point); }

    /** Internal, not API. */
    public synchronized void set(Kind kind, Scope scope, TravelPoints.Point point) throws IOException {
        if (scope == Scope.WORLD) worlds.get(kind).put(point.world(), point); else server.put(kind, point);
        save();
    }

    /** Removes the point of the scope (WORLD: of {@code world}); false when there was none. Internal, not API. */
    public synchronized boolean clear(Kind kind, Scope scope, UUID world) throws IOException {
        boolean had = scope == Scope.WORLD ? worlds.get(kind).remove(world) != null : server.remove(kind) != null;
        if (had) save();
        return had;
    }

    private void save() throws IOException {
        if (file == null) return;
        YamlConfiguration yaml = new YamlConfiguration();
        for (Kind k : Kind.values()) {
            if (server.get(k) != null) TravelPoints.write(yaml.createSection(k.serverKey), server.get(k));
            worlds.get(k).forEach((id, p) -> TravelPoints.write(yaml.createSection(k.worldsKey + "." + id), p));
        }
        Files.createDirectories(file.getParent());
        files.write(file, yaml);
    }
}
