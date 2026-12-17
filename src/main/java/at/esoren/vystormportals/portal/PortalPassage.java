package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.internal.PortalShapes;
import at.esoren.vystormportals.portal.storage.PortalExtras;
import at.esoren.vystormportals.portal.storage.PortalStyles;
import at.esoren.vystormportals.travel.GateCompany;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.util.Vector;

/** Chooses destinations and transports players and their vehicles. Server thread only. */
final class PortalPassage {
    private final PortalsPlugin runtime;

    PortalPassage(PortalsPlugin runtime) { this.runtime = runtime; }

    boolean firstApproach(Player player, Portal portal, String reason, Location from) {
        PortalsPlugin.Approach old = runtime.approaches.get(player.getUniqueId());
        if (old != null && old.portal().equals(portal.id()) && old.reason().equals(reason) && old.near(from)) return false;
        runtime.approaches.put(player.getUniqueId(), new PortalsPlugin.Approach(portal.id(), reason, from.clone()));
        return true;
    }
    boolean travel(Player player, PortalsPlugin.Passage passage) {
        Portal entrance = runtime.portals.get(passage.portal()), destination = runtime.portals.get(passage.target());
        if (entrance == null || !PortalSwitches.manual(runtime.getConfig()) || !runtime.routeOpenNow(entrance, destination) || !leadsTo(entrance, destination) || !runtime.allowed(player, entrance) || !runtime.allowed(player, destination)
                || !runtime.active(entrance)) return false;
        World world = runtime.getServer().getWorld(destination.frame().world());
        if (world == null) {
            if (!runtime.reachable(destination)) return false;
            runtime.say(player, "unavailable");
            return false;
        }
        // Folia (2026-12): the destination is read on its region's thread, the player travels from his own
        float yaw = player.getLocation().getYaw();
        double height = player.getHeight();
        Point3 start = PortalsPlugin.point(passage.start());
        // 1.28.0: where to come out depends on how both openings lie (PortalShapes.exits); upright to upright as before
        return runtime.regions().via(PortalFrames.place(world, destination), player,
                () -> !runtime.reachable(destination) ? null : PortalShapes.exits(entrance, destination, start, yaw, height,
                        (p, h) -> runtime.safe(new Location(world, p.x(), p.y(), p.z()), h)),
                exits -> exits != null && travel(player, passage, entrance, destination, world, exits));
    }

    /** The second half of {@link #travel(Player, Passage)}, on the player's thread with the exits read at the destination. */
    private boolean travel(Player player, PortalsPlugin.Passage passage, Portal entrance, Portal destination, World world, List<PortalShapes.Exit> exits) {
        if (exits.isEmpty()) {
            if (firstApproach(player, entrance, "unsafe", passage.start())) runtime.say(player, "unsafe");
            return false;
        }
        PortalShapes.Exit exit = exits.getFirst();
        Location location = new Location(world, exit.position().x(), exit.position().y(), exit.position().z(), exit.yaw(), player.getLocation().getPitch());
        Point3 momentum = new Point3(0, 0, 0);
        if (exit.keepsMomentum()) {
            Vector currentDirection = player.getLocation().getDirection();
            Point3 direction = exit.entry().directionTo(exit.exit(), new Point3(currentDirection.getX(), currentDirection.getY(), currentDirection.getZ()));
            location.setDirection(new Vector(direction.x(), direction.y(), direction.z()));
            Vector velocity = player.getVelocity();
            momentum = exit.entry().directionTo(exit.exit(), new Point3(velocity.getX(), velocity.getY(), velocity.getZ()));
        }
        runtime.ticker.stopView(player.getUniqueId());
        // 1.29.0: mobs that hunt the player follow him through, animals on his lead come along
        List<org.bukkit.entity.Mob> hunters = runtime.entityTravel == null || (!(entrance.publicAccess() && destination.publicAccess()) && !PortalSwitches.on(runtime.getConfig(), "entity-travel.private-hunters")) ? List.of() : runtime.entityTravel.hunters(player);
        List<org.bukkit.entity.LivingEntity> leashed = runtime.entityTravel == null ? List.of() : runtime.entityTravel.leashed(player);
        Point3 push = momentum;
        return runtime.regions().teleport(player, location, moved -> {
            if (!moved) {
                runtime.say(player, "cancelled");
                return;
            }
            EntityTravel along = runtime.entityTravel;
            if (along != null) along.chase(hunters, player, entrance, runtime.tick);
            GateCompany.bring(runtime.regions(), leashed, player, location, id -> { if (along != null) along.arrived(id, runtime.tick); });
            runtime.arrivals.put(player.getUniqueId(), destination);
            runtime.approaches.remove(player.getUniqueId());
            runtime.travelled(player);
            player.setVelocity(new Vector(push.x(), push.y(), push.z()));
            player.setFallDistance(0);
            runEntryCommands(player, entrance, destination, location);
            if (runtime.styles != null && PortalSwitches.designer(runtime.getConfig())) PortalStyles.arrival(location, runtime.styles.of(destination.id()), null);
        });
    }
    /**
     * 1.33.0: the destination of one passage. A portal with more destinations (portal menu) picks one of those the
     * player may use and that are open now, at random or in turn; without them, or with the part off, its link.
     */
    Portal pickDestination(Player player, Portal portal, Portal link) {
        if (runtime.extras == null || !PortalSwitches.on(runtime.getConfig(), PortalSwitches.MORE_DESTINATIONS) || runtime.extras.of(portal.id()).destinations().isEmpty()) return link;
        String chosen = runtime.extras.pick(portal.id(), link.id(), id -> {
            Portal d = runtime.portals.get(id);
            return d != null && runtime.allowed(player, d) && runtime.routeOpenNow(portal, d) && runtime.hoursOpen(d) && runtime.reachable(d);
        });
        Portal picked = chosen == null ? null : runtime.portals.get(chosen);
        return picked == null ? link : picked;
    }

