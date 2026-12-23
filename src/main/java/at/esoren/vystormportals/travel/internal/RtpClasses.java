package at.esoren.vystormportals.travel.internal;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;

/** The random teleport settings and distance classes of config.yml (1.35.0). Any thread. Internal, not API. */
public final class RtpClasses {
    private RtpClasses() {}

    /**
     * One distance class: spots between {@code min} and {@code max} blocks from the player (or from the spawn of the
     * world when {@code fromSpawn}), in {@code world} (null = the player's world). Internal, not API. */
    public record Spot(String name, int min, int max, boolean fromSpawn, String world, int cooldownSeconds, String permission, boolean energy) {}

    /** random-teleport.* settings. Internal, not API. */
    public record Settings(Map<String, Spot> classes, int attempts, int distanceAhead, int holeSize, int area, double relief,
                           String frameBlock, boolean marker, boolean takeOthersAlong, boolean returnGate) {
        /** The first class: what {@code /rtp} without a class uses. Internal, not API. */
        public String defaultClass() { return classes.keySet().iterator().next(); }

        /** Reads random-teleport.* from the plugin config; missing or broken values use the shipped ones. Internal, not API. */
        public static Settings read(ConfigurationSection root) {
            ConfigurationSection c = root.getConfigurationSection("random-teleport");
            if (c == null) c = new org.bukkit.configuration.MemoryConfiguration();   // empty: every getter falls back
            Map<String, Spot> classes = new LinkedHashMap<>();
            ConfigurationSection list = c.getConfigurationSection("classes");
            if (list != null) for (String key : list.getKeys(false)) {
                String name = key.toLowerCase(Locale.ROOT);
                ConfigurationSection s = list.getConfigurationSection(key);
                if (s == null || !name.matches("[a-z0-9_-]{1,32}")) continue;
                classes.put(name, spot(name, s.getInt("min", 300), s.getInt("max", 1000), s.getString("from", "player"),
                        s.getString("world", ""), s.getInt("cooldown-seconds", 60), s.getString("permission", ""), s.getBoolean("energy", true)));
            }
            if (classes.isEmpty()) {
                classes.put("near", spot("near", 300, 1000, "player", "", 30, "", true));
                classes.put("medium", spot("medium", 1000, 5000, "player", "", 120, "", true));
                classes.put("far", spot("far", 5000, 20000, "player", "", 600, "", true));
            }
            return new Settings(Collections.unmodifiableMap(classes),
                    Math.clamp(c.getInt("attempts", 16), 1, 64),
                    Math.clamp(c.getInt("distance-ahead", 10), 2, 16),
                    Math.clamp(c.getInt("preview.hole-size", 3), 1, 3),
                    Math.clamp(c.getInt("preview.area", 9), 3, 24),
                    Math.clamp(c.getDouble("preview.relief", .5), .1, 2),
                    c.getString("preview.frame-block", "polished_blackstone"),
                    c.getBoolean("preview.marker", true),
                    c.getBoolean("take-others-along", true),
                    c.getBoolean("return", false));
        }

        private static Spot spot(String name, int min, int max, String from, String world, int cooldown, String permission, boolean energy) {
            int lo = Math.clamp(Math.min(min, max), 0, 1_000_000), hi = Math.clamp(Math.max(min, max), 0, 1_000_000);
            String w = world == null || world.isBlank() ? null : world.strip();
            String p = permission == null || permission.isBlank() ? null : permission.strip();
            return new Spot(name, lo, hi, w != null || "spawn".equalsIgnoreCase(from), w, Math.clamp(cooldown, 0, 86_400), p, energy);
        }
    }
}
