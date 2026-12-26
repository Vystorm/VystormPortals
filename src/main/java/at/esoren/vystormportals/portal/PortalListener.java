package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.internal.FlatPortals;
import at.esoren.vystormportals.portal.internal.PortalEdits;
import at.esoren.vystormportals.portal.internal.PortalGeometry;
import at.esoren.vystormportals.portal.internal.PortalIndex;
import at.esoren.vystormportals.portal.internal.PortalShapes;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.schedule.TaskGroup;
import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.*;

/** Handles portal lifecycle, movement, block protection and lighting in registration order. Server thread only. */
final class PortalListener implements Listener {
    private final PortalsPlugin runtime;
    /** Portals by world and chunk, so a move only looks at the portals around the player. */
    private final PortalIndex index = new PortalIndex();

    PortalListener(PortalsPlugin runtime) { this.runtime = runtime; }

    @EventHandler public void rememberName(PlayerJoinEvent event) {
        runtime.rankings.rememberName(event);
    }

    /** A lit flat portal stops water and lava like the blocks of a Nether portal do (T-325). Stage PROTECT, registered in {@link #handleBlockEvents}. */
    public void fluid(org.bukkit.event.block.BlockFromToEvent event) {
        if (runtime.frames.litCells.isEmpty()) return;
        org.bukkit.block.Block to = event.getToBlock();
        Set<BlockPosition> cells = runtime.frames.litCells.get(to.getWorld().getUID());
        if (cells != null && cells.contains(new BlockPosition(to.getX(), to.getY(), to.getZ()))) event.setCancelled(true);
    }

    /** Blast radius of primed explosives, kept from prime to explosion (T-325). */
    private final Map<UUID, Float> blastRadius = new java.util.concurrent.ConcurrentHashMap<>();

    /** Stage OBSERVE, registered in {@link #handleBlockEvents}. */
    public void primed(org.bukkit.event.entity.ExplosionPrimeEvent event) {
        if (blastRadius.size() > 4096) blastRadius.clear();
        blastRadius.put(event.getEntity().getUniqueId(), event.getRadius());
    }

    /** Stage OBSERVE, registered in {@link #handleBlockEvents}: an explosion that really happened puts out the flat portals in its blast. */
    public void exploded(org.bukkit.event.entity.EntityExplodeEvent event) {
        Float radius = blastRadius.remove(event.getEntity().getUniqueId());
        runtime.frames.blast(event.getLocation(), radius == null ? 4 : radius);
    }

    /** Stage OBSERVE, registered in {@link #handleBlockEvents}. */
    public void exploded(org.bukkit.event.block.BlockExplodeEvent event) {
        runtime.frames.blast(event.getBlock().getLocation().add(.5, .5, .5), 5);   // beds and respawn anchors
    }

