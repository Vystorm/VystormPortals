package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.PortalFlags;
import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.travel.internal.TravelGate;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import Vystorm.vystorm_core.visual.BlockPosition;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;

/** Checks entry and transports players and their companions. Server thread only. */
final class GatePassage {
    private final TravelGates runtime;

    GatePassage(TravelGates runtime) { this.runtime = runtime; }

    /** The formed gate end whose space holds this position and that this player may use, or null. */
    private TravelGates.Side at(Player player, double x, double y, double z) {
        UUID world = player.getWorld().getUID();
        for (TravelGates.Gate gate : runtime.all()) {
            if (runtime.tick < gate.ready) continue;
            for (int e = 0; e < 2; e++) {
                TravelGate shape = gate.ends[e].shape;
                if (shape != null && shape.world().equals(world) && shape.contains(x, y, z) && runtime.mayEnter(player, gate, e)) return new TravelGates.Side(gate, e);
            }
        }
        return null;
    }

    /** A move into a gate: travels and returns true. */
    boolean enter(Player player, Location to) {
        if (runtime.gates.isEmpty()) return false;
        UUID id = player.getUniqueId();
        TravelGates.Side side = at(player, to.getX(), to.getY(), to.getZ());
        if (side == null) { runtime.inside.remove(id); return false; }
        // 1.29.0: who came out here walks away first; standing in front of the gate does not send them back
        if (runtime.inside.get(id) == side.here()) return false;
        runtime.inside.remove(id);
        // mayEnter (with the return-end rule) is checked where the side is found
        if (runtime.blocked.getOrDefault(id, 0L) > runtime.tick) return false;
        if (side.gate().deniedUntil.getOrDefault(id, 0L) > runtime.tick) return false;
        BlockPosition base = side.here().shape.base();
        Location at = new Location(player.getWorld(), base.x(), base.y(), base.z());
        if (!runtime.plugin.flags.allowed(PortalFlags.Key.GATES, player, at, false)) {
            runtime.plugin.actionBar(player, "area-blocked", "travel-gates");
            runtime.inside.put(id, side.here());
            return false;
        }
        if (travel(player, side)) return true;
        runtime.blocked.put(id, runtime.tick + 40);   // one message per 2 s while standing in a gate that cannot travel
        return false;
    }

    private boolean travel(Player player, TravelGates.Side side) {
        TravelGates.Gate gate = side.gate();
        TravelPoints.Point target = side.other().arrival;
        World world = runtime.plugin.getServer().getWorld(target.world());
        if (world == null) { runtime.plugin.say(player, "unavailable"); return false; }
        Location wanted = runtime.opening.exact(player, target);
        double height = player.getHeight();
        // Folia (2026-12): the arrival is read on its region's thread, the player travels from his own (at once on Paper)
        return runtime.regions().via(wanted, player, () -> runtime.plugin.settle(wanted, height), location -> travel(player, side, location));
    }

    /** The second half of {@link #travel(Player, Side)}, on the player's thread with the arrival read there. */
    private boolean travel(Player player, TravelGates.Side side, Location location) {
        TravelGates.Gate gate = side.gate();
        TravelPoints.Point target = side.other().arrival;
        if (location == null) { runtime.plugin.say(player, "unsafe"); return false; }
        if (location.getY() != target.y()) runtime.plugin.say(player, "gate.moved", (int) Math.round(location.getY() - target.y()));
        boolean along = runtime.plugin.getConfig().getBoolean("travel-gates.entities", true) && runtime.plugin.getConfig().getBoolean("entity-travel.enabled",true) && runtime.plugin.getConfig().getBoolean("entity-travel.mobs",true);
        List<org.bukkit.entity.Mob> hunters = along && (gate.kind == TravelGates.Kind.WARP && runtime.settings.shareWarps() || PortalSwitches.on(runtime.plugin.getConfig(), "entity-travel.private-hunters")) ? GateCompany.following(player, TravelGates.HUNT_RANGE) : List.of();
        List<org.bukkit.entity.LivingEntity> leashed = along ? GateCompany.leashed(player, 12) : List.of();
        runtime.opening.placeFar(gate);
        if (side.end() == 0 && gate.ends[1].shape == null) runtime.opening.warnOneWay(player,gate);
        runtime.release(player.getUniqueId());
        return runtime.regions().teleport(player, location, moved -> {
            if (!moved) { runtime.plugin.say(player, "cancelled"); return; }
            gate.used = true;
            if (side.end() == 0 && gate.travellers.add(player.getUniqueId()) && gate.ends[1].shape != null) {
                gate.expires = Math.max(gate.expires,runtime.tick + 60);
                runtime.plugin.actionBar(player,"gate.closing", (gate.expires - runtime.tick + 19) / 20);
            }
            runtime.plugin.travelled(player);
            player.setFallDistance(0);
            if (PortalsPlugin.effect(player,"particles")) player.spawnParticle(Particle.REVERSE_PORTAL, location.clone().add(0, 1, 0), 40, 0.4, 0.7, 0.4, 0.05);
            if (PortalsPlugin.effect(player,"sound")) player.playSound(location, "minecraft:entity.enderman.teleport", 0.5f, 1.3f);
            runtime.opening.placeFar(gate);   // the arrival chunk is loaded now
            runtime.inside.put(player.getUniqueId(), side.other());
            for (org.bukkit.entity.Mob mob : hunters) gate.hunters.put(mob.getUniqueId(), new TravelGates.Hunt(player.getUniqueId(), side.end(), runtime.tick, player.equals(mob.getTarget())));
            GateCompany.bring(runtime.regions(), leashed, player, location, id -> { runtime.inside.put(id, side.other()); if (side.end() == 0 && gate.travellers.add(id) && side.other().shape != null)
                    gate.expires = Math.max(gate.expires,runtime.tick + 60); });
        });
    }
}
