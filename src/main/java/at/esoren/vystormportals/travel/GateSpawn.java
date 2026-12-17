package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.travel.storage.SpawnPoints;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import java.io.IOException;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;

/** Stores and resolves world and first-join spawn locations. Server thread only. */
final class GateSpawn {
    private final TravelGates runtime;

    GateSpawn(TravelGates runtime) { this.runtime = runtime; }

    void setSpawn(Player player) { runtime.say(player, setSpawnMsg(player)); }

    /** {@code /setspawn}: the spawn of the scope is exactly where the player stands, with his view. */
    TravelGates.Msg setSpawnMsg(Player player) { return setSpawnMsg(player, SpawnPoints.Kind.SPAWN); }

    /** {@code /setspawn} or {@code /setspawn first}: the spawn or the first-join spawn of the scope, exactly here. */
    TravelGates.Msg setSpawnMsg(Player player, SpawnPoints.Kind kind) {
        TravelGates.Msg refused = runtime.spawnRefusal(player, "vystormportals.spawn.set");
        if (refused != null) return refused;
        SpawnPoints.Scope scope = SpawnPoints.Scope.read(runtime.plugin.getConfig());
        try {
            runtime.spawns.set(kind, scope, TravelGates.here(player));
            String key = (kind == SpawnPoints.Kind.FIRST ? "gate.first-spawn-set" : "gate.spawn-set") + (scope == SpawnPoints.Scope.WORLD ? "-world" : "");
            return new TravelGates.Msg(true, key, player.getWorld().getName());
        } catch (IOException failure) {
            runtime.plugin.getLogger().warning("Cannot save spawn.yml: " + failure.getMessage());
            return new TravelGates.Msg(false, "failed");
        }
    }

    /** {@code /setspawn first clear}: new players go to the normal spawn again. */
    TravelGates.Msg clearFirstSpawnMsg(Player player) {
        TravelGates.Msg refused = runtime.spawnRefusal(player, "vystormportals.spawn.set");
        if (refused != null) return refused;
        try {
            return runtime.spawns.clear(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.read(runtime.plugin.getConfig()), player.getWorld().getUID())
                    ? new TravelGates.Msg(true, "gate.first-spawn-cleared") : new TravelGates.Msg(false, "gate.first-spawn-none");
        } catch (IOException failure) {
            runtime.plugin.getLogger().warning("Cannot save spawn.yml: " + failure.getMessage());
            return new TravelGates.Msg(false, "failed");
        }
    }

    /** Whether a first-join spawn is set for the scope as seen from {@code world} (menu). */
    boolean firstSpawnSet(World world) {
        return runtime.spawns.resolve(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.read(runtime.plugin.getConfig()), world.getUID()).isPresent();
    }

    /**
     * Where {@code /spawn} leads from {@code current}: the set spawn of the scope, else (nothing set yet) the world's own
     * spawn: of the main world for scope server, of the current world for scope world. Null without worlds.
     */
    TravelPoints.Point spawnPoint(World current) {
        SpawnPoints.Scope scope = SpawnPoints.Scope.read(runtime.plugin.getConfig());
        var set = runtime.spawns.resolve(scope, current.getUID());
        if (set.isPresent() && runtime.plugin.getServer().getWorld(set.get().world()) != null) return set.get();
        World world = scope == SpawnPoints.Scope.WORLD ? current : runtime.plugin.getServer().getWorlds().isEmpty() ? null : runtime.plugin.getServer().getWorlds().getFirst();
        if (world == null) return null;
        Location l = world.getSpawnLocation();
        return new TravelPoints.Point(world.getUID(), l.getBlockX() + .5, l.getY(), l.getBlockZ() + .5, l.getYaw(), 0);
    }

    /** The first-join spawn of the scope seen from {@code current} when it is set and its world is loaded. */
    java.util.Optional<TravelPoints.Point> firstSpawnPoint(World current) {
        return runtime.spawns.resolve(SpawnPoints.Kind.FIRST, SpawnPoints.Scope.read(runtime.plugin.getConfig()), current.getUID())
                .filter(p -> runtime.plugin.getServer().getWorld(p.world()) != null);
    }
}
