package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.travel.internal.GateRules;
import at.esoren.vystormportals.travel.storage.PortalEnergy;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import java.io.IOException;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;

/** Validates and edits homes and warps and handles their commands. Server thread only. */
final class GateDestinations {
    private final TravelGates runtime;

    GateDestinations(TravelGates runtime) { this.runtime = runtime; }

    /** Homes a player may have: the highest vystormportals.homes.N permission (1..100), else travel-gates.homes.max. */
    int maxHomes(Player player) {
        int best = runtime.settings.maxHomes();
        for (int n = 100; n > best; n--) if (player.hasPermission("vystormportals.homes." + n)) return n;
        return best;
    }

    // ---- commands -------------------------------------------------------------------------------------------------

    void home(Player player, String name) {
        if (!check(player, "vystormportals.home")) return;
        if (!runtime.mayStart(player)) return;
        SortedMap<String, TravelPoints.Point> mine = runtime.points.homes(player.getUniqueId());
        if (mine.isEmpty()) { runtime.plugin.say(player, "gate.no-homes"); return; }
        if (name == null) {
            for (String tag : player.getScoreboardTags()) {
                if (tag.startsWith("vportal.home.") && mine.containsKey(tag.substring("vportal.home.".length()))) {
                    name = tag.substring("vportal.home.".length());
                    break;
                }
            }
        }
        if (name == null && mine.size() > 1 && !mine.containsKey("home")) { homes(player); return; }
        String key = name == null ? (mine.containsKey("home") ? "home" : mine.firstKey()) : name.toLowerCase(Locale.ROOT);
        TravelPoints.Point point = mine.get(key);
        if (point == null) { runtime.plugin.say(player, "gate.unknown-home", key); return; }
        runtime.opening.open(player, TravelGates.Kind.HOME, key, point);
    }

    void setHome(Player player, String name) { requestSet(player,TravelGates.Kind.HOME,name,()->{}); }

    TravelGates.Msg setHomeMsg(Player player, String name) { return setHomeMsg(player,name,null); }
    private TravelGates.Msg setHomeMsg(Player player, String name, TravelPoints.Point proposed) {
        TravelGates.Msg refused = refusal(player, "vystormportals.home");
        if (refused != null) return refused;
        String key = name == null ? "home" : name.toLowerCase(Locale.ROOT);
        if (!TravelPoints.validName(key)) return new TravelGates.Msg(false, "gate.invalid-name");
        SortedMap<String, TravelPoints.Point> mine = runtime.points.homes(player.getUniqueId());
        int max = maxHomes(player);
        if (!mine.containsKey(key) && mine.size() >= max) return new TravelGates.Msg(false, "gate.home-limit", max);
        TravelPoints.Point destination = proposed == null ? TravelGates.here(player) : proposed;
        TravelGates.Msg unsafe = runtime.plugin.standingRoom(destination, player.getHeight());
        if (unsafe != null) return unsafe;
        try { runtime.points.setHome(player.getUniqueId(), key, destination); return new TravelGates.Msg(true, "gate.home-set", key); }
        catch (IOException failure) { runtime.plugin.getLogger().warning("Cannot save travel.yml: " + failure.getMessage()); return new TravelGates.Msg(false, "failed"); }
    }

    void deleteHome(Player player, String name) { runtime.say(player, deleteHomeMsg(player, name)); }

    TravelGates.Msg deleteHomeMsg(Player player, String name) {
        TravelGates.Msg refused = refusal(player, "vystormportals.home");
        if (refused != null) return refused;
        try {
            if (runtime.points.deleteHome(player.getUniqueId(), name.toLowerCase(Locale.ROOT))) return new TravelGates.Msg(true, "gate.home-deleted", name);
            return new TravelGates.Msg(false, "gate.unknown-home", name);
        } catch (IOException failure) { return new TravelGates.Msg(false, "failed"); }
    }

    void homes(Player player) {
        if (!check(player, "vystormportals.home")) return;
        Set<String> mine = runtime.points.homes(player.getUniqueId()).keySet();
        if (mine.isEmpty()) runtime.plugin.say(player, "gate.no-homes");
        else runtime.plugin.say(player, "gate.homes", String.join(", ", mine), mine.size(), maxHomes(player));
    }

    void warp(Player player, String name) {
        if (!check(player, "vystormportals.warp")) return;
        if (!runtime.mayStart(player)) return;
        String key = name.toLowerCase(Locale.ROOT);
        TravelPoints.Point point = runtime.points.warps().get(key);
        if (point == null || !mayUseWarp(player, key)) { runtime.plugin.say(player, "gate.unknown-warp", key); return; }
        runtime.opening.open(player, TravelGates.Kind.WARP, key, point);
    }

    boolean mayUseWarp(Player player, String name) {
        return player.hasPermission("vystormportals.warp") && (player.hasPermission("vystormportals.warp.*")
                || player.hasPermission("vystormportals.warp." + name) || !permissionPerWarp());
    }

    private boolean permissionPerWarp() { return runtime.plugin.getConfig().getBoolean("travel-gates.warps.permission-per-warp", false); }

    void setWarp(Player player, String name) { requestSet(player,TravelGates.Kind.WARP,name,()->{}); }

