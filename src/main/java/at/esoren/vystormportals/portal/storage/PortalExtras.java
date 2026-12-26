package at.esoren.vystormportals.portal.storage;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Per portal (1.33.0) more destinations besides its link, chosen at random or in turn ({@link Mode}), and commands that
 * run when somebody comes through. Kept in {@code portal-extras.yml} next to {@code portals.yml}, so the portal file
 * stays as it is. Server thread. Internal, not API. */
public final class PortalExtras {
    /** How a portal with more than one destination picks one. Internal, not API. */
    public enum Mode { RANDOM, ROTATE;
        static Mode parse(String text) {
            for (Mode m : values()) if (m.name().equalsIgnoreCase(text == null ? "" : text.strip())) return m;
            return RANDOM;
        }
    }

    /** A command: {@code console} runs it as the server console, else as the player who travelled. Internal, not API. */
    public record Command(boolean console, String line) {
        /** Internal, not API. */
        public Command {
            line = line == null ? "" : line.strip();
            if (line.startsWith("/")) line = line.substring(1).strip();
            if (line.isEmpty() || line.length() > 256) throw new IllegalArgumentException("command");
        }
        /** Internal, not API. */
        public String stored() { return (console ? "console: " : "player: ") + line; }
        static Command parse(String stored) {
            String text = stored == null ? "" : stored.strip();
            if (text.regionMatches(true, 0, "console:", 0, 8)) return new Command(true, text.substring(8));
            if (text.regionMatches(true, 0, "player:", 0, 7)) return new Command(false, text.substring(7));
            return new Command(true, text);
        }
    }

    /** Internal, not API. */
    public record Extra(List<String> destinations, Mode mode, List<Command> commands) {
        static final Extra NONE = new Extra(List.of(), Mode.RANDOM, List.of());
        /** Internal, not API. */
        public Extra {
            destinations = List.copyOf(new LinkedHashSet<>(destinations));
            mode = mode == null ? Mode.RANDOM : mode;
            commands = List.copyOf(commands);
        }
        boolean plain() { return destinations.isEmpty() && commands.isEmpty() && mode == Mode.RANDOM; }
    }

    /** Internal, not API. */
    public static final int MAX_DESTINATIONS = 16, MAX_COMMANDS = 16;

    private final Path file;
    private final AtomicFilesInterface files;
    private final Map<String, Extra> extras = new TreeMap<>();
    private final Map<String, Integer> turns = new HashMap<>();
    private final Random random;

    /** Internal, not API. */
    public PortalExtras(Path file, AtomicFilesInterface files, Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles) { this(file, files, yamlFiles, new Random()); }
    PortalExtras(Path file, AtomicFilesInterface files, Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles, Random random) {
        this.file = file; this.files = files; this.random = random;
        extras.putAll(load(file, yamlFiles));
    }

    /** Internal, not API. */
    public synchronized Extra of(String portal) { return extras.getOrDefault(portal, Extra.NONE); }

    /** Internal, not API. */
    public synchronized void set(String portal, Extra extra) throws IOException {
        if (extra.plain()) extras.remove(portal); else extras.put(portal, extra);
        save();
    }

    /**
     * The destination for one passage: the link and every extra destination that {@code usable} accepts, picked at
     * random or in turn. Null when none is usable. With no extra destinations this is just the link. Internal, not API. */
    public synchronized String pick(String portal, String link, Predicate<String> usable) {
        List<String> pool = new ArrayList<>();
        if (link != null && usable.test(link)) pool.add(link);
        for (String id : of(portal).destinations()) if (!id.equals(link) && !id.equals(portal) && usable.test(id)) pool.add(id);
        if (pool.size() <= 1) return pool.isEmpty() ? null : pool.getFirst();
        if (of(portal).mode() == Mode.ROTATE) {
            int turn = turns.merge(portal, 1, Integer::sum) - 1;
            return pool.get(Math.floorMod(turn, pool.size()));
        }
        return pool.get(random.nextInt(pool.size()));
    }

