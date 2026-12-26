package at.esoren.vystormportals.portal.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Flat and door portals that went out because their frame broke (T-325). They keep name, link, access and styles,
 * like a Nether portal whose counterpart stays where it is, and work again only once they are lit again (flint and
 * steel for a flat frame, {@code /vportal door} for a door). Stored in {@code unlit.yml} so {@code portals.yml} keeps its
 * format for older versions. Server thread. Internal, not API. */
public final class UnlitPortals {
    private final Path file;
    private final Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files;
    private final Set<String> out = new TreeSet<>();

    /** Internal, not API. */
    public UnlitPortals(Path file, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files, Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles) {
        this.file = file;
        this.files = files;
        if (Files.exists(file))
            for (String id : yamlFiles.loadData(file.toFile(), java.util.logging.Logger.getLogger("VystormPortals")).getStringList("unlit"))
                if (id.matches("[a-z0-9_-]{1,40}")) out.add(id);
    }

    /** Internal, not API. */
    public synchronized boolean out(String portal) { return out.contains(portal); }

    /** Puts a portal out ({@code true}) or lights it again; true when that changed anything. Internal, not API. */
    public synchronized boolean put(String portal, boolean unlit) {
        boolean changed = unlit ? out.add(portal) : out.remove(portal);
        if (changed) write();
        return changed;
    }

    /** Internal, not API. */
    public synchronized void retain(Set<String> portals) { if (out.retainAll(portals)) write(); }

    private void write() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("Flat and door portals whose frame broke. Light them again to use them."));
        yaml.set("unlit", List.copyOf(out));
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            files.write(file, yaml);
        } catch (IOException failure) {
            java.util.logging.Logger.getLogger("VystormPortals").warning("Could not save unlit.yml: " + failure);
        }
    }
}
