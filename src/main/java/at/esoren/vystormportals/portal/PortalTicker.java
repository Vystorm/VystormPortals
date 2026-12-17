package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.internal.DoorPortals;
import at.esoren.vystormportals.portal.internal.FlatPortals;
import at.esoren.vystormportals.portal.internal.PortalGeometry;
import at.esoren.vystormportals.portal.internal.PortalShapes;
import at.esoren.vystormportals.travel.TravelGates;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Updates global state and per-player previews and warmups on their owning threads. Server thread only. */
final class PortalTicker {
    private final PortalsPlugin runtime;

    PortalTicker(PortalsPlugin runtime) { this.runtime = runtime; }

    void stopView(UUID player) {
        PortalsPlugin.ActiveView old = runtime.views.remove(player);
        if (old != null) old.view().close();
    }
    /**
     * The global timer (Folia 2026-12: the global region thread). It keeps the global bookkeeping and hands out the
     * rest: the warmups and views of each player run on that player's thread, the checks of each portal on its region's
     * thread. On Paper, Purpur and Spigot all of it runs at once on the main thread in the same order as before.
     */
    void update() {
        long tick = ++runtime.tick;
        if (runtime.trips != null) runtime.trips.tick(tick);
        if (runtime.gates != null) runtime.gates.tick(tick);
        runtime.corrections.clear(); // admission corrections run synchronously after the move event
        for (var item : List.copyOf(runtime.pending.entrySet())) {
            Player player = runtime.getServer().getPlayer(item.getKey());
            PortalsPlugin.Passage passage = item.getValue();
            if (player == null) { runtime.pending.remove(item.getKey(), passage); continue; }
            runtime.regions().with(player, () -> warmup(player, passage, tick));
        }
        if (runtime.nativeViews) runtime.netherViews.tick(tick);
        boolean manual = PortalSwitches.manual(runtime.getConfig());
        if (!manual) runtime.pending.clear();
        if (runtime.entityTravel != null && manual && runtime.retry("Manual entity travel",tick)) try {
            runtime.entityTravel.tick(tick, runtime.portals.values());
            runtime.recovered("Manual entity travel");
        } catch (RuntimeException failure) {
            runtime.failed("Manual entity travel",tick,failure);
        }
        runtime.destinationChunks.expire(tick);
        if (runtime.styles != null && tick % 10 == 0) runtime.schedule.ambient();
        if (tick % 20 == 0) runtime.schedule.hoursBar();
        if (tick % 20 == 0) runtime.checkFrames();
        if (tick % 20 == 0) runtime.syncSurfaces();
        runtime.viewers.set(0);
        List<Player> online = new ArrayList<>(runtime.getServer().getOnlinePlayers());
        if (online.size() > 32) Collections.rotate(online, -(int)((tick / 100 * 32) % online.size()));
        for (Player player : online) runtime.regions().with(player, () -> view(player, manual, tick));
        if (tick % 200 == 0) runtime.cooldown.entrySet().removeIf(e -> tick >= e.getValue());
    }

    /** One warmup tick of a player waiting at a portal (his own thread). */
    private void warmup(Player player, PortalsPlugin.Passage passage, long tick) {
        if (runtime.pending.get(player.getUniqueId()) != passage) return;
        if (!player.isOnline() || player.isDead() || passage.admission().isCancelled() || !player.getWorld().equals(passage.start().getWorld())
                || player.getLocation().distanceSquared(passage.start()) > .8 * .8) {
            if (player.isOnline() && !player.isDead() && !passage.admission().isCancelled()
                    && player.getWorld().equals(passage.start().getWorld())) runtime.actionBar(player,"warmup-moved");
            runtime.pending.remove(player.getUniqueId(), passage);
            return;
        }
        if (tick >= passage.due()) {
            if (!runtime.pending.remove(player.getUniqueId(), passage)) return;
            Portal source = runtime.portals.get(passage.portal());
            if (source != null && runtime.manualOn() && runtime.mayDepart(player, source, true)) runtime.passage.travel(player, passage);
        }
    }