    /** True when {@code destination} is the link or one of the extra destinations of {@code portal}. Internal, not API. */
    public synchronized boolean leadsTo(String portal, String link, String destination) {
        return destination != null && (destination.equals(link) || of(portal).destinations().contains(destination));
    }

    /** A portal was renamed: its entry and every mention of it move along. Internal, not API. */
    public synchronized void rename(String from, String to) throws IOException {
        Map<String, Extra> next = new TreeMap<>();
        extras.forEach((id, extra) -> next.put(id.equals(from) ? to : id, new Extra(
                extra.destinations().stream().map(d -> d.equals(from) ? to : d).toList(), extra.mode(), extra.commands())));
        extras.clear(); extras.putAll(next);
        Integer turn = turns.remove(from);
        if (turn != null) turns.put(to, turn);
        save();
    }

    /** Drops entries and destinations of portals that no longer exist; saves only when something changed. Internal, not API. */
    public synchronized void retain(Set<String> portals) {
        boolean changed = extras.keySet().retainAll(portals);
        for (Map.Entry<String, Extra> entry : extras.entrySet()) {
            List<String> kept = entry.getValue().destinations().stream().filter(portals::contains).toList();
            if (kept.size() != entry.getValue().destinations().size()) {
                entry.setValue(new Extra(kept, entry.getValue().mode(), entry.getValue().commands()));
                changed = true;
            }
        }
        if (extras.values().removeIf(Extra::plain)) changed = true;
        turns.keySet().retainAll(portals);
        if (changed) try { save(); } catch (IOException ignored) { /* retried on the next change */ }
    }

    /** The command line with {player}, {uuid}, {portal}, {destination}, {world}, {x}, {y}, {z} filled in. Internal, not API. */
    public static String fill(String line, Map<String, String> values) {
        String out = line;
        for (Map.Entry<String, String> v : values.entrySet()) out = out.replace("{" + v.getKey() + "}", v.getValue());
        return out;
    }

    private void save() throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("More destinations and entry commands per portal (portal menu). Written by VystormPortals."));
        yaml.createSection("portals");
        extras.forEach((id, e) -> {
            if (!e.destinations().isEmpty()) yaml.set("portals." + id + ".destinations", e.destinations());
            yaml.set("portals." + id + ".mode", e.mode().name().toLowerCase(Locale.ROOT));
            if (!e.commands().isEmpty()) yaml.set("portals." + id + ".commands", e.commands().stream().map(Command::stored).toList());
        });
        Files.createDirectories(file.getParent());
        files.write(file, yaml);
    }

    static Map<String, Extra> load(Path file, Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles) {
        Map<String, Extra> out = new TreeMap<>();
        if (file == null || !Files.exists(file)) return out;
        YamlConfiguration yaml = yamlFiles.loadData(file.toFile(), java.util.logging.Logger.getLogger("VystormPortals"));
        ConfigurationSection all = yaml.getConfigurationSection("portals");
        if (all != null) for (String id : all.getKeys(false)) {
            ConfigurationSection s = all.getConfigurationSection(id);
            if (s == null || !id.matches("[a-z0-9_-]{1,40}")) continue;
            List<String> destinations = s.getStringList("destinations").stream().map(d -> d.strip().toLowerCase(Locale.ROOT))
                    .filter(d -> d.matches("[a-z0-9_-]{1,40}") && !d.equals(id)).limit(MAX_DESTINATIONS).toList();
            List<Command> commands = new ArrayList<>();
            for (String line : s.getStringList("commands")) {
                if (commands.size() >= MAX_COMMANDS) break;
                try { commands.add(Command.parse(line)); } catch (IllegalArgumentException skipped) { /* empty line */ }
            }
            Extra extra = new Extra(destinations, Mode.parse(s.getString("mode")), commands);
            if (!extra.plain()) out.put(id, extra);
        }
        return out;
    }
}
