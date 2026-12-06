package at.esoren.vystormportals;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class PortalsBootstrap extends JavaPlugin {
    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)(?:[-+].+)?");
    private Object delegate;
    private Runnable shutdown;

    static boolean compatible(String version) {
        Matcher match = VERSION.matcher(version);
        if (!match.matches()) return false;
        try {
            return Integer.parseInt(match.group(1)) > 0 || Integer.parseInt(match.group(2)) >= 66;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    /** Returns the Core-backed implementation, or null in Lite mode or after shutdown. */
    public Object fullPlugin() {
        return delegate;
    }

    @Override public void onEnable() {
        Plugin core = getServer().getPluginManager().getPlugin("vystorm_core");
        if (core != null && core.isEnabled() && compatible(core.getDescription().getVersion())) {
            PortalsPlugin full = new PortalsPlugin(this);
            delegate = full;
            shutdown = full::onDisable;
            full.onEnable();
        } else {
            new LiteMode().enable(this);
        }
    }

    @Override public void onDisable() {
        delegate = null;
        if (shutdown != null) shutdown.run();
        shutdown = null;
    }
}
