package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.storage.PortalHours;
import at.esoren.vystormportals.portal.storage.PortalStyles;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Checks opening hours and displays time and ambient effects. Server thread only. */
final class PortalSchedule {
    private final PortalsPlugin runtime;

    PortalSchedule(PortalsPlugin runtime) { this.runtime = runtime; }

    /** Local time for opening hours: setting opening-hours.timezone, else the server's zone. */
    void validateSettings() {
        var links = runtime.getConfig().getConfigurationSection("world-links");
        if (links != null) for (String source : links.getKeys(false)) {
            var routes = links.getConfigurationSection(source);
            if (routes == null) { runtime.getLogger().warning("Invalid world-links entry: " + source); continue; }
            for (String key : routes.getKeys(false)) {
                String name = routes.getString(key,"");
                World target = runtime.getServer().getWorld(name);
                boolean known = runtime.getServer().getWorlds().stream().anyMatch(w -> w.getUID().toString().equals(source));
                String type = target == null ? "" : switch(target.getEnvironment()) {
                    case NORMAL -> "overworld"; case NETHER -> "nether"; case THE_END -> "end"; default -> "";
                };
                if (!known || !key.equals(type)) runtime.getLogger().warning("Invalid world mapping " + source + "." + key + " -> " + name);
            }
        }
        String zone = runtime.getConfig().getString("opening-hours.timezone", "");
        if (zone != null && !zone.isBlank()) try { java.time.ZoneId.of(zone.strip()); }
        catch (java.time.DateTimeException invalid) { runtime.getLogger().warning("Invalid opening-hours.timezone " + zone + ". Using " + java.time.ZoneId.systemDefault()); }
    }
    java.time.ZoneId zone() {
        String zone = runtime.getConfig().getString("opening-hours.timezone", "");
        try {
            return zone == null || zone.isBlank() ? java.time.ZoneId.systemDefault() : java.time.ZoneId.of(zone.strip());
        } catch (java.time.DateTimeException invalid) {
            return java.time.ZoneId.systemDefault();
        }
    }
    java.time.LocalDateTime localNow() { return java.time.LocalDateTime.now(zone()); }
    /** Inside its opening hours (or without any); timed portals off = always. */
    boolean hoursOpen(Portal portal) {
        return portal == null || runtime.hours == null || !runtime.getConfig().getBoolean("opening-hours.enabled", true) || runtime.hours.openAt(portal.id(), localNow());
    }
    /** Not paused and both ends inside their opening hours. */
    boolean routeOpen(Portal portal, Portal destination) {
        return runtime.routeOpenNow(portal, destination) && hoursOpen(portal) && hoursOpen(destination);
    }
    /** "opens in 3 h 05 min" for a closed portal, or empty. */
    String nextOpening(Portal portal) {
        if (runtime.hours == null) return "";
        return runtime.hours.of(portal.id()).flatMap(s -> s.untilChange(localNow())).map(PortalHours::duration).orElse("-");
    }
    /** Action bar countdown for players within 6 blocks of a portal with opening hours, every second. */
    void hoursBar() {
        if (runtime.hours == null || !runtime.getConfig().getBoolean("opening-hours.enabled", true) || !PortalSwitches.manual(runtime.getConfig()) || runtime.lang == null) {
            runtime.hourStates.clear();
            return;
        }
        java.time.LocalDateTime now = localNow();
        for (Player player : runtime.getServer().getOnlinePlayers()) runtime.regions().with(player, () -> hoursBar(player, now));
    }

    /** The opening-hours bar of one player, on his thread. */
    private void hoursBar(Player player, java.time.LocalDateTime now) {
        {
            if (!player.isOnline()) return;
            Portal shown = null;
            double best = 36;
            for (Portal portal : runtime.portals.values()) {
                Portal partner = runtime.target(portal);
                if (partner == null || !runtime.allowed(player, portal) || !runtime.allowed(player, partner)) continue;
                if (runtime.hours.of(portal.id()).isEmpty() && runtime.hours.of(partner.id()).isEmpty() || !portal.frame().world().equals(player.getWorld().getUID())) continue;
                Point3 o = portal.frame().origin();
                double d = player.getLocation().distanceSquared(new Location(player.getWorld(), o.x(), o.y(), o.z()));
                if (d < best) {
                    best = d;
                    shown = portal;
                }
            }
            if (shown == null) { runtime.hourStates.remove(player.getUniqueId()); return; }
            Portal partner = runtime.target(shown);
            Portal blocking = runtime.maintenanceOn() && shown.paused() ? shown : runtime.maintenanceOn() && partner.paused() ? partner
                    : hoursOpen(shown) ? partner : shown;
            boolean usable = routeOpen(shown,partner);
            boolean paused = runtime.maintenanceOn() && blocking.paused();
            String state = shown.id() + "/" + partner.id() + "/" + usable + "/" + blocking.id() + "/" + paused;
            if (state.equals(runtime.hourStates.put(player.getUniqueId(), state)) && !runtime.getConfig().getBoolean("opening-hours.continuous-countdown",false)) return;
            PortalHours.Schedule schedule = runtime.hours.of(shown.id()).orElse(null);
            boolean open = usable;
            String change = open ? java.util.stream.Stream.of(schedule, runtime.hours.of(partner.id()).orElse(null))
                    .filter(Objects::nonNull).flatMap(s -> s.untilChange(now).stream()).min(java.time.Duration::compareTo).map(PortalHours::duration).orElse(null)
                    : runtime.routeOpenNow(shown, partner) ? runtime.hours.of(blocking.id()).flatMap(s -> s.untilChange(now)).map(PortalHours::duration).orElse(null) : null;
            String key = paused ? "hours.bar-paused" : open ? (change == null ? "hours.bar-always" : "hours.bar-open") : (change == null ? "hours.bar-never" : "hours.bar-closed");
            runtime.core.compat().platform().sendActionBar(player, runtime.lang.component(player, key, "name", open ? shown.id() : blocking.id(), "time", change == null ? "" : change));
        }
    }
    /** Style particles every half second and the ambient sound every four seconds, only where a player is within 32 blocks. */
    void ambient() {
        if (!PortalSwitches.designer(runtime.getConfig())) return;   // designer.enabled / manual-portals.enabled (1.24.0)
        long tick = runtime.tick;
        for (Portal portal : runtime.portals.values()) {
            PortalStyles.Style style = runtime.styles.of(portal.id());
            if (style.plain() || !routeOpen(portal,runtime.target(portal))) continue;
            World world = runtime.getServer().getWorld(portal.frame().world());
            if (world == null) continue;
            // Folia (2026-12): the frame is read on its region's thread, each viewer gets the effect on his own
            runtime.regions().at(PortalFrames.place(world, portal), () -> {
                if (!runtime.active(portal)) return;
                Point3 o = portal.frame().origin();
                if (!world.isChunkLoaded((int)Math.floor(o.x())>>4, (int)Math.floor(o.z())>>4)) return;
                for (Player viewer : world.getPlayers()) runtime.regions().with(viewer, () -> {
                    if (viewer.getWorld() != world || viewer.getLocation().distanceSquared(new Location(world, o.x(), o.y(), o.z())) > 32 * 32) return;
                    if (PortalsPlugin.effect(viewer, "particles")) PortalStyles.ambient(runtime.core.particle().paths(), viewer, portal, style);
                    if (tick % 80 == 0 && PortalsPlugin.effect(viewer, "sound")) PortalStyles.ambientSound(viewer, portal, style);
                });
            });
        }
    }
}