    /** The views of one player in this tick (his own thread): a manual portal, a travel gate or a native portal. */
    private void view(Player player, boolean manual, long tick) {
        {
            if (!player.isOnline()) return;
            Portal nearest = null;
            double best = 144;
            Point3 eye = PortalsPlugin.point(player.getEyeLocation());
            // manual-portals.enabled false (1.24.0): no manual portal is looked for, so its view closes below
            if (manual) for (Portal portal : runtime.portals.values()) {
                Portal destination = runtime.target(portal);
                if (!runtime.routeOpen(portal, destination) || !portal.frame().world().equals(player.getWorld().getUID()) || !runtime.allowed(player, portal) || !runtime.allowed(player, destination)) continue;
                double d = eye.distanceSquared(portal.frame().origin());
                if (d < best && PortalShapes.beside(portal, eye) && runtime.frames.viewable(portal, eye)) {
                    best = d;
                    nearest = portal;
                }
            }
            TravelGates.Side gate = runtime.gates == null ? null : runtime.gates.nearest(player, eye);
            if (runtime.viewers.get() >= 32) {
                if ((nearest != null || gate != null) && tick % 100 == 0) runtime.actionBar(player,"view-busy");
                stopView(player.getUniqueId());
                runtime.endViews.close(player.getUniqueId());
                runtime.gatewayViews.close(player.getUniqueId());
                runtime.netherViews.close(player.getUniqueId());
                if (runtime.gates != null) runtime.gates.release(player.getUniqueId());
                return;
            }
            String operation = nearest == null ? "Native preview " + player.getWorld().getName() : "Manual preview " + nearest.id();
            if (gate != null) {
                stopView(player.getUniqueId());
                runtime.endViews.close(player.getUniqueId());
                runtime.gatewayViews.close(player.getUniqueId());
                runtime.netherViews.close(player.getUniqueId());
                runtime.viewers.incrementAndGet();
                runtime.gates.show(player, gate, eye, tick);
                return;
            }
            if (runtime.gates != null) runtime.gates.release(player.getUniqueId());
            if (!runtime.retry(operation,tick)) { stopView(player.getUniqueId()); return; }
            if (nearest == null) {
                stopView(player.getUniqueId());
                try {
                    if (!runtime.nativeViews) { /* Folia: off, see onEnable */ }
                    else if (runtime.netherViews.update(player, tick)) {
                        runtime.endViews.close(player.getUniqueId());
                        runtime.gatewayViews.close(player.getUniqueId());
                        runtime.viewers.incrementAndGet();
                    } else if (runtime.endViews.update(player, tick)) {
                        runtime.gatewayViews.close(player.getUniqueId());
                        runtime.viewers.incrementAndGet();
                    } else if (runtime.gatewayViews.update(player, tick)) runtime.viewers.incrementAndGet();
                    runtime.recovered(operation);
                }
                catch (RuntimeException failure) {
                    runtime.endViews.close(player.getUniqueId());
                    runtime.gatewayViews.close(player.getUniqueId());
                    runtime.netherViews.close(player.getUniqueId());
                    runtime.failed(operation,tick,failure);
                }
                return;
            }
            runtime.endViews.close(player.getUniqueId());
            runtime.gatewayViews.close(player.getUniqueId());
            runtime.netherViews.close(player.getUniqueId());
            runtime.viewers.incrementAndGet();
            runtime.destinationChunks.touch(runtime.target(nearest).frame(), tick);
            PortalsPlugin.ActiveView view = runtime.views.get(player.getUniqueId());
            boolean opened = false;
            if (view == null || view.view().isClosed() || !view.portal().equals(nearest.id())) {
                opened = true;
                stopView(player.getUniqueId());
                try {
                    // flat and door portals draw no client-only rim: their own frame or door is the rim
                    view = new PortalsPlugin.ActiveView(nearest.id(), runtime.shown.window(player, nearest.shape() == Portal.Shape.UPRIGHT ? Material.BLACK_CONCRETE : null));
                    runtime.views.put(player.getUniqueId(), view);
                } catch (IllegalStateException busy) {
                    return;
                }
            }
            try {
                Portal destination = runtime.target(nearest);
                if (nearest.flat()) {
                    if (!view.view().horizontal(nearest.horizontal(), PortalGeometry.flatTarget(nearest, destination), eye, FlatPortals.Hole.of(nearest.frame()).cells(), tick)) {
                        stopView(player.getUniqueId());
                        return;
                    }
                } else {
                    ViewFrame entryFrame = PortalGeometry.oriented(nearest.frame(), eye);
                    ViewFrame exitFrame = entryFrame.quarterTurns() == nearest.frame().quarterTurns() ? destination.frame() : PortalGeometry.reverse(destination.frame());
                    if (destination.flat()) exitFrame = PortalGeometry.uprightTarget(destination, entryFrame);
                    if (nearest.shape() == Portal.Shape.DOOR) view.view().doorway(entryFrame, exitFrame, eye, Set.copyOf(DoorPortals.cells(nearest.frame())), tick);
                    else view.view().upright(entryFrame, exitFrame, eye, Set.of(), tick);
                }
                runtime.passage.moreDestinationsHint(player, nearest, opened, tick);
                if (tick % 20 == 0 && PortalsPlugin.effect(player, "particles") && nearest.shape() != Portal.Shape.DOOR)
                    runtime.core.particle().visuals().particles(player, Particle.END_ROD, PortalShapes.outline(runtime.core.particle().paths(), nearest, 8), null);
                runtime.recovered(operation);
            } catch (RuntimeException failure) {
                stopView(player.getUniqueId());
                runtime.failed(operation,tick,failure);
            }
        }
    }
}