    /**
     * The view of a portal shows its link. With more destinations (1.33.0) the player is told in the action bar, when the
     * view opens and every three seconds while it stays open, that the passage picks one of them at random or in turn.
     */
    void moreDestinationsHint(Player player, Portal portal, boolean opened, long tick) {
        if (!opened && tick % 60 != 0) return;
        if (runtime.extras == null || !PortalSwitches.on(runtime.getConfig(), PortalSwitches.MORE_DESTINATIONS)) return;
        PortalExtras.Extra extra = runtime.extras.of(portal.id());
        if (extra.destinations().isEmpty()) return;
        runtime.actionBar(player, "extras.view-hint", runtime.plain(player, PortalCommandActions.modeKey(extra.mode())), extra.destinations().size() + 1, runtime.target(portal).id());
    }

    /** The link of {@code entrance}, or (1.33.0, with the part on) one of its extra destinations. */
    private boolean leadsTo(Portal entrance, Portal destination) {
        if (destination == null) return false;
        if (Objects.equals(entrance.target(), destination.id())) return true;
        return runtime.extras != null && PortalSwitches.on(runtime.getConfig(), PortalSwitches.MORE_DESTINATIONS)
                && runtime.extras.leadsTo(entrance.id(), entrance.target(), destination.id());
    }

    /**
     * 1.33.0: the commands of the entrance run once the player has arrived: "console:" lines as the server console,
     * "player:" lines as the player with his own permissions. Only holders of vystormportals.commands can set them.
     */
    void runEntryCommands(Player player, Portal entrance, Portal destination, Location at) {
        if (runtime.extras == null || !PortalSwitches.on(runtime.getConfig(), PortalSwitches.ENTRY_COMMANDS)) return;
        List<PortalExtras.Command> commands = runtime.extras.of(entrance.id()).commands();
        if (commands.isEmpty()) return;
        Map<String, String> values = new LinkedHashMap<>();
        values.put("player", player.getName());
        values.put("uuid", player.getUniqueId().toString());
        values.put("portal", entrance.id());
        values.put("destination", destination.id());
        values.put("world", at.getWorld() == null ? "" : at.getWorld().getName());
        values.put("x", Integer.toString(at.getBlockX()));
        values.put("y", Integer.toString(at.getBlockY()));
        values.put("z", Integer.toString(at.getBlockZ()));
        for (PortalExtras.Command command : commands) {
            String line = PortalExtras.fill(command.line(), values);
            // Folia (2026-12): console lines on the global thread, player lines on his (Paper: at once, as before)
            try {
                (command.console() ? runtime.regions().console(line) : runtime.regions().command(player, line)).whenComplete((ok, failure) -> {
                    if (failure != null) runtime.getLogger().warning("Portal " + entrance.id() + ": command '" + line + "' failed: " + failure);
                });
            } catch (RuntimeException failure) {
                runtime.getLogger().warning("Portal " + entrance.id() + ": command '" + line + "' failed: " + failure);
            }
        }
    }

