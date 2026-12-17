package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.integration.PlayerCounts;
import at.esoren.vystormportals.integration.PortalsPlaceholders;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Registers travel rankings, resolves owner names and saves player counts. Server thread only. */
final class PortalRankings {
    private final PortalsPlugin runtime;

    PortalRankings(PortalsPlugin runtime) { this.runtime = runtime; }

    private boolean rankingsOn() { return PortalSwitches.on(runtime.getConfig(), PortalSwitches.RANKINGS); }

    /**
     * Declares the rankings on a Core with the capability {@code placeholder-rankings} (0.67.0); on an older Core
     * nothing happens. At start and after every reload, so {@code rankings.enabled} and
     * {@code manual-portals.enabled} apply without a restart.
     */
    void applyRankings() {
        if (runtime.core == null) return;
        boolean has;
        try { has = CoreApi.has("placeholder-rankings"); } catch (RuntimeException | LinkageError old) { has = false; }
        PortalsPlaceholders.rankings(runtime.core.placeholders(), runtime.owner, has, rankingsOn(), PortalSwitches.manual(runtime.getConfig()), runtime.counts,
                () -> runtime.portals, id -> runtime.counts.nameOf(id), runtime.lang, runtime.getLogger());
    }

    /** One trip through a manual portal or a travel gate, for portals:travels (counted while rankings.enabled is on). */
    void travelled(Player player) {
        if (runtime.counts != null && player != null && rankingsOn()) runtime.counts.travelled(player.getUniqueId(), player.getName());
    }

    /** Names for portals:built: owners not yet in players.yml are looked up once at start, never inside the ranking. */
    void ownerNames() {
        if (runtime.counts == null || !rankingsOn()) return;
        for (Portal portal : runtime.portals.values()) {
            if (runtime.counts.nameOf(portal.owner()) != null) continue;
            String name = runtime.getServer().getOfflinePlayer(portal.owner()).getName();
            if (name != null) runtime.counts.name(portal.owner(), name);
        }
    }

    void rememberName(PlayerJoinEvent event) {
        if (runtime.counts != null && rankingsOn()) runtime.counts.name(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    /** At most once a minute: writes players.yml off the server thread when something changed. */
    void saveCounts() {
        PlayerCounts store = runtime.counts;
        PlayerCounts.Snapshot changes = store == null ? null : store.takeChanges();
        if (changes == null) return;
        runtime.tasks.async(() -> {
            try { store.write(changes); }
            catch (java.io.IOException failure) {
                runtime.getLogger().warning("Could not save players.yml: " + failure.getMessage());
                runtime.tasks.later(1, store::failed);
            }
        });
    }
    /** What the portals placeholders read, looked up at call time (gates is null while the plugin is off). */
    PortalsPlaceholders.Source placeholderSource() {
        return new PortalsPlaceholders.Source() {
            public boolean gatesOn() { return runtime.gates != null && runtime.gates.enabled(); }
            public boolean energyOn() { return runtime.gates != null && runtime.gates.energyRules().enabled(); }
            public boolean homesOn() { return PortalSwitches.on(runtime.getConfig(), PortalSwitches.HOMES); }
            public boolean warpsOn() { return PortalSwitches.on(runtime.getConfig(), PortalSwitches.WARPS); }
            public boolean manualOn() { return PortalSwitches.manual(runtime.getConfig()); }
            public double energy(UUID player) { return runtime.gates.energyNow(player); }
            public double energyMax() { return runtime.gates.energyRules().max(); }
            public long secondsUntilFull(UUID player) {
                var rules = runtime.gates.energyRules();
                return rules.secondsUntil(runtime.gates.energyNow(player), rules.max());
            }
            public int homes(UUID player) { return runtime.gates.points().homes(player).size(); }
            public int maxHomes(Player player) { return runtime.gates.maxHomes(player); }
            public int warps() { return runtime.gates.points().warps().size(); }
            public Map<String, Portal> portals() { return runtime.portals; }
            public boolean open(Portal portal) { return (!PortalSwitches.maintenance(runtime.getConfig()) || !portal.paused()) && runtime.hoursOpen(portal); }
        };
    }
}
