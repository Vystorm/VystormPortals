package at.esoren.vystormportals.travel.storage;

import at.esoren.vystormportals.travel.internal.TravelGate;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Gate upgrades (1.29.0): every player improves their own travel gates in three tracks, paid in experience levels:
 * the size of the gate, the time it takes to form (5 s down to 1 s by default) and how long it stays open. The
 * values and prices of every level are {@code travel-gates.upgrades.*} in config.yml; a player's levels are kept in
 * {@code upgrades.yml}. With upgrades switched off everybody has level 0 (the first value of each list) and the
 * bought levels stay saved. Server thread. Internal, not API. */
public final class GateUpgrades {
    /** Internal, not API. */
    public enum Track {
        SIZE("size"), BUILD("build-time"), OPEN("open-time");
        /** Internal, not API. */
        public final String key;
        Track(String key) { this.key = key; }
        /** Internal, not API. */
        public static Track of(String word) {
            if (word == null) return null;
            String w = word.toLowerCase(Locale.ROOT);
            for (Track t : values()) if (t.key.equals(w) || t.name().toLowerCase(Locale.ROOT).equals(w)) return t;
            return switch (w) { case "build", "buildtime" -> BUILD; case "open", "opentime", "time" -> OPEN; default -> null; };
        }
    }

    /**
     * travel-gates.upgrades.*: level 0 is what everybody has. {@code costs.get(i)} is the price in experience levels
     * of level {@code i + 1}; a track has as many levels as it has values and prices. Internal, not API. */
    public record Rules(boolean enabled, List<TravelGate.Size> sizes, List<Integer> buildSeconds, List<Integer> openSeconds,
            Map<Track, List<Integer>> costs) {
        static final List<String> SIZES = List.of("1x2", "2x2", "2x3", "3x3");
        static final List<Integer> BUILD = List.of(5, 4, 3, 2, 1), SIZE_COSTS = List.of(10, 20, 30), BUILD_COSTS = List.of(5, 10, 15, 20),
                OPEN_EXTRA = List.of(0, 5, 10, 20), OPEN_COSTS = List.of(5, 10, 20);

        /** Internal, not API. */
        public static Rules read(ConfigurationSection c) {
            String at = "travel-gates.upgrades.";
            int lifetime = Math.clamp(c.getInt("travel-gates.lifetime-seconds", 10), 3, 60);
            List<TravelGate.Size> sizes = new ArrayList<>();
            for (String s : strings(c, at + "size.sizes", SIZES)) sizes.add(TravelGate.Size.parse(s));
            List<Integer> build = new ArrayList<>(), open = new ArrayList<>();
            for (int s : ints(c, at + "build-time.seconds", BUILD)) build.add(Math.clamp(s, 0, 60));
            for (int s : ints(c, at + "open-time.extra-seconds", OPEN_EXTRA)) open.add(Math.clamp(lifetime + Math.max(0, s), 3, 600));
            Map<Track, List<Integer>> costs = new EnumMap<>(Track.class);
            costs.put(Track.SIZE, positive(ints(c, at + "size.costs", SIZE_COSTS)));
            costs.put(Track.BUILD, positive(ints(c, at + "build-time.costs", BUILD_COSTS)));
            costs.put(Track.OPEN, positive(ints(c, at + "open-time.costs", OPEN_COSTS)));
            return new Rules(c.getBoolean(at + "enabled", true), List.copyOf(sizes), List.copyOf(build), List.copyOf(open), costs);
        }

        private static List<String> strings(ConfigurationSection c, String path, List<String> fallback) {
            List<String> list = c.getStringList(path);
            return list.isEmpty() ? fallback : list;
        }
        private static List<Integer> ints(ConfigurationSection c, String path, List<Integer> fallback) {
            List<Integer> list = c.getIntegerList(path);
            return list.isEmpty() ? fallback : list;
        }
        private static List<Integer> positive(List<Integer> list) { return list.stream().map(v -> Math.max(0, v)).toList(); }

        private int values(Track track) {
            return switch (track) { case SIZE -> sizes.size(); case BUILD -> buildSeconds.size(); case OPEN -> openSeconds.size(); };
        }
        /** Highest level of a track: limited by its values and by its prices. Internal, not API. */
        public int maxLevel(Track track) { return Math.max(0, Math.min(values(track) - 1, costs.get(track).size())); }
        /** Experience levels the step to {@code level} costs. Internal, not API. */
        public int cost(Track track, int level) { return costs.get(track).get(level - 1); }
        private int level(Track track, int level) { return enabled ? Math.clamp(level, 0, maxLevel(track)) : 0; }
        TravelGate.Size size(int level) { return sizes.get(level(Track.SIZE, level)); }
        int buildTicks(int level) { return buildSeconds.get(level(Track.BUILD, level)) * 20; }
        int openTicks(int level) { return openSeconds.get(level(Track.OPEN, level)) * 20; }
        /** The value of a level as the menu shows it: "2x3", or seconds. Internal, not API. */
        public String value(Track track, int level) {
            int l = Math.clamp(level, 0, maxLevel(track));
            return switch (track) { case SIZE -> sizes.get(l).toString(); case BUILD -> String.valueOf(buildSeconds.get(l)); case OPEN -> String.valueOf(openSeconds.get(l)); };
        }
    }

