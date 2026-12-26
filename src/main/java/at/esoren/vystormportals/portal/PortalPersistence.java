package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.integration.PlayerCounts;
import at.esoren.vystormportals.portal.internal.PortalShapes;
import at.esoren.vystormportals.portal.storage.PortalExtras;
import at.esoren.vystormportals.portal.storage.PortalHours;
import at.esoren.vystormportals.portal.storage.PortalStore;
import at.esoren.vystormportals.portal.storage.PortalStyles;
import at.esoren.vystormportals.portal.storage.UnlitPortals;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Loads manual portals and their associated stores. Server thread only. */
final class PortalPersistence {
    private final PortalsPlugin runtime;

    PortalPersistence(PortalsPlugin runtime) { this.runtime = runtime; }

    void load() {
        runtime.store = new PortalStore(runtime.getDataFolder().toPath().resolve("portals.yml"));
        try {
            runtime.portals = runtime.store.load();
            Map<String, Portal> centred = PortalShapes.centred(runtime.portals);
            if (centred != runtime.portals) {
                long moved = runtime.portals.keySet().stream().filter(id -> !centred.get(id).frame().equals(runtime.portals.get(id).frame())).count();
                runtime.portals = centred;
                runtime.store.save(runtime.portals);
                runtime.getLogger().info("Moved " + moved + " even-width portal(s) half a block onto their opening (1.28.1)");
            }
        } catch (Exception failure) {
            runtime.getLogger().severe("Manual portals are read-only until restart. Repair portals.yml: " + failure);
            runtime.store = null;
            runtime.portals = Map.of();
        }
        runtime.styles = new PortalStyles(runtime.getDataFolder().toPath().resolve("styles.yml"), runtime.core.data().files(), runtime.core.data().yaml());
        if (runtime.store != null) runtime.styles.retain(runtime.portals.keySet());
        runtime.hours = new PortalHours(runtime.getDataFolder().toPath().resolve("hours.yml"), runtime.core.data().files(), runtime.core.data().yaml());
        if (runtime.store != null) runtime.hours.retain(runtime.portals.keySet());
        runtime.unlit = new UnlitPortals(runtime.getDataFolder().toPath().resolve("unlit.yml"), runtime.core.data().files(), runtime.core.data().yaml());
        if (runtime.store != null) runtime.unlit.retain(runtime.portals.keySet());
        runtime.extras = new PortalExtras(runtime.getDataFolder().toPath().resolve("portal-extras.yml"), runtime.core.data().files(), runtime.core.data().yaml());
        if (runtime.store != null) runtime.extras.retain(runtime.portals.keySet());
        runtime.counts = new PlayerCounts(runtime.getDataFolder().toPath().resolve("players.yml"), runtime.core.data().files());
        if (runtime.counts.problem() != null) runtime.getLogger().severe(runtime.counts.problem());
    }
}
