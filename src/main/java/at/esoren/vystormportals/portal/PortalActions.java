package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.internal.DoorPortals;
import at.esoren.vystormportals.portal.internal.FlatPortals;
import at.esoren.vystormportals.portal.internal.PortalEdits;
import at.esoren.vystormportals.portal.internal.PortalShapes;
import at.esoren.vystormportals.trips.PortalTrip;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Runs manual portal commands and confirmations against the current portal map. Server thread only. */
final class PortalActions {
    private final PortalsPlugin runtime;

    PortalActions(PortalsPlugin runtime) { this.runtime = runtime; }

    private Portal editable(Player p, String id) {
        Portal portal = runtime.portals.get(id.toLowerCase(Locale.ROOT));
        if (portal == null) throw new PortalInputException("unknown-portal", "Unknown portal: " + id, id);
        if (!runtime.canEdit(p, portal)) throw new PortalInputException("not-owner", "Not your portal");
        return portal;
    }
    boolean execute(Player player, String[] args) {
        return execute(player,args,null);
    }
    private boolean execute(Player player, String[] args, Map<String,Portal> approved) {
        CommandSender sender = player;
        if (args.length == 0 && runtime.menu != null && PortalSwitches.menu(runtime.getConfig()) && player.hasPermission("vystormportals.menu") && player.hasPermission("vystormportals.use")) {
            runtime.menus.openMenu(player);
            return true;
        }
        String action = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        String off = runtime.switchOf(action);
        if (off != null) {
            runtime.say(sender, PortalSwitches.OFF);
            return true;
        }
        try {
            if (action.equals("nearby")) {
                if (args.length != 1) {
                    runtime.say(sender, "usage");
                    return true;
                }
                List<Portal> nearby = runtime.nearby(player);
                if (nearby.isEmpty()) runtime.say(sender, "nearby-empty");
                else {
                    runtime.say(sender, "nearby-title");
                    Point3 position = new Point3(player.getLocation().getX(), player.getLocation().getY(), player.getLocation().getZ());
                    for (Portal p : nearby) runtime.say(sender, "nearby-entry", p.id(), (long)Math.ceil(Math.sqrt(p.frame().origin().distanceSquared(position))), Objects.toString(p.target(), "-"));
                }
                return true;
            }
            if (action.equals("list")) {
                runtime.say(sender, "list", runtime.portals.values().stream().filter(p -> runtime.allowed(player, p)).map(p -> p.id() + " -> " + Objects.toString(p.target(), "-")).toList());
                return true;
            }
            if (action.equals("info")) {
                if (args.length != 2) {
                    runtime.say(sender, "usage");
                    return true;
                }
                Portal p = runtime.portals.get(args[1].toLowerCase(Locale.ROOT));
                if (p == null || !runtime.allowed(player, p)) throw new PortalInputException("unknown-portal", "Unknown portal: " + args[1], args[1]);
                World world = runtime.getServer().getWorld(p.frame().world());
                Object[] details = PortalCommandActions.info(p, world == null ? p.frame().world().toString() : world.getName(), runtime.getServer().getOfflinePlayer(p.owner()).getName());
                Portal linked = runtime.target(p);
                if (linked != null && !runtime.allowed(player,linked)) details[6] = "-";
                if (runtime.lang != null) details[4] = runtime.lang.plain(player, p.publicAccess() ? "menu.public" : "menu.private");
                runtime.say(sender, "info", details);
                Portal partner = runtime.target(p);
                if (partner == null || !runtime.allowed(player, partner)) runtime.say(sender,"route-unavailable",p.id());
                else if (runtime.routeOpen(p, partner)) runtime.say(sender,"status-open",p.id());
                else {
                    Portal blocking = runtime.maintenanceOn() && p.paused() || !runtime.hoursOpen(p) ? p : partner;
                    if (runtime.maintenanceOn() && blocking.paused()) runtime.say(sender,"status-paused",blocking.id());
                    else if (runtime.lang != null) runtime.lang.send(player,"hours.closed","name",blocking.id(),"time",runtime.schedule.nextOpening(blocking));
                }
                return true;
            }
            if (action.equals("menu")) {
                if (args.length != 1) {
                    runtime.say(sender, "usage");
                    return true;
                }
                if (runtime.menu != null && runtime.getConfig().getBoolean("menu.enabled", true) && !PortalSwitches.manual(runtime.getConfig())) {
                    runtime.needs(sender, PortalSwitches.MANUAL);
                    return true;
                }
                if (runtime.menu == null || !PortalSwitches.menu(runtime.getConfig())) {
                    runtime.say(sender, PortalSwitches.OFF);
                    return true;
                }
                if (!player.hasPermission("vystormportals.menu") || !player.hasPermission("vystormportals.use")) {
                    runtime.say(sender, "denied");
                    return true;
                }
                runtime.menus.openMenu(player);
                return true;
            }
            if (!player.hasPermission("vystormportals.create") && !player.hasPermission("vystormportals.admin")
                    && !(player.hasPermission("vystormportals.flat") && Set.of("link","unlink","delete","access","trust","untrust","rename","pause","resume","warmup").contains(action))) {
                runtime.say(sender, "denied");
                return true;
            }
            Map<String, Portal> next = new TreeMap<>(runtime.portals);
            switch (action) {
                case "create" -> {
                    if (args.length < 2 || args.length > 4) {
                        runtime.say(sender, "usage");
                        break;
                    }
                    String id = args[1].toLowerCase(Locale.ROOT);
                    if (next.containsKey(id)) throw new PortalInputException("name-exists", "Name already exists");
                    // 1.28.0: looking down at the bottom of a closed hole (or up into one) makes a flat portal of that hole
                    FlatPortals.Hole hole = PortalSwitches.flat(runtime.getConfig()) ? runtime.creation.lookedAtHole(player) : null;
                    if (hole != null) {
                        if (!runtime.creation.mayCreate(player, hole.frame(player.getWorld().getUID()))) break;
                        Portal flat = runtime.creation.flatPortal(id, player, hole);
                        next.put(id, flat);
                        runtime.commit(next);
                        runtime.say(sender, "flat-created", id, hole.width() + "x" + hole.depth());
                        runtime.core.particle().visuals().particles(player, Particle.END_ROD, FlatPortals.outline(hole, 12), null);
                        break;
                    }
                    int width = args.length > 2 ? PortalCommandActions.number(args[2], "width") : 3, height = args.length > 3 ? PortalCommandActions.number(args[3], "height") : 3;
                    if (width < 2 || width > 8 || height < 2 || height > 8) throw new PortalInputException("dimensions", "Dimensions must be 2..8");
                    int facing = Math.floorMod(Math.round(player.getLocation().getYaw() / 90f) + 2, 4);
                    Location at = player.getLocation();
                    ViewFrame frame = new ViewFrame(player.getWorld().getUID(), PortalShapes.uprightOrigin(at.getBlockX(), at.getBlockY(), at.getBlockZ(), facing, width), facing, width / 2.0, height);
                    if (!runtime.creation.mayCreate(player, frame)) break;
                    for (double x = -frame.halfWidth() + .5; x < frame.halfWidth(); x++) for (int y = 0; y < height; y++) {
                        BlockPosition p = BlockPosition.containing(frame.global(new Point3(x, y + .5, 0)));
                        if (!player.getWorld().isChunkLoaded(p.x()>>4, p.z()>>4) || !player.getWorld().getBlockAt(p.x(), p.y(), p.z()).isPassable()) throw new PortalInputException("aperture", "Aperture must be clear and loaded");
                    }
                    next.put(id, new Portal(id, player.getUniqueId(), frame, null, true, 0));
                    runtime.commit(next);
                    runtime.say(sender, "created", id);
                    runtime.core.particle().visuals().particles(player, Particle.END_ROD, runtime.core.particle().paths().outline(frame, 12), null);
                }
                case "door" -> {
                    if (args.length > 2) {
                        runtime.say(sender, "usage");
                        break;
                    }
                    org.bukkit.block.Block looked = player.getTargetBlockExact(5);
                    ViewFrame frame = looked == null ? null : DoorPortals.frame(player.getWorld().getUID(), looked.getX(), looked.getY(), looked.getZ(), PortalFrames.doorProbe(player.getWorld()));
                    if (frame == null) throw new PortalInputException("door-none", "Look at a door");
                    String partner = runtime.creation.partner(player, true);
                    if (!runtime.creation.mayCreate(player, frame) || partner != null && !runtime.creation.mayCreate(player, runtime.portals.get(partner).frame())) break;
                    if (!runtime.creation.mayBuild(player, looked)) throw new PortalInputException("protected", "You may not build here");
                    for (Portal other : next.values())
                        if (other.shape() == Portal.Shape.DOOR && other.frame().world().equals(frame.world()) && other.frame().origin().distanceSquared(frame.origin()) < .25) {
                            // T-325: a door portal whose door was broken is lit again by marking the new door
                            if (runtime.unlit != null && runtime.unlit.out(other.id()) && runtime.canEdit(player, other)) {
                                if (!other.frame().equals(frame)) {
                                    next.put(other.id(), new Portal(other.id(), other.owner(), frame, other.target(), other.publicAccess(), other.warmupTicks(), other.trusted(), other.paused(), Portal.Shape.DOOR));
                                    runtime.commit(next);
                                }
                                runtime.unlit.put(other.id(), false);
                                runtime.say(sender, "door-created", other.id());
                                return true;
                            }
                            throw new PortalInputException("door-taken", "That door is already portal " + other.id(), other.id());
                        }
                    String id = args.length == 2 ? args[1].toLowerCase(Locale.ROOT) : PortalEdits.freeName(next, "door-");
                    if (next.containsKey(id)) throw new PortalInputException("name-exists", "Name already exists");
                    next.put(id, new Portal(id, player.getUniqueId(), frame, null, true, 0, Set.of(), false, Portal.Shape.DOOR));
                    if (partner != null) next = PortalEdits.linked(next, id, partner);
                    runtime.commit(next);
                    runtime.creation.rememberPair(player, id, partner);
                    if (partner != null) runtime.say(sender, "door-linked", id, partner);
                    else runtime.say(sender, "door-created", id);
                }
                case "link" -> {
                    if (args.length != 3) {
                        runtime.say(sender, "usage");
                        break;
                    }
                    Portal a = editable(player, args[1]), b = editable(player, args[2]);
                    if (!runtime.creation.mayCreate(player, a.frame()) || !runtime.creation.mayCreate(player, b.frame())) break;
                    Map<String,Portal> linked = PortalEdits.linked(next,a.id(),b.id());
                    List<String> displaced = next.values().stream().filter(p -> p.target()!=null && !Objects.equals(p.target(),linked.get(p.id()).target())).map(Portal::id).toList();
                    if ((!displaced.isEmpty() || approved!=null) && approved != runtime.portals) {
                        var snapshot = runtime.portals;
                        runtime.confirm(player,"menu.link",runtime.lang.plain(player,"panel.link-confirm","name",a.id(),"target",b.id())+"\n"+String.join(", ",displaced),
                                () -> execute(player,args,snapshot), () -> {});
                        break;
                    }
                    runtime.commit(linked);
                    runtime.say(sender, "linked", a.id(), b.id());
                }
                case "unlink" -> {
                    if (args.length != 2) {
                        runtime.say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    if (next.equals(PortalEdits.unlinked(next, p.id()))) throw new PortalInputException("not-linked", "Portal " + p.id() + " is not linked", p.id());
                    runtime.commit(PortalEdits.unlinked(next, p.id()));
                    runtime.say(sender, "unlinked", p.id());
                }
                case "delete" -> {
                    if (args.length != 2) {
                        runtime.say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    if (approved != runtime.portals) {
                        var snapshot = runtime.portals;
                        List<String> affected = next.values().stream().filter(other -> p.id().equals(other.target())).map(Portal::id).toList();
                        runtime.confirm(player,"menu.delete",runtime.lang.plain(player,"panel.delete-confirm","name",p.id())+"\n"+String.join(", ",affected),
                                () -> execute(player,args,snapshot), () -> {});
                        break;
                    }
                    next.remove(p.id());
                    next.replaceAll((id, value) -> Objects.equals(value.target(), p.id()) ? value.link(null) : value);
                    runtime.commit(next);
                    runtime.say(sender, "deleted", p.id());
                }
                case "access" -> {
                    if (args.length != 3 || !(args[2].equalsIgnoreCase("public") || args[2].equalsIgnoreCase("private"))) {
                        runtime.say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    next.put(p.id(), p.access(args[2].equalsIgnoreCase("public")));
                    runtime.commit(next);
                    runtime.say(sender, "updated", p.id());
                }
                case "warmup" -> {
                    if (args.length != 3) {
                        runtime.say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    next.put(p.id(), p.warmup(PortalCommandActions.number(args[2], "warmup")));
                    runtime.commit(next);
                    runtime.say(sender, "updated", p.id());
                }
                case "pause", "resume" -> {
                    if (args.length != 2) {
                        runtime.say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    next.put(p.id(), p.pause(action.equals("pause")));
                    runtime.commit(next);
                    runtime.say(sender, action.equals("pause") ? "status-paused" : "status-open", p.id());
                }
                case "rename" -> {
                    if (args.length != 3) {
                        runtime.say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    String newId = args[2].toLowerCase(Locale.ROOT);
                    Map<String,Portal> updated = PortalEdits.renamed(next, p.id(), newId);
                    if (runtime.tripStoreFailed)
                        throw new java.io.IOException("Repair trips.yml before renaming a portal");
                    Map<String,PortalTrip> before = Map.of();
                    try {
                        if (runtime.hours != null && runtime.hours.of(p.id()).isPresent()) runtime.hours.set(newId, runtime.hours.of(p.id()).get());
                        if (runtime.styles != null && !runtime.styles.of(p.id()).plain()) runtime.styles.set(newId, runtime.styles.of(p.id()));
                        if (runtime.trips != null) before = runtime.trips.renameStop(p.id(),newId);
                        if (runtime.extras != null) runtime.extras.rename(p.id(), newId);
                        runtime.commit(updated);
                    } catch (Exception failure) {
                        if (runtime.trips != null) runtime.trips.restoreStops(before);
                        if (runtime.hours != null) runtime.hours.retain(runtime.portals.keySet());
                        if (runtime.styles != null) runtime.styles.retain(runtime.portals.keySet());
                        throw failure;
                    }
                    runtime.say(sender, "renamed", p.id(), newId);
                }
                case "trust", "untrust" -> {
                    if (!runtime.trust.enabled()) {
                        runtime.say(sender, PortalSwitches.OFF);
                        break;
                    }
                    if (args.length == 2 && action.equals("trust")) {
                        Portal p = editable(player, args[1]);
                        runtime.say(sender, "trusted-list", p.id(), p.trusted().isEmpty() ? "-" : String.join(", ", p.trusted().stream().map(runtime::playerName).toList()));
                        break;
                    }
                    if (args.length != 3) {
                        runtime.say(sender, "usage");
                        break;
                    }
                    Portal p = editable(player, args[1]);
                    OfflinePlayer who = findPlayer(args[2], p);
                    boolean add = action.equals("trust");
                    runtime.commit(PortalEdits.trusted(next, p.id(), who.getUniqueId(), add, runtime.trust.maxPerPortal()));
                    String name = Objects.requireNonNullElse(who.getName(), args[2]);
                    runtime.say(sender, add ? "trusted" : "untrusted", p.id(), name);
                    Player online = who.getPlayer();
                    if (online != null && !online.equals(player)) runtime.say(online, add ? "trusted-notify" : "untrusted-notify", player.getName(), p.id());
                }
                default -> runtime.say(sender, "usage");
            }
        } catch (IllegalArgumentException error) {
            runtime.say(sender, "invalid", error instanceof PortalInputException input ? input.translated(runtime.lang, sender) : error.getMessage());
        } catch (Exception failure) {
            runtime.getLogger().severe("Portal update failed; runtime state retained: " + failure);
            runtime.say(sender, "failed");
        }
        return true;
    }
    /** Online player, a known offline player, or (for untrust) a trusted entry by its last known name. */
    private OfflinePlayer findPlayer(String name, Portal portal) {
        Player online = runtime.getServer().getPlayerExact(name);
        if (online != null) return online;
        for (UUID id : portal.trusted()) {
            OfflinePlayer known = runtime.getServer().getOfflinePlayer(id);
            if (name.equals(id.toString()) || name.equalsIgnoreCase(known.getName())) return known;
        }
        OfflinePlayer cached = runtime.core.compat().platform().getOfflinePlayerIfCached(name);
        if (cached == null || !cached.hasPlayedBefore()) throw new PortalInputException("unknown-player", "Unknown player: " + name, name);
        return cached;
    }
}
