package at.esoren.vystormportals.integration;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Per player the last known name and the trips through manual portals and travel gates (1.26.0, for the rankings
 * {@code portals:travels} and the names of {@code portals:built}), kept in {@code players.yml}. Counting starts with
 * 1.26.0; older versions do not read the file. A change only marks the store as changed: the plugin writes it at most
 * once a minute off the server thread and once more when it stops. An unreadable file is set aside under another name
 * and never overwritten. Server thread only, except {@link #write(Snapshot)}. Internal, not API. */
public final class PlayerCounts {
    static final int FORMAT = 1;

    /** One player: last known name and trips. */
    static final class Counts {
        String name;
        long travels;

        Counts(String name) { this.name = name; }
    }

    /** What {@link #write} puts on disk, taken on the server thread. Internal, not API. */
    public record Snapshot(long version, byte[] bytes) {}

    private final Path file;
    private final AtomicFilesInterface files;
    private final Map<UUID, Counts> players = new LinkedHashMap<>();
    private String problem;
    private long version, written;
    private boolean dirty;

    /** Internal, not API. */
    public PlayerCounts(Path file, AtomicFilesInterface files) {
        this.file = file;
        this.files = files;
        load();
    }

    private void load() {
        if (file == null || !Files.exists(file)) return;
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | InvalidConfigurationException broken) {
            Path aside = files.moveAside(file);
            problem = "players.yml could not be read and was kept as " + (aside == null ? file.getFileName() : aside.getFileName()) + " ("
                    + (broken.getMessage() == null ? broken.getClass().getSimpleName() : broken.getMessage().lines().findFirst().orElse(""))
                    + "); trips are not counted until it is fixed and the server restarts";
            return;
        }
        ConfigurationSection section = yaml.getConfigurationSection("players");
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            ConfigurationSection row = section.getConfigurationSection(key);
            if (row == null) continue;
            UUID id;
            try { id = UUID.fromString(key); } catch (IllegalArgumentException notAPlayer) { continue; }
            Counts counts = new Counts(row.getString("name"));
            counts.travels = Math.max(0, row.getLong("travels"));
            players.put(id, counts);
        }
    }

    /** The reason the file could not be read at start, null when it was fine or missing. Internal, not API. */
    public String problem() { return problem; }

    /** Remembers the player's current name (join, a trip); a known name writes nothing. Internal, not API. */
    public synchronized void name(UUID player, String name) {
        if (player == null || name == null || name.isBlank() || problem != null) return;
        Counts counts = players.get(player);
        if (counts == null) players.put(player, new Counts(name));
        else if (name.equals(counts.name)) return;
        else counts.name = name;
        changed();
    }

    /** One trip through a manual portal or a travel gate. Internal, not API. */
    public synchronized void travelled(UUID player, String name) {
        if (player == null || problem != null) return;
        Counts counts = players.computeIfAbsent(player, id -> new Counts(name));
        if (name != null && !name.isBlank()) counts.name = name;
        counts.travels++;
        changed();
    }

    private void changed() { dirty = true; version++; }

    /** The last known name, null when the player never joined since 1.26.0. Internal, not API. */
    public synchronized String nameOf(UUID player) {
        Counts counts = players.get(player);
        return counts == null ? null : counts.name;
    }

    synchronized long travels(UUID player) {
        Counts counts = players.get(player);
        return counts == null ? 0 : counts.travels;
    }

    /** Players who travelled, most trips first (ties keep the order in which players were first counted). */
    synchronized List<Map.Entry<UUID, Counts>> topTravels(int n) {
        List<Map.Entry<UUID, Counts>> rows = new ArrayList<>();
        for (Map.Entry<UUID, Counts> e : players.entrySet()) if (e.getValue().travels > 0) rows.add(e);
        rows.sort(Comparator.comparingLong((Map.Entry<UUID, Counts> e) -> e.getValue().travels).reversed());
        return rows.size() > n ? rows.subList(0, n) : rows;
    }

    /** The changes to write, or null when nothing changed since the last call (server thread). Internal, not API. */
    public synchronized Snapshot takeChanges() {
        if (!dirty || problem != null) return null;
        dirty = false;
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("Vystorm Portals: last known name and trips of each player, for the rankings portals:travels and portals:built.",
                "Written by the plugin; stop the server before editing."));
        yaml.set("format", FORMAT);
        yaml.createSection("players");
        for (Map.Entry<UUID, Counts> e : players.entrySet()) {
            String base = "players." + e.getKey();
            if (e.getValue().name != null) yaml.set(base + ".name", e.getValue().name);
            yaml.set(base + ".travels", e.getValue().travels);
        }
        return new Snapshot(version, yaml.saveToString().getBytes(StandardCharsets.UTF_8));
    }

    /** Writes a snapshot atomically; an older snapshot than one already written is skipped (any thread). */
    private final Object writing = new Object();

    /** Internal, not API. */
    public void write(Snapshot snapshot) throws IOException {
        synchronized (writing) { writeNow(snapshot); }
    }

    private void writeNow(Snapshot snapshot) throws IOException {
        if (snapshot == null || snapshot.version() < written) return;
        Files.createDirectories(file.getParent());
        files.write(file, snapshot.bytes());
        written = snapshot.version();
    }

    /** After a failed write: the changes are written again next time (server thread). Internal, not API. */
    public synchronized void failed() { dirty = true; }
}
