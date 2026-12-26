package at.esoren.vystormportals.travel.storage;


import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Optional portal energy for travel gates (1.21.0): every player has up to {@code max} energy that recharges over time
 * (also while offline); opening a gate costs {@code base + per-100-blocks * distance / 100}, a gate to another world
 * {@code base + other-world}, never more than {@code max} (so a full bar always opens a gate). Stored in
 * {@code energy.yml} as the value at a point in time. Server thread. Internal, not API. */
public final class PortalEnergy {
    /** energy.* settings. Internal, not API. */
    public record Rules(boolean enabled, double max, double perMinute, double base, double per100Blocks, double otherWorld) {
        /** Internal, not API. */
        public static Rules read(ConfigurationSection c) {
            double max = Math.max(1, c.getDouble("travel-gates.energy.max", 100));
            return new Rules(c.getBoolean("travel-gates.energy.enabled", false), max,
                    Math.max(0, c.getDouble("travel-gates.energy.recharge-per-minute", 5)),
                    Math.max(0, c.getDouble("travel-gates.energy.base-cost", 5)),
                    Math.max(0, c.getDouble("travel-gates.energy.cost-per-100-blocks", 1)),
                    Math.max(0, c.getDouble("travel-gates.energy.other-world-cost", 25)));
        }

        /** Cost of a gate over {@code distance} blocks; negative distance = other world. Rounded up, at most max. Internal, not API. */
        public double cost(double distance) {
            double raw = base + (distance < 0 ? otherWorld : per100Blocks * distance / 100.0);
            return Math.min(max, Math.ceil(raw));
        }

        /** Energy after {@code millis} of recharging from {@code value}. Internal, not API. */
        public double recharge(double value, long millis) {
            return Math.min(max, value + perMinute * Math.max(0, millis) / 60000.0);
        }

        /** Whole seconds until {@code value} reaches {@code needed}; 0 when it already has. -1 = never (no recharge). Internal, not API. */
        public long secondsUntil(double value, double needed) {
            if (value >= needed) return 0;
            if (perMinute <= 0) return -1;
            return (long) Math.ceil((needed - value) / perMinute * 60);
        }
    }

    private record Saved(double value, long at) {}

    private final Path file;
    private final Map<UUID, Saved> saved = new HashMap<>();
    private volatile Rules rules;
    private boolean dirty;

    private final Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files;
    /** @param files Core's file part, {@code api.data().files()} Internal, not API. */
    public PortalEnergy(Path file, Rules rules, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files, Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles) {
        this.files = files;
        this.file = file;
        this.rules = rules;
        if (Files.isRegularFile(file)) {
            ConfigurationSection all = yamlFiles.loadData(file.toFile(), java.util.logging.Logger.getLogger("VystormPortals")).getConfigurationSection("energy");
            if (all != null) for (String key : all.getKeys(false)) {
                try {
                    saved.put(UUID.fromString(key), new Saved(all.getDouble(key + ".value"), all.getLong(key + ".at")));
                } catch (IllegalArgumentException ignored) { }
            }
        }
    }

    /** Internal, not API. */
    public Rules rules() { return rules; }
    /** Internal, not API. */
    public void rules(Rules next) { rules = next; }

    /** Current energy of a player (new players start full). Internal, not API. */
    public synchronized double current(UUID player, long now) {
        Saved s = saved.get(player);
        return s == null ? rules.max() : rules.recharge(s.value(), now - s.at());
    }

    /** Takes {@code amount} if the player has it; false (and nothing taken) otherwise. Internal, not API. */
    public synchronized boolean take(UUID player, double amount, long now) throws IOException {
        double value = current(player, now);
        if (value + 1e-9 < amount) return false;
        saved.put(player, new Saved(value - amount, now));
        dirty = true;
        return true;
    }

    /** Internal, not API. */
    public synchronized boolean replace(UUID player, double credit, double price, long now) {
        if (credit == 0 && price == 0) return true;
        double available = Math.min(rules.max(),current(player,now) + credit);
        if (available + 1e-9 < price) return false;
        saved.put(player,new Saved(available - price,now));
        dirty = true;
        return true;
    }

    /** Gives back {@code amount} (a gate nobody used). Internal, not API. */
    public synchronized void refund(UUID player, double amount, long now) throws IOException {
        saved.put(player, new Saved(Math.min(rules.max(), current(player, now) + amount), now));
        dirty = true;
    }

    /**
     * Writes {@code energy.yml} when something changed since the last write (1.29.0). Taking and giving back energy
     * only change the values in memory; the gates write them every few seconds and when the plugin stops, so opening
     * a gate no longer writes a file inside the server tick. Internal, not API. */
    public synchronized void flush(long now) throws IOException {
        if (!dirty) return;
        dirty = false;
        try { save(now); }
        catch (IOException failure) { dirty = true; throw failure; }
    }

    /** Internal, not API. */
    public synchronized boolean dirty() { return dirty; }

    /** Number of players whose energy is kept in {@code energy.yml} (everyone else is full). Internal, not API. */
    public synchronized int stored() { return saved.size(); }

    /**
     * Writes {@code energy.yml}. Players whose bar has filled up again are left out: a player without an entry starts
     * full, so they see the same value, and the file holds only players who used a gate recently instead of everyone
     * who ever did.
     */
    private void save(long now) throws IOException {
        saved.entrySet().removeIf(e -> rules.recharge(e.getValue().value(), now - e.getValue().at()) >= rules.max());
        YamlConfiguration yaml = new YamlConfiguration();
        saved.forEach((id, s) -> { yaml.set("energy." + id + ".value", s.value()); yaml.set("energy." + id + ".at", s.at()); });
        Files.createDirectories(file.getParent());
        files.write(file, yaml);
    }
}