    TravelGates.Msg setWarpMsg(Player player, String name) { return setWarpMsg(player,name,null); }
    private TravelGates.Msg setWarpMsg(Player player, String name, TravelPoints.Point proposed) {
        TravelGates.Msg refused = refusal(player, "vystormportals.warp.manage");
        if (refused != null) return refused;
        String key = name.toLowerCase(Locale.ROOT);
        if (!TravelPoints.validName(key)) return new TravelGates.Msg(false, "gate.invalid-name");
        TravelPoints.Point destination = proposed == null ? TravelGates.here(player) : proposed;
        TravelGates.Msg unsafe = runtime.plugin.standingRoom(destination, player.getHeight());
        if (unsafe != null) return unsafe;
        try { runtime.points.setWarp(key, destination); return new TravelGates.Msg(true, "gate.warp-set", key); }
        catch (IOException failure) { return new TravelGates.Msg(false, "failed"); }
    }

    void deleteWarp(Player player, String name) { runtime.say(player, deleteWarpMsg(player, name)); }

    TravelGates.Msg deleteWarpMsg(Player player, String name) {
        TravelGates.Msg refused = refusal(player, "vystormportals.warp.manage");
        if (refused != null) return refused;
        try {
            if (runtime.points.deleteWarp(name.toLowerCase(Locale.ROOT))) return new TravelGates.Msg(true, "gate.warp-deleted", name);
            return new TravelGates.Msg(false, "gate.unknown-warp", name);
        } catch (IOException failure) { return new TravelGates.Msg(false, "failed"); }
    }

    void warps(Player player) {
        if (!check(player, "vystormportals.warp")) return;
        List<String> list = runtime.points.warps().keySet().stream().filter(w -> mayUseWarp(player, w)).toList();
        if (list.isEmpty()) runtime.plugin.say(player, "gate.no-warps");
        else runtime.plugin.say(player, "gate.warps", String.join(", ", list));
    }

    void energy(Player player) {
        PortalEnergy.Rules rules = runtime.energy.rules();
        if (!rules.enabled()) { runtime.plugin.say(player, PortalSwitches.OFF); return; }
        if (!runtime.settings.enabled()) { runtime.plugin.needs(player, PortalSwitches.TRAVEL_GATES); return; }
        double value = runtime.energy.current(player.getUniqueId(), runtime.clock.getAsLong());
        long full = rules.secondsUntil(value, rules.max());
        runtime.plugin.say(player, "gate.energy", (long) Math.floor(value), (long) rules.max(), runtime.plugin.duration(player, full));
    }

    List<String> homeNames(Player player) { return List.copyOf(runtime.points.homes(player.getUniqueId()).keySet()); }
    List<String> warpNames(Player player) { return runtime.points.warps().keySet().stream().filter(w -> mayUseWarp(player, w)).toList(); }

    private boolean check(Player player, String permission) {
        TravelGates.Msg refused = refusal(player, permission);
        if (refused != null) runtime.say(player, refused);
        return refused == null;
    }

    /** Why the player may not use the part of {@code permission} now, or null when they may. */
    private TravelGates.Msg refusal(Player player, String permission) {
        // travel-gates.homes.enabled / travel-gates.warps.enabled (1.24.0): homes and warps can be switched apart
        String part = permission.startsWith("vystormportals.home") ? PortalSwitches.HOMES : PortalSwitches.WARPS;
        if (!PortalSwitches.on(runtime.plugin.getConfig(), part)) return new TravelGates.Msg(false, PortalSwitches.OFF);
        if (!runtime.settings.enabled()) return new TravelGates.Msg(false, PortalSwitches.NEEDS,
                runtime.plugin.plain(player, PortalSwitches.labelKey(PortalSwitches.TRAVEL_GATES)), PortalSwitches.TRAVEL_GATES);
        if (!player.hasPermission(permission)) return new TravelGates.Msg(false, "denied");
        return null;
    }

    String describe(TravelPoints.Point point) {
        World world=runtime.plugin.getServer().getWorld(point.world());
        return String.format(Locale.ROOT,"%s (%.2f, %.2f, %.2f)",world==null?point.world():world.getName(),point.x(),point.y(),point.z());
    }

    private TravelPoints.Point saved(Player player, TravelGates.Kind kind, String key) {
        return kind==TravelGates.Kind.HOME ? runtime.points.homes(player.getUniqueId()).get(key) : runtime.points.warps().get(key);
    }

    void requestSet(Player player, TravelGates.Kind kind, String name, Runnable done) {
        String key=name==null?"home":name.toLowerCase(Locale.ROOT);
        TravelGates.Msg denied=refusal(player,kind==TravelGates.Kind.HOME?"vystormportals.home":"vystormportals.warp.manage");
        if(denied!=null) {runtime.say(player,denied);done.run();return;}
        TravelPoints.Point old=saved(player,kind,key);
        TravelPoints.Point proposed=TravelGates.here(player);
        Runnable save=()->{
            if(java.util.Objects.equals(old,saved(player,kind,key))) {
                runtime.say(player,kind==TravelGates.Kind.HOME?setHomeMsg(player,key,proposed):setWarpMsg(player,key,proposed));
            } else runtime.plugin.say(player,"qol.changed");
            done.run();
        };
        if(old==null) save.run();
        else runtime.plugin.confirm(player,kind==TravelGates.Kind.HOME?"travel.set-home":"travel.set-warp",key+"\n"+describe(old)+" → "+describe(proposed),save,done);
    }
}
