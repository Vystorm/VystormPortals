package at.esoren.vystormportals;

import org.bukkit.plugin.java.JavaPlugin;

/** Bukkit entry point. Checks the Core version and starts the Core-backed implementation. */
public final class PortalsBootstrap extends JavaPlugin {
    /** 0.84.0: Core switches the gameplay features of setup.yml off on a fresh install (older Cores ignore that section). */
    static final String MIN_CORE = "0.84.0";
    private Object delegate;
    private Runnable shutdown;

    /** Returns the Core-backed implementation, or null before it started or after shutdown. */
    public Object fullPlugin() {
        return delegate;
    }

    @Override public void onEnable() {
        if (!Vystorm.vystorm_core.CoreApi.atLeast(MIN_CORE)) {
            getLogger().severe("Vystorm Core " + MIN_CORE + " or newer required");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        PortalsPlugin full = new PortalsPlugin(this);
        delegate = full;
        shutdown = full::onDisable;
        full.onEnable();
    }

    @Override public void onDisable() {
        delegate = null;
        if (shutdown != null) shutdown.run();
        shutdown = null;
    }
}