    /**
     * 1.28.0: flint and steel on the inside of a flat obsidian frame (the four sides of a closed 2..8 hole are
     * obsidian) lights a flat portal instead of a fire: floor or ceiling by the clicked face, named flat-N, owned by
     * the player. A second frame lit by the same player within ten minutes is linked with the first. Stage ACT: a click
     * that a protection plugin refused never gets here. Needs flat-portals.enabled, vystormportals.flat and room under
     * flat-portals.max-per-player.
     */
    public void light(PlayerInteractEvent event) {
        if (runtime.store == null || !PortalSwitches.flat(runtime.getConfig())) return;   // switched off: not even the event is looked at
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || event.getItem() == null || event.getItem().getType() != Material.FLINT_AND_STEEL
                || event.getClickedBlock() == null || event.useInteractedBlock() == Event.Result.DENY || event.useItemInHand() == Event.Result.DENY
                || event.getHand() == org.bukkit.inventory.EquipmentSlot.OFF_HAND) return;
        org.bukkit.block.BlockFace face = event.getBlockFace();
        if (face != org.bukkit.block.BlockFace.UP && face != org.bukkit.block.BlockFace.DOWN) return;
        org.bukkit.block.Block cell = event.getClickedBlock().getRelative(face);
        Player player = event.getPlayer();
        World world = player.getWorld();
        FlatPortals.Probe probe = PortalFrames.flatProbe(world);
        FlatPortals.Hole hole = FlatPortals.detect(cell.getX(), cell.getY(), cell.getZ(), probe);
        if (hole == null || !FlatPortals.standalone(hole, face == org.bukkit.block.BlockFace.UP, probe)) return;
        for (BlockPosition side : hole.sides()) if (world.getBlockAt(side.x(), side.y(), side.z()).getType() != Material.OBSIDIAN) return;
        String partner = runtime.creation.partner(player, false);
        if (!runtime.creation.mayCreate(player, hole.frame(world.getUID())) || partner != null && !runtime.creation.mayCreate(player, runtime.portals.get(partner).frame())) return;
        event.setCancelled(true);   // no fire inside the frame
        if (!player.hasPermission("vystormportals.flat") || !player.hasPermission("vystormportals.use")) { runtime.say(player, "denied"); return; }
        if (runtime.relight(world, hole)) {   // T-325: like a Nether portal lit again, with its old counterpart
            if (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE) PortalCreation.wear(event.getItem(), player, event.getHand());
            Point3 c = hole.centre();
            Location at = new Location(world, c.x(), c.y() + FlatPortals.PLANE, c.z());
            world.playSound(at, "minecraft:block.portal.trigger", 0.4f, 1.4f);
            world.spawnParticle(Particle.PORTAL, at, 40, hole.width() / 3.0, .2, hole.depth() / 3.0, .3);
            return;
        }
        int max = Math.clamp(runtime.getConfig().getInt("flat-portals.max-per-player", 4), 0, 64);
        long mine = runtime.portals.values().stream().filter(p -> p.flat() && p.owner().equals(player.getUniqueId())).count();
        if (mine >= max && !player.hasPermission("vystormportals.admin")) { runtime.say(player, "flat-limit", max); return; }
        try {
            Map<String, Portal> next = new TreeMap<>(runtime.portals);
            String id = PortalEdits.freeName(next, "flat-");
            Portal made = runtime.creation.flatPortal(id, player, hole);
            made = new Portal(id, made.owner(), made.frame(), null, true, 0, Set.of(), false, face == org.bukkit.block.BlockFace.UP ? Portal.Shape.FLOOR : Portal.Shape.CEILING);
            next.put(id, made);
            if (partner != null) next = PortalEdits.linked(next, id, partner);
            runtime.commit(next);
            runtime.creation.rememberPair(player, id, partner);
            if (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE) PortalCreation.wear(event.getItem(), player, event.getHand());
            Point3 c = hole.centre();
            Location at = new Location(world, c.x(), c.y() + FlatPortals.PLANE, c.z());
            world.playSound(at, "minecraft:block.portal.trigger", 0.4f, 1.4f);
            world.spawnParticle(Particle.PORTAL, at, 40, hole.width() / 3.0, .2, hole.depth() / 3.0, .3);
            if (partner != null) runtime.say(player, "flat-linked", id, partner);
            else runtime.say(player, "flat-lit", id);
        } catch (IllegalArgumentException refused) {
            runtime.say(player, "invalid", refused instanceof PortalInputException input ? input.translated(runtime.lang, player) : refused.getMessage());
        } catch (Exception failure) {
            runtime.getLogger().severe("Portal update failed; runtime state retained: " + failure);
            runtime.say(player, "failed");
        }
    }

    /**
     * 1.33.0: riders. A player in a boat or cart sends no moves of his own, so the vehicle's moves are checked: when a
     * ridden vehicle crosses a portal it goes through with everybody on it (entity-travel.riders), else the riders see
     * why in the action bar.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void vehicleMove(org.bukkit.event.vehicle.VehicleMoveEvent event) {
        org.bukkit.entity.Vehicle vehicle = event.getVehicle();
        Player player = null;
        for (org.bukkit.entity.Entity passenger : vehicle.getPassengers()) if (passenger instanceof Player rider) { player = rider; break; }
        if (player == null || !PortalSwitches.manual(runtime.getConfig()) || vehicle.getWorld() != event.getTo().getWorld()) return;
        UUID playerId = player.getUniqueId();
        Portal arrived = runtime.arrivals.get(playerId);
        if (arrived != null && (!vehicle.getWorld().getUID().equals(arrived.frame().world()) || !PortalGeometry.nearArrival(arrived, PortalsPlugin.point(event.getTo())))) runtime.arrivals.remove(playerId);
        if (runtime.trips != null && runtime.trips.active(player)) return;
        UUID worldId = vehicle.getWorld().getUID();
        double tx = event.getTo().getX(), ty = event.getTo().getY(), tz = event.getTo().getZ();
        for (Portal portal : index.near(runtime.portals, worldId, tx, tz)) {
            var frame = portal.frame();
            double dx = tx - frame.origin().x(), dy = ty - frame.origin().y(), dz = tz - frame.origin().z(), reach = PortalIndex.reach(portal);
            if (dx * dx + dy * dy + dz * dz > reach * reach) continue;
            Portal destination = runtime.target(portal);
            if (destination == null || !PortalShapes.crosses(portal, PortalsPlugin.point(event.getFrom()), PortalsPlugin.point(event.getTo()), .3, vehicle.getHeight() + player.getHeight())) continue;
            if (!runtime.active(portal) || portal.equals(runtime.arrivals.get(playerId))) continue;
            destination = runtime.passage.pickDestination(player, portal, destination);
            if (runtime.ridersOn() && runtime.passage.rideThrough(player, portal, destination, event.getFrom())) return;
            if (runtime.passage.firstApproach(player, portal, "vehicle", event.getFrom())) runtime.actionBar(player, "gate.vehicle");
            return;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void move(PlayerMoveEvent event) {
        if (event.getTo() == null || event instanceof PlayerTeleportEvent) return;
        // Only the head turned: nothing about portals, gates or approaches can change. A move inside one block is still
        // checked, because the planes of upright and flat portals lie inside a block.
        if (samePosition(event.getFrom(), event.getTo())) return;
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        PortalsPlugin.Approach last = runtime.approaches.get(playerId);
        if (last != null && !last.near(event.getTo())) runtime.approaches.remove(playerId);
        PortalsPlugin.Approach projection = runtime.projections.get(playerId);
        if (projection != null && !projection.near(event.getTo())) runtime.projections.remove(playerId);
        Portal arrived = runtime.arrivals.get(playerId);
        if (arrived != null && (!player.getWorld().getUID().equals(arrived.frame().world())
                || !PortalGeometry.nearArrival(arrived,PortalsPlugin.point(event.getTo())))) runtime.arrivals.remove(playerId);
        if (runtime.trips != null && runtime.trips.active(player)) return;
        if (runtime.gates != null && !player.isInsideVehicle() && runtime.gates.enter(player, event.getTo())) return;
        if (!player.getPassengers().isEmpty() || runtime.tick < runtime.cooldown.getOrDefault(player.getUniqueId(), 0L) || runtime.pending.containsKey(player.getUniqueId())) return;
        if (!PortalSwitches.manual(runtime.getConfig())) return;
        // Runs for every move of every player: cheap world and distance checks first (1.19.1).
        java.util.UUID worldId = player.getWorld().getUID();
        double tx = event.getTo().getX(), ty = event.getTo().getY(), tz = event.getTo().getZ();
        for (Portal portal : index.near(runtime.portals, worldId, tx, tz)) {
            var frame = portal.frame();
            double dx = tx - frame.origin().x(), dy = ty - frame.origin().y(), dz = tz - frame.origin().z(), reach = PortalIndex.reach(portal);
            if (dx * dx + dy * dy + dz * dz > reach * reach) continue;
            Portal destination = runtime.target(portal);
            if (destination == null) continue;
            if (!PortalShapes.crosses(portal, PortalsPlugin.point(event.getFrom()), PortalsPlugin.point(event.getTo()), .3, player.getHeight())) continue;
            if (!runtime.active(portal)) continue;   // 1.28.0: a closed door is a door, a filled hole or a switched-off part is no portal
            // A falling or jumping player cannot be held at a flat opening, and a door refuses nobody: they pass on.
            if (portal.equals(runtime.arrivals.get(playerId))) continue;
            destination = runtime.passage.pickDestination(player, portal, destination);
            if (player.isInsideVehicle()) {
                // 1.33.0: a ridden boat, cart, horse or pig goes through with everybody on it (entity-travel.riders)
                if (runtime.ridersOn() && runtime.passage.rideThrough(player, portal, destination, event.getFrom())) return;
                if (runtime.passage.firstApproach(player, portal, "vehicle", event.getFrom())) runtime.actionBar(player, "gate.vehicle");
                return;
            }
            if (!runtime.mayDepart(player, portal, false)) {
                if (runtime.passage.firstApproach(player, portal, "area", event.getFrom())) runtime.actionBar(player, "area-blocked", "portals-use");
                continue;
            }
            boolean holdBack = portal.shape() == Portal.Shape.UPRIGHT;
            if (!runtime.allowed(player, portal) || !runtime.allowed(player, destination)) {
                if (portal.shape() == Portal.Shape.DOOR) continue;
                if (holdBack) event.setTo(event.getFrom()); else runtime.tripCooldown(player);
                if (runtime.passage.firstApproach(player, portal, "denied", event.getFrom())) runtime.say(player, "denied");
                return;
            }
            if (!runtime.routeOpenNow(portal, destination)) {
                if (portal.shape() == Portal.Shape.DOOR) continue;
                if (holdBack) event.setTo(event.getFrom()); else runtime.tripCooldown(player);
                if (runtime.passage.firstApproach(player, portal, "route-paused", event.getFrom())) runtime.say(player, "route-paused");
                return;
            }
            if (!runtime.hoursOpen(portal) || !runtime.hoursOpen(destination)) {
                if (holdBack) event.setTo(event.getFrom());
                Portal closed = runtime.hoursOpen(portal) ? destination : portal;
                if (runtime.lang != null) runtime.lang.send(player, "hours.closed", "name", closed.id(), "time", runtime.schedule.nextOpening(closed));
                runtime.tripCooldown(player);
                return;
            }
            // flat and door portals travel at once: nobody can wait inside a hole or a doorway
            if (runtime.getConfig().getBoolean("instant-travel", true) || !holdBack) {
                if (!runtime.passage.travel(player, new PortalsPlugin.Passage(portal.id(), destination.id(), event.getFrom().clone(), runtime.tick, event))) {
                    if (holdBack) event.setTo(event.getFrom()); else runtime.tripCooldown(player);
                }
                return;
            }
            event.setTo(event.getFrom());
            runtime.corrections.put(player.getUniqueId(), new AdmissionCorrection(event.getFrom().clone()));
            runtime.pending.put(player.getUniqueId(), new PortalsPlugin.Passage(portal.id(), destination.id(), event.getFrom().clone(), runtime.tick + Math.max(1, portal.warmupTicks()), event));
            if (portal.warmupTicks() > 0) runtime.actionBar(player, "warming", portal.warmupTicks() / 20.0);
            return;
        }
    }
    static boolean samePosition(Location from, Location to) {
        return from != null && from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ() && from.getWorld() == to.getWorld();
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        if (runtime.gates != null) runtime.gates.close(event.getPlayer().getUniqueId(), true);
        cleanup(event.getPlayer());
        if (runtime.travel != null) runtime.travel.forget(event.getPlayer());
        if (runtime.panelMenus != null) runtime.panelMenus.forget(event.getPlayer().getUniqueId());
    }
    @EventHandler public void world(PlayerChangedWorldEvent event) {
        cleanup(event.getPlayer());
    }
    @EventHandler public void respawn(PlayerRespawnEvent event) {
        cleanup(event.getPlayer());
    }
    /** spawn.on-respawn (1.28.0, off by default): a player without a bed or anchor respawns at the spawn of /setspawn. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void respawnAtSpawn(PlayerRespawnEvent event) {
        if (runtime.gates == null) return;
        Location to = runtime.gates.respawnSpawn(event.getRespawnLocation().getWorld(), event.isBedSpawn() || event.isAnchorSpawn());
        if (to == null) return;
        Location exact = to.clone();
        if (Float.isNaN(exact.getYaw())) exact.setYaw(event.getRespawnLocation().getYaw());
        if (Float.isNaN(exact.getPitch())) exact.setPitch(event.getRespawnLocation().getPitch());
        // Folia (2026-12): the respawn place must be chosen now, and a spawn in another region cannot be checked from here
        if (!runtime.regions().owns(exact)) {
            runtime.core.tasks().unsupported(runtime.owner, TaskGroup.ServerFeature.MAIN_THREAD, "spawn.on-respawn to a spawn in another region");
            return;
        }
        Location at = runtime.settle(exact, event.getPlayer().getHeight());
        if (at == null) { runtime.getLogger().warning("spawn.on-respawn: the spawn is not safe, " + event.getPlayer().getName() + " respawns where Minecraft chose"); return; }
        event.setRespawnLocation(at);   // a plugin respawn location is used as it is: no vanilla spawn radius
    }
    /** spawn.on-first-join and spawn.on-join (1.28.0, off by default): one tick after the join, without gate or energy. */
    @EventHandler public void joinAtSpawn(PlayerJoinEvent event) {
        if (runtime.gates == null) return;
        Player player = event.getPlayer();
        Location to = runtime.gates.joinSpawn(player, !player.hasPlayedBefore());
        if (to == null) return;
        // Folia (2026-12): on the player's next tick; the spawn is read on its region's thread
        runtime.regions().nextFor(player, () -> {
            if (!player.isOnline()) return;
            Location exact = to.clone();
            if (Float.isNaN(exact.getYaw())) exact.setYaw(player.getLocation().getYaw());
            if (Float.isNaN(exact.getPitch())) exact.setPitch(player.getLocation().getPitch());
            double height = player.getHeight();
            runtime.regions().via(exact, player, () -> runtime.settle(exact, height), at -> {
                if (at == null) { runtime.say(player, "unsafe"); return false; }
                if (at.getY() != exact.getY()) runtime.say(player, "gate.moved", (int) Math.round(at.getY() - exact.getY()));
                return runtime.regions().teleport(player, at, moved -> { });
            });
        });
    }
    /**
     * Clicks and teleports go through Core's stages, so Core decides when they run among all Vystorm plugins.
     * A click on a block that is only shown to the player is denied in PROTECT, like breaking and placing there.
     * A teleport is read in OBSERVE: only one that really happens (no plugin cancelled it) closes the player's views,
     * releases the gate and drops the pending passage; the handler never changes the teleport. It is registered
     * before the itineraries' handler, as before.
     */
    void handleSharedEvents(EventStages stages) {
        stages.handle(runtime.owner, PlayerInteractEvent.class, EventStage.PROTECT, this::interact);
        stages.handle(runtime.owner, PlayerInteractEvent.class, EventStage.ACT, this::light);   // 1.28.0 flat obsidian frames
        stages.handle(runtime.owner, PlayerTeleportEvent.class, EventStage.OBSERVE, runtime::teleport);
    }
    /** Stage OBSERVE, registered in {@link #handleSharedEvents}. */
    public void teleport(PlayerTeleportEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        AdmissionCorrection correction = runtime.corrections.remove(id);
        // Paper translates our move-event setTo(from) into a PLUGIN teleport. It must
        // not cancel the passage that requested that exact, one-shot correction.
        if (correction != null && correction.matches(event)) return;
        runtime.ticker.stopView(id);
        if (runtime.endViews != null) runtime.endViews.close(id);
        if (runtime.gatewayViews != null) runtime.gatewayViews.close(id);
        if (runtime.netherViews != null) runtime.netherViews.close(id);
        if (runtime.gates != null) runtime.gates.release(id);
        runtime.pending.remove(id);
    }
    private void cleanup(Player p) {
        if (runtime.gates != null) runtime.gates.release(p.getUniqueId());
        runtime.ticker.stopView(p.getUniqueId());
        if (runtime.endViews != null) runtime.endViews.close(p.getUniqueId());
        if (runtime.gatewayViews != null) runtime.gatewayViews.close(p.getUniqueId());
        if (runtime.netherViews != null) runtime.netherViews.close(p.getUniqueId());
        runtime.pending.remove(p.getUniqueId());
        runtime.corrections.remove(p.getUniqueId());
        runtime.cooldown.remove(p.getUniqueId());
        runtime.approaches.remove(p.getUniqueId());
        runtime.projections.remove(p.getUniqueId());
        runtime.arrivals.remove(p.getUniqueId());
        runtime.hourStates.remove(p.getUniqueId());
    }
    // Illusions must never let a player accidentally interact with the real blocks behind them.
    /** Stage PROTECT, registered in {@link #handleSharedEvents}; a click Bukkit already denies for the block is skipped, as before. */
    public void interact(PlayerInteractEvent e) {
        if (e.getClickedBlock() != null && illusion(e.getPlayer(), e.getClickedBlock())) e.setCancelled(true);
    }
    /**
     * Block break and place go through Core's stages, so Core decides when they run among all Vystorm plugins. Both
     * only deny (PROTECT): no feature of another plugin acts on a block that is merely shown to the player. Water and
     * lava flowing into a lit flat portal are stopped in PROTECT too; explosions are only read in OBSERVE, so an
     * explosion another plugin cancelled puts out no portal.
     */
    void handleBlockEvents(EventStages stages) {
        stages.handle(runtime.owner, org.bukkit.event.block.BlockFromToEvent.class, EventStage.PROTECT, this::fluid);
        stages.handle(runtime.owner, org.bukkit.event.entity.ExplosionPrimeEvent.class, EventStage.OBSERVE, this::primed);
        stages.handle(runtime.owner, org.bukkit.event.entity.EntityExplodeEvent.class, EventStage.OBSERVE, event -> exploded(event));
        stages.handle(runtime.owner, org.bukkit.event.block.BlockExplodeEvent.class, EventStage.OBSERVE, event -> exploded(event));
        stages.handle(runtime.owner, BlockBreakEvent.class, EventStage.PROTECT, this::breaking);
        stages.handle(runtime.owner, BlockPlaceEvent.class, EventStage.PROTECT, this::placing);
        stages.handle(runtime.owner, BlockBreakEvent.class, EventStage.OBSERVE, event -> frameChanged(event.getBlock()));
        stages.handle(runtime.owner, BlockPlaceEvent.class, EventStage.OBSERVE, event -> frameChanged(event.getBlock()));
    }
    private void frameChanged(org.bukkit.block.Block block) {
        for (Portal portal : runtime.portals.values()) {
            if (!portal.flat() || !portal.frame().world().equals(block.getWorld().getUID())) continue;
            var hole = FlatPortals.Hole.of(portal.frame());
            if (block.getY() != hole.y() || block.getX() < hole.minX() - 1 || block.getX() > hole.minX() + hole.width()
                    || block.getZ() < hole.minZ() - 1 || block.getZ() > hole.minZ() + hole.depth()) continue;
            runtime.frames.holes.remove(portal.id());
            if (runtime.tasks != null) runtime.regions().laterAt(block.getLocation(), 1, () -> {
                runtime.frames.holes.remove(portal.id());
                Portal current = runtime.portals.get(portal.id());
                if (current != null && current.flat() && !runtime.active(current)) runtime.shown.surface(current,false);
            });
        }
    }
    /** Stage PROTECT, registered in {@link #handleBlockEvents}. */
    public void breaking(BlockBreakEvent e) {
        if (illusion(e.getPlayer(), e.getBlock())) e.setCancelled(true);
    }
    /** Stage PROTECT, registered in {@link #handleBlockEvents}. */
    public void placing(BlockPlaceEvent e) {
        if (illusion(e.getPlayer(), e.getBlock())) e.setCancelled(true);
    }
    private boolean illusion(Player player, org.bukkit.block.Block block) {
        PortalsPlugin.ActiveView view = runtime.views.get(player.getUniqueId());
        BlockPosition position = new BlockPosition(block.getX(), block.getY(), block.getZ());
        boolean covered = (view != null && view.view().covers(position)) || (runtime.endViews != null && runtime.endViews.covers(player.getUniqueId(), position))
                || (runtime.gatewayViews != null && runtime.gatewayViews.covers(player.getUniqueId(), position))
                || (runtime.netherViews != null && runtime.netherViews.covers(player.getUniqueId(), position))
                || (runtime.gates != null && runtime.gates.covers(player.getUniqueId(), position));
        if (covered && runtime.lang != null && !runtime.projections.containsKey(player.getUniqueId())) {
            runtime.projections.put(player.getUniqueId(), new PortalsPlugin.Approach("", "", player.getLocation().clone()));
            runtime.actionBar(player, "view-hint");
        }
        return covered;
    }
}
