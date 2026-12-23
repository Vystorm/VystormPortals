package at.esoren.vystormportals.command;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.portal.internal.PortalEdits;
import at.esoren.vystormportals.travel.TravelGates;
import at.esoren.vystormportals.travel.storage.GateUpgrades;

import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Builds the Core command trees and argument suggestions. Server thread only. Internal, not API. */
public final class PortalCommands {
    private PortalCommands() {}

    private static Arg<String> upgradeTrack() {
        return Arg.word("track").suggests((ctx, prefix) -> java.util.Arrays.stream(GateUpgrades.Track.values()).map(t -> t.key).filter(k -> k.startsWith(prefix.toLowerCase(Locale.ROOT))).toList());
    }

    /** Internal, not API. */
    public static List<String> suggestions(String[] args, List<String> editableIds, List<String> visibleIds) {
        return suggestions(args, editableIds, visibleIds, List.of());
    }
    /** Internal, not API. */
    public static List<String> suggestions(String[] args, List<String> editableIds, List<String> visibleIds, List<String> playerNames) {
        if (args.length == 0) return List.of();
        String action = args[0].toLowerCase(Locale.ROOT);
        List<String> candidates;
        if (args.length == 1) candidates = List.of("list", "nearby", "menu", "info", "create", "link", "unlink", "delete", "access", "warmup", "trust", "untrust", "rename", "pause", "resume");
        else if (args.length == 2 && action.equals("info")) candidates = visibleIds;
        else if (args.length == 2 && Set.of("link", "unlink", "delete", "access", "warmup", "trust", "untrust", "rename", "pause", "resume").contains(action)) candidates = editableIds;
        else if (args.length == 3 && (action.equals("trust") || action.equals("untrust"))) candidates = playerNames;
        else if (args.length == 3 && action.equals("link")) candidates = editableIds.stream()
                .filter(id -> !id.equalsIgnoreCase(args[1])).toList();
        else if (args.length == 3 && action.equals("access")) candidates = List.of("public", "private");
        else return List.of();
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return candidates.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
    /**
     * {@code /vportal} as a Vystorm Core command tree: names, aliases, usage and help come from {@code commands.vportal.*}
     * in the language files ({@code /portale verbinden a b}, {@code /传送门 连接 a b}); English always works. Every node
     * hands the English ids to {@link #run}, so checks and messages are those of the menu and of earlier versions.
     */
    /**
     * Lists a subcommand (or a short gate command) in tab completion and help only while its feature is on (1.24.0).
     * Core asks {@link #offNow} at every completion and the reload hook replaces the config, so a switch applies at
     * once; the command still answers the off message. Without a plugin (tests) the node is unchanged.
     */
    private static CommandSpec.Builder hide(PortalsPlugin p, String sub, CommandSpec.Builder builder) {
        return p == null ? builder : builder.visibleWhen(() -> !p.offNow(sub));
    }
    /** Every node whose listing follows a switch. Internal, not API. */
    public static final List<String> SWITCHED = List.of("list", "nearby", "info", "create", "link", "unlink", "delete", "access",
            "warmup", "trust", "untrust", "rename", "pause", "resume", "menu", "trip", "home", "sethome", "delhome", "homes",
            "warp", "setwarp", "delwarp", "warps", "energy", "upgrades", "import", "spawn", "setspawn", "door", "rtp");
    private static Arg<String> newPortalName(PortalsPlugin plugin,String argument,String stem) {
        return Arg.word(argument).suggests((ctx,prefix)->{
            Player player=ctx.player();
            if(!player.hasPermission("vystormportals.create") && !player.hasPermission("vystormportals.admin")) return List.of();
            String name=prefix.toLowerCase(Locale.ROOT);
            if(name.isEmpty()) return List.of(PortalEdits.freeName(plugin.portals(),stem));
            if(!name.matches("[a-z0-9_-]{1,40}")) return List.of();
            if(!plugin.portals().containsKey(name)) return List.of(name);
            String next=PortalEdits.freeName(plugin.portals(),name+"-");
            return next.length()<=40?List.of(next):List.of();
        });
    }

    private static Arg<Integer> dimension(String name) {
        return Arg.integer(name,2,8).optional().suggests((ctx,prefix)->java.util.stream.IntStream.rangeClosed(2,8)
                .mapToObj(Integer::toString).filter(value->value.startsWith(prefix)).toList());
    }

    /** Internal, not API. */
    public static CommandSpec commandSpec(PortalsPlugin p) {
        return CommandSpec.command("vportal")
                .aliases("portal", "portals", "vportals")
                .playerOnly()
                .executes(ctx -> p.run(ctx.player()))
                .sub("list", s -> hide(p, "list", s).playerOnly().executes(ctx -> p.run(ctx.player(), "list")))
                .sub("nearby", s -> hide(p, "nearby", s).playerOnly().executes(ctx -> p.run(ctx.player(), "nearby")))
                .sub("trip", s -> hide(p, "trip", s).playerOnly().permission("vystormportals.use").arg(Arg.greedy("action").optional()
                        .suggests((ctx, prefix) -> p.trips == null ? List.of() : p.trips.suggest(ctx.player(), Arrays.copyOfRange(ctx.rawArgs(), 1, ctx.rawArgs().length)))).executes(ctx -> {
                    if (!PortalSwitches.on(p.getConfig(), PortalSwitches.TRIPS)) p.say(ctx.player(), PortalSwitches.OFF);
                    else if (!PortalSwitches.manual(p.getConfig())) p.needs(ctx.player(), PortalSwitches.MANUAL);
                    else if (p.trips == null) ctx.reply("failed");
                    else p.trips.command(ctx.player(), ctx.get("action"));
                }))
                .sub("menu", s -> hide(p, "menu", s).playerOnly().arg(Arg.greedy("action").optional()
                        .suggests((ctx,prefix) -> List.of("effects particles on","effects particles off","effects sound on","effects sound off","defaulthome","worlds")))
                        .executes(ctx -> {
                            String input = ctx.input("action");
                            if (input == null || input.isBlank()) p.run(ctx.player(),"menu");
                            else p.preference(ctx.player(),input);
                        }))
                .sub("info", s -> hide(p, "info", s).playerOnly().arg(portal(p, "info")).executes(ctx -> p.run(ctx.player(), "info", ctx.get("name"))))
                .sub("create", s -> hide(p, "create", s).playerOnly().arg(newPortalName(p,"name","portal-"))
                        .arg(dimension("width")).arg(dimension("height"))
                        .executes(ctx -> p.run(ctx.player(), args("create", ctx.get("name"), ctx.input("width"), ctx.input("height")))))
                .sub("link", s -> hide(p, "link", s).playerOnly().arg(portal(p, "link"))
                        .arg(Arg.word("target").suggests((ctx, prefix) -> p.complete(ctx.player(), "link", ctx.input("name"), prefix)))
                        .executes(ctx -> p.run(ctx.player(), "link", ctx.get("name"), ctx.get("target"))))
                .sub("unlink", s -> hide(p, "unlink", s).playerOnly().arg(portal(p, "unlink")).executes(ctx -> p.run(ctx.player(), "unlink", ctx.get("name"))))
                .sub("delete", s -> hide(p, "delete", s).playerOnly().arg(portal(p, "delete")).executes(ctx -> p.run(ctx.player(), "delete", ctx.get("name"))))
                .sub("access", s -> hide(p, "access", s).playerOnly().arg(portal(p, "access")).arg(Arg.choice("access", "public", "private"))
                        .executes(ctx -> p.run(ctx.player(), "access", ctx.get("name"), ctx.get("access"))))
                .sub("warmup", s -> hide(p, "warmup", s).playerOnly().arg(portal(p, "warmup")).arg(Arg.integer("ticks").suggests((ctx,prefix)->
                        List.of("0","10","20","40","60","100","200").stream().filter(n->n.startsWith(prefix)).toList()))
                        .executes(ctx -> p.run(ctx.player(), "warmup", ctx.get("name"), ctx.input("ticks"))))
                .sub("trust", s -> hide(p, "trust", s).playerOnly().arg(portal(p, "trust")).arg(trustee(p, "trust").optional())
                        .executes(ctx -> p.run(ctx.player(), args("trust", ctx.get("name"), ctx.get("player")))))
                .sub("untrust", s -> hide(p, "untrust", s).playerOnly().arg(portal(p, "untrust")).arg(trustee(p, "untrust"))
                        .executes(ctx -> p.run(ctx.player(), "untrust", ctx.get("name"), ctx.get("player"))))
                .sub("rename", s -> hide(p, "rename", s).playerOnly().arg(portal(p, "rename")).arg(newPortalName(p,"newname","portal-"))
                        .executes(ctx -> p.run(ctx.player(), "rename", ctx.get("name"), ctx.get("newname"))))
                .sub("pause", s -> hide(p, "pause", s).playerOnly().arg(portal(p, "pause")).executes(ctx -> p.run(ctx.player(), "pause", ctx.get("name"))))
                .sub("resume", s -> hide(p, "resume", s).playerOnly().arg(portal(p, "resume")).executes(ctx -> p.run(ctx.player(), "resume", ctx.get("name"))))
                .sub("home", s -> gateHome(p, hide(p, "home", s)))
                .sub("sethome", s -> gateSetHome(p, hide(p, "sethome", s)))
                .sub("delhome", s -> gateDelHome(p, hide(p, "delhome", s)))
                .sub("homes", s -> hide(p, "homes", s).playerOnly().executes(ctx -> p.travelList(ctx.player(), TravelGates.Kind.HOME)))
                .sub("warp", s -> gateWarp(p, hide(p, "warp", s)))
                .sub("setwarp", s -> gateSetWarp(p, hide(p, "setwarp", s)))
                .sub("delwarp", s -> gateDelWarp(p, hide(p, "delwarp", s)))
                .sub("warps", s -> hide(p, "warps", s).playerOnly().executes(ctx -> p.travelList(ctx.player(), TravelGates.Kind.WARP)))
                .sub("energy", s -> hide(p, "energy", s).playerOnly().executes(ctx -> p.gates(g -> g.energy(ctx.player()), ctx.player())))
                .sub("upgrades", s -> hide(p, "upgrades", s).playerOnly().arg(upgradeTrack().optional()).executes(ctx -> p.upgradeCommand(ctx.player(), ctx.input("track"))))
                .sub("spawn", s -> hide(p, "spawn", s).playerOnly().executes(ctx -> p.spawnCommand(ctx.player())))
                .sub("rtp", s -> hide(p, "rtp", s).playerOnly().arg(rtpClass(p)).executes(ctx -> p.rtpCommand(ctx.player(), ctx.input("class"))))
                .sub("setspawn", s -> hide(p, "setspawn", s).playerOnly().arg(spawnPoint(p)).arg(spawnAction(p)).executes(ctx -> p.setSpawnCommand(ctx.player(), ctx.input("point"), ctx.input("action"))))
                .sub("door", s -> hide(p, "door", s).playerOnly().arg(newPortalName(p,"name","door-").optional())
                        .executes(ctx -> p.run(ctx.player(), args("door", ctx.get("name")))))
                .sub("extras", s -> s.permission("vystormportals.commands").visibleWhen(() -> false).arg(Arg.word("name"))
                        .arg(Arg.greedy("change").optional()).executes(ctx -> p.extrasCommand(ctx.sender(), ctx.get("name"), ctx.get("change"))))
                .sub("import", s -> hide(p, "import", s).permission("vystormportals.admin").arg(Arg.choice("source", "huskhomes"))
                        .executes(ctx -> p.importHuskHomes(ctx.sender())))
                .build();
    }
    private static Arg<String> homeName(PortalsPlugin p) {
        return Arg.word("home").suggests((ctx, prefix) -> p.gates == null ? List.of() : p.gates.homeNames(ctx.player()).stream().filter(n -> n.startsWith(prefix.toLowerCase(Locale.ROOT))).toList());
    }
    private static Arg<String> warpName(PortalsPlugin p) {
        return Arg.word("warp").suggests((ctx, prefix) -> p.gates == null ? List.of() : p.gates.warpNames(ctx.player()).stream().filter(n -> n.startsWith(prefix.toLowerCase(Locale.ROOT))).toList());
    }
    private static Arg<String> managedWarp(PortalsPlugin p) {
        return Arg.word("warp").suggests((ctx, prefix) -> p.gates == null || !ctx.player().hasPermission("vystormportals.warp.manage") ? List.of()
                : p.gates.points().warps().keySet().stream().filter(n -> n.startsWith(prefix.toLowerCase(Locale.ROOT))).toList());
    }
    private static CommandSpec.Builder gateHome(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(homeName(p).optional()).executes(ctx -> p.gates(g -> g.home(ctx.player(), ctx.input("home")), ctx.player()));
    }
    private static CommandSpec.Builder gateSetHome(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(homeName(p).optional()).executes(ctx -> p.gates(g -> g.setHome(ctx.player(), ctx.input("home")), ctx.player()));
    }
    private static CommandSpec.Builder gateDelHome(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(homeName(p)).executes(ctx -> p.gates(g -> g.deleteHome(ctx.player(), ctx.get("home")), ctx.player()));
    }
    private static CommandSpec.Builder gateWarp(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(warpName(p)).executes(ctx -> p.gates(g -> g.warp(ctx.player(), ctx.get("warp")), ctx.player()));
    }
    private static CommandSpec.Builder gateSetWarp(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(managedWarp(p)).executes(ctx -> p.gates(g -> g.setWarp(ctx.player(), ctx.get("warp")), ctx.player()));
    }
    private static CommandSpec.Builder gateDelWarp(PortalsPlugin p, CommandSpec.Builder s) {
        return s.playerOnly().arg(managedWarp(p)).executes(ctx -> p.gates(g -> g.deleteWarp(ctx.player(), ctx.get("warp")), ctx.player()));
    }
    /** {@code first} for /setspawn (1.28.0). */
    private static Arg<String> spawnPoint(PortalsPlugin p) {
        return Arg.word("point").optional().suggests((ctx, prefix) -> "first".startsWith(prefix.toLowerCase(Locale.ROOT)) ? List.of("first") : List.of());
    }
    /** {@code clear} after /setspawn first (1.28.0). */
    private static Arg<String> spawnAction(PortalsPlugin p) {
        return Arg.word("action").optional().suggests((ctx, prefix) -> "clear".startsWith(prefix.toLowerCase(Locale.ROOT)) ? List.of("clear") : List.of());
    }
    /** The distance class of /rtp (1.35.0): optional, the first class when left out. */
    private static Arg<String> rtpClass(PortalsPlugin p) {
        return Arg.word("class").optional().suggests((ctx, prefix) -> p == null ? List.of() : p.rtpClasses(ctx.player()).stream()
                .filter(name -> name.startsWith(prefix.toLowerCase(Locale.ROOT))).toList());
    }
    /** Short root command /rtp (random-teleport.short-commands, 1.35.0). Internal, not API. */
    public static List<CommandSpec> rtpCommands(PortalsPlugin p) {
        return List.of(hide(p, "rtp", CommandSpec.command("rtp")).playerOnly().arg(rtpClass(p)).executes(ctx -> p.rtpCommand(ctx.player(), ctx.input("class"))).build());
    }
    /** Short root commands /spawn and /setspawn (spawn.short-commands, 1.28.0). Internal, not API. */
    public static List<CommandSpec> spawnCommands(PortalsPlugin p) {
        return List.of(
                hide(p, "spawn", CommandSpec.command("spawn")).playerOnly().executes(ctx -> p.spawnCommand(ctx.player())).build(),
                hide(p, "setspawn", CommandSpec.command("setspawn")).playerOnly().arg(spawnPoint(p)).arg(spawnAction(p)).executes(ctx -> p.setSpawnCommand(ctx.player(), ctx.input("point"), ctx.input("action"))).build());
    }
    /** Short root commands /home, /sethome, /delhome, /homes, /warp, /setwarp, /delwarp, /warps (travel-gates.short-commands). Internal, not API. */
    public static List<CommandSpec> gateCommands(PortalsPlugin p) {
        return List.of(
                gateHome(p, hide(p, "home", CommandSpec.command("home"))).build(),
                gateSetHome(p, hide(p, "sethome", CommandSpec.command("sethome"))).build(),
                gateDelHome(p, hide(p, "delhome", CommandSpec.command("delhome"))).build(),
                hide(p, "homes", CommandSpec.command("homes")).playerOnly().executes(ctx -> p.travelList(ctx.player(), TravelGates.Kind.HOME)).build(),
                gateWarp(p, hide(p, "warp", CommandSpec.command("warp"))).build(),
                gateSetWarp(p, hide(p, "setwarp", CommandSpec.command("setwarp"))).build(),
                gateDelWarp(p, hide(p, "delwarp", CommandSpec.command("delwarp"))).build(),
                hide(p, "warps", CommandSpec.command("warps")).playerOnly().executes(ctx -> p.travelList(ctx.player(), TravelGates.Kind.WARP)).build());
    }
    private static Arg<String> portal(PortalsPlugin p, String action) {
        return Arg.word("name").suggests((ctx, prefix) -> p.complete(ctx.player(), action, prefix));
    }
    private static Arg<String> trustee(PortalsPlugin p, String action) {
        return Arg.word("player").suggests((ctx, prefix) -> p.complete(ctx.player(), action, ctx.input("name"), prefix));
    }
    /** The English argument list without the optional values left out. */
    private static String[] args(String... values) {
        return Arrays.stream(values).filter(Objects::nonNull).toArray(String[]::new);
    }
}