    /**
     * 1.33.0 (Multiverse-Portals #267/#611): the vehicle the player rides goes through the portal with all its riders.
     * Every player on it must be allowed through both portals; mobs on it come along. False (nothing happens) when a
     * rider may not travel, the route is closed or there is no safe room for the vehicle on the other side.
     */
    boolean rideThrough(Player player, Portal entrance, Portal destination, Location from) {
        org.bukkit.entity.Entity vehicle = player.getVehicle();
        if (vehicle == null || vehicle.getVehicle() != null || GateCompany.leashed(vehicle)) return false;
        List<Player> riders = new ArrayList<>();
        for (org.bukkit.entity.Entity passenger : vehicle.getPassengers()) {
            if (!passenger.getPassengers().isEmpty()) return false;
            if (passenger instanceof Player rider) riders.add(rider);
        }
        if (!runtime.active(entrance) || !runtime.routeOpenNow(entrance, destination) || !runtime.hoursOpen(entrance) || !runtime.hoursOpen(destination)) return false;
        for (Player rider : riders) if (!runtime.mayDepart(rider, entrance, false) || !runtime.allowed(rider, entrance) || !runtime.allowed(rider, destination)) return false;
        World world = runtime.getServer().getWorld(destination.frame().world());
        if (world == null) return false;
        double height = vehicle.getHeight() + player.getHeight();
        float yaw = vehicle.getLocation().getYaw();
        Point3 start = PortalsPlugin.point(from);
        // Folia (2026-12): the destination is read on its region's thread, the vehicle travels from its own
        return runtime.regions().via(PortalFrames.place(world, destination), vehicle,
                () -> !runtime.reachable(destination) ? null : PortalShapes.exits(entrance, destination, start, yaw, height,
                        (p, h) -> runtime.safe(new Location(world, p.x(), p.y(), p.z()), h)),
                exits -> exits != null && rideThrough(player, vehicle, riders, entrance, destination, from, world, exits));
    }

    /** The second half of {@link #rideThrough(Player, Portal, Portal, Location)}, on the vehicle's thread. */
    private boolean rideThrough(Player player, org.bukkit.entity.Entity vehicle, List<Player> riders, Portal entrance, Portal destination, Location from,
            World world, List<PortalShapes.Exit> exits) {
        if (exits.isEmpty()) {
            if (firstApproach(player, entrance, "unsafe", from)) runtime.say(player, "unsafe");
            return true;
        }
        PortalShapes.Exit exit = exits.getFirst();
        Location location = new Location(world, exit.position().x(), exit.position().y(), exit.position().z(), exit.yaw(), vehicle.getLocation().getPitch());
        Vector velocity = vehicle.getVelocity();
        Point3 momentum = exit.keepsMomentum() ? exit.entry().directionTo(exit.exit(), new Point3(velocity.getX(), velocity.getY(), velocity.getZ())) : new Point3(0, 0, 0);
        for (Player rider : riders) runtime.ticker.stopView(rider.getUniqueId());
        if (!runtime.core.compat().passengers().teleportRetainingPassengers(vehicle, location)) {
            runtime.say(player, "cancelled");
            return true;
        }
        vehicle.setVelocity(new Vector(momentum.x(), momentum.y(), momentum.z()));
        vehicle.setFallDistance(0);
        if (runtime.entityTravel != null) runtime.entityTravel.arrived(vehicle.getUniqueId(), runtime.tick);
        for (Player rider : riders) {
            runtime.arrivals.put(rider.getUniqueId(), destination);
            runtime.approaches.remove(rider.getUniqueId());
            runtime.travelled(rider);
            rider.setFallDistance(0);
            runEntryCommands(rider, entrance, destination, location);
        }
        if (runtime.styles != null && PortalSwitches.designer(runtime.getConfig())) PortalStyles.arrival(location, runtime.styles.of(destination.id()), null);
        return true;
    }
}