    /** Why a purchase did not happen, or that it did. Internal, not API. */
    public enum Outcome { BOUGHT, MAXED, TOO_FEW_LEVELS, OFF, FAILED }

    private final Path file;
    private final AtomicFilesInterface files;
    private final Map<UUID, EnumMap<Track, Integer>> levels = new HashMap<>();
    private volatile Rules rules;

    /** Internal, not API. */
    public GateUpgrades(Path file, Rules rules, AtomicFilesInterface files, Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles) {
        this.file = file; this.rules = rules; this.files = files;
        if (!Files.isRegularFile(file)) return;
        ConfigurationSection all = yamlFiles.loadData(file.toFile(), Logger.getLogger("VystormPortals")).getConfigurationSection("players");
        if (all != null) for (String key : all.getKeys(false)) {
            try {
                EnumMap<Track, Integer> mine = new EnumMap<>(Track.class);
                for (Track t : Track.values()) { int v = all.getInt(key + "." + t.key, 0); if (v > 0) mine.put(t, v); }
                if (!mine.isEmpty()) levels.put(UUID.fromString(key), mine);
            } catch (IllegalArgumentException ignored) { }
        }
    }

    /** Internal, not API. */
    public Rules rules() { return rules; }
    /** Internal, not API. */
    public void rules(Rules next) { rules = next; }

    /** The level the player bought (0 = none), not higher than the track has levels now. Internal, not API. */
    public synchronized int level(UUID player, Track track) {
        EnumMap<Track, Integer> mine = levels.get(player);
        return Math.min(mine == null ? 0 : mine.getOrDefault(track, 0), rules.maxLevel(track));
    }

    /** Internal, not API. */
    public TravelGate.Size size(UUID player) { return rules.size(level(player, Track.SIZE)); }
    /** Internal, not API. */
    public int buildTicks(UUID player) { return rules.buildTicks(level(player, Track.BUILD)); }
    /** Internal, not API. */
    public int openTicks(UUID player) { return rules.openTicks(level(player, Track.OPEN)); }

    /**
     * Buys the next level of a track: {@code levelsNow} experience levels the player has, {@code pay} takes the
     * price. Nothing is taken when the level cannot be saved. Internal, not API. */
    public synchronized Outcome buy(UUID player, Track track, int levelsNow, java.util.function.IntConsumer pay) {
        if (!rules.enabled()) return Outcome.OFF;
        int now = level(player, track);
        if (now >= rules.maxLevel(track)) return Outcome.MAXED;
        int cost = rules.cost(track, now + 1);
        if (levelsNow < cost) return Outcome.TOO_FEW_LEVELS;
        EnumMap<Track, Integer> mine = levels.computeIfAbsent(player, k -> new EnumMap<>(Track.class));
        mine.put(track, now + 1);
        try { save(); }
        catch (IOException failure) {
            if (now == 0) mine.remove(track); else mine.put(track, now);
            Logger.getLogger("VystormPortals").warning("Cannot save upgrades.yml: " + failure.getMessage());
            return Outcome.FAILED;
        }
        if (cost > 0) pay.accept(cost);
        return Outcome.BOUGHT;
    }

    /** Sets a level (admin command); clamped to the track. */
    synchronized void set(UUID player, Track track, int level) throws IOException {
        int value = Math.clamp(level, 0, rules.maxLevel(track));
        EnumMap<Track, Integer> mine = levels.computeIfAbsent(player, k -> new EnumMap<>(Track.class));
        if (value == 0) mine.remove(track); else mine.put(track, value);
        if (mine.isEmpty()) levels.remove(player);
        save();
    }

    private void save() throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        levels.forEach((id, mine) -> mine.forEach((track, level) -> yaml.set("players." + id + "." + track.key, level)));
        Files.createDirectories(file.getParent());
        files.write(file, yaml);
    }
}
