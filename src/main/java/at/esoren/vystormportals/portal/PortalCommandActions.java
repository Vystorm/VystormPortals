package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.command.PortalCommands;
import at.esoren.vystormportals.integration.HuskHomesImport;
import at.esoren.vystormportals.portal.storage.PortalExtras;
import at.esoren.vystormportals.travel.TravelGates;
import at.esoren.vystormportals.travel.storage.SpawnPoints;

import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Handles preferences, travel shortcuts, imports and extra destinations. Server thread only. Internal, not API. */
public final class PortalCommandActions {
    private final PortalsPlugin runtime;

    PortalCommandActions(PortalsPlugin runtime) { this.runtime = runtime; }

    void register() {
        runtime.core.command().register(runtime.owner, runtime.lang, PortalCommands.commandSpec(runtime));
        if (runtime.getConfig().getBoolean("travel-gates.enabled", true) && runtime.getConfig().getBoolean("travel-gates.short-commands", true))
            for (CommandSpec spec : PortalCommands.gateCommands(runtime)) {
                try {
                    runtime.core.command().register(runtime.owner, runtime.lang, spec);
                } catch (RuntimeException taken) {
                    runtime.getLogger().info("/" + spec.name() + " not registered (" + taken.getMessage() + "); /vportal " + spec.name() + " still works");
                }
            }
        // 1.28.0: /spawn and /setspawn are left to another plugin that already has them (EssentialsX-like); the console says so
        if (PortalSwitches.spawn(runtime.getConfig()) && runtime.getConfig().getBoolean("spawn.short-commands", true))
            registerShort(PortalCommands.spawnCommands(runtime));
        // 1.35.0: /rtp, also left to another plugin that already has it
        if (PortalSwitches.on(runtime.getConfig(), PortalSwitches.RANDOM) && runtime.getConfig().getBoolean("random-teleport.short-commands", true))
            registerShort(PortalCommands.rtpCommands(runtime));
    }

    /** Registers short root commands unless another plugin names them in its plugin.yml; the console says what happened. */
    private void registerShort(List<CommandSpec> specs) {
        for (CommandSpec spec : specs) {
            String foreign = foreignOwner(spec.name());
            if (foreign != null) {
                runtime.getLogger().info("/" + spec.name() + " belongs to " + foreign + "; Vystorm Portals leaves it alone, use /vportal " + spec.name());
                continue;
            }
            try {
                var registration = runtime.core.command().register(runtime.owner, runtime.lang, spec);
                String conflict = registration == null ? null : registration.labelConflict();
                if (conflict != null) runtime.getLogger().info("/" + spec.name() + " is taken (" + conflict + "); use /vportal " + spec.name() + " or /vystormportals:" + spec.name());
            } catch (RuntimeException | LinkageError taken) {
                runtime.getLogger().info("/" + spec.name() + " not registered (" + taken.getMessage() + "); /vportal " + spec.name() + " still works");
            }
        }
    }

    /** Language key of how a portal with more destinations picks one. Internal, not API. */
    public static String modeKey(PortalExtras.Mode mode) {
        return mode == PortalExtras.Mode.ROTATE ? "extras.mode-rotate" : "extras.mode-random";
    }

    /**
     * 1.33.0, for the console and scripts (players use the portal menu; hidden from help and tab completion):
     * {@code /vportal extras NAME [dest add|remove PORTAL | mode random|rotate | cmd add console|player LINE | cmd remove N | cmd clear]}.
     */
    void extrasCommand(org.bukkit.command.CommandSender sender, String name, String change) {
        Portal portal = name == null ? null : runtime.portals.get(name.toLowerCase(Locale.ROOT));
        if (portal == null || runtime.extras == null) { runtime.lang.send(sender, "extras.cli-usage"); return; }
        PortalExtras.Extra e = runtime.extras.of(portal.id());
        if (change == null || change.isBlank()) {
            sender.sendMessage(portal.id() + " -> " + Objects.toString(portal.target(), "-") + " + " + e.destinations() + " (" + e.mode().name().toLowerCase(Locale.ROOT) + ")");
            for (int i = 0; i < e.commands().size(); i++) sender.sendMessage((i + 1) + ". " + e.commands().get(i).stored());
            return;
        }
        String[] w = change.strip().split("\\s+", 3);
        List<String> destinations = new ArrayList<>(e.destinations());
        List<PortalExtras.Command> commands = new ArrayList<>(e.commands());
        PortalExtras.Mode mode = e.mode();
        try {
            switch (w[0].toLowerCase(Locale.ROOT)) {
                case "dest" -> {
                    String id = w.length > 2 ? w[2].toLowerCase(Locale.ROOT) : "";
                    if (w.length < 3 || !runtime.portals.containsKey(id) || id.equals(portal.id())) throw new IllegalArgumentException();
                    if (w[1].equalsIgnoreCase("add") && !destinations.contains(id) && destinations.size() < PortalExtras.MAX_DESTINATIONS) destinations.add(id);
                    else if (w[1].equalsIgnoreCase("remove")) destinations.remove(id);
                    else throw new IllegalArgumentException();
                }
                case "mode" -> mode = w.length > 1 && w[1].equalsIgnoreCase("rotate") ? PortalExtras.Mode.ROTATE : PortalExtras.Mode.RANDOM;
                case "cmd" -> {
                    if (w.length >= 2 && w[1].equalsIgnoreCase("clear")) commands.clear();
                    else if (w.length == 3 && w[1].equalsIgnoreCase("remove")) commands.remove(Integer.parseInt(w[2].strip()) - 1);
                    else if (w.length == 3 && w[1].equalsIgnoreCase("add") && commands.size() < PortalExtras.MAX_COMMANDS) {
                        String[] kind = w[2].split("\\s+", 2);
                        if (kind.length < 2 || !(kind[0].equalsIgnoreCase("console") || kind[0].equalsIgnoreCase("player"))) throw new IllegalArgumentException();
                        commands.add(new PortalExtras.Command(kind[0].equalsIgnoreCase("console"), kind[1]));
                    } else throw new IllegalArgumentException();
                }
                default -> throw new IllegalArgumentException();
            }
            runtime.extras.set(portal.id(), new PortalExtras.Extra(destinations, mode, commands));
            runtime.lang.send(sender, "extras.cli-done", "name", portal.id());
        } catch (IllegalArgumentException | IndexOutOfBoundsException wrong) {
            runtime.lang.send(sender, "extras.cli-usage");
        } catch (java.io.IOException failure) {
            runtime.say(sender, "failed");
            runtime.getLogger().warning("Cannot save portal-extras.yml: " + failure);
        }
    }

    /**
     * The switch a /vportal action needs that is off now, or null (1.24.0). Every action of manual portals needs
     * manual-portals.enabled; pause and resume also need maintenance.enabled. The menu has its own check.
     */
    String switchOf(String action) {
        if (Set.of("list", "nearby", "info", "create", "link", "unlink", "delete", "access", "warmup", "trust", "untrust", "rename", "pause", "resume", "door").contains(action) && !PortalSwitches.manual(runtime.getConfig()))
            return PortalSwitches.MANUAL;
        if ((action.equals("pause") || action.equals("resume")) && !PortalSwitches.maintenance(runtime.getConfig())) return PortalSwitches.MAINTENANCE;
        if (action.equals("door") && !PortalSwitches.doors(runtime.getConfig())) return PortalSwitches.DOORS;
        return null;
    }
    /** Placeholder values {0}..{7} of the "info" text. Internal, not API. */
    public static Object[] info(Portal p, String worldName, String ownerName) {
        Point3 o = p.frame().origin();
        return new Object[]{p.id(), worldName, (int)Math.floor(o.x()) + " " + (int)Math.floor(o.y()) + " " + (int)Math.floor(o.z()),
                Math.round(p.frame().halfWidth() * 2) + "x" + Math.round(p.frame().height()), p.publicAccess() ? "public" : "private",
                p.warmupTicks(), Objects.toString(p.target(), "-"), ownerName == null ? p.owner().toString() : ownerName};
    }
    /** Whole number argument with a readable error instead of the raw Java parser message. */
    static int number(String text, String name) {
        try {
            return Integer.parseInt(text.strip());
        } catch (NumberFormatException invalid) {
            throw new PortalInputException("whole-number", name + " must be a whole number, got \"" + text + "\"", text);
        }
    }
    /** Old tab completion for English ids (e.g. {@code "link", "a", ""}); feeds the argument suggestions of the Core tree. */
    List<String> complete(Player player, String... args) {
        List<String> editableIds = runtime.portals.values().stream()
                .filter(p -> runtime.canEdit(player, p))
                .map(Portal::id).sorted().toList();
        List<String> visibleIds = runtime.portals.values().stream().filter(p -> runtime.allowed(player, p)).map(Portal::id).sorted().toList();
        List<String> playerNames = List.of();
        if (args.length == 3 && runtime.trust.enabled()) {
            Portal portal = runtime.portals.get(args[1].toLowerCase(Locale.ROOT));
            if (args[0].equalsIgnoreCase("trust")) playerNames = runtime.getServer().getOnlinePlayers().stream()
                    .filter(p -> portal == null || !(portal.owner().equals(p.getUniqueId()) || portal.trusted().contains(p.getUniqueId())))
                    .map(Player::getName).sorted().toList();
            else if (args[0].equalsIgnoreCase("untrust") && portal != null && editableIds.contains(portal.id()))
                playerNames = portal.trusted().stream().map(runtime::playerName).sorted().toList();
        }
        return PortalCommands.suggestions(args, editableIds, visibleIds, playerNames);
    }
    /** What tab completion lists now; a reload that changes it sends the players their command lists again. */
    List<Boolean> listing() {
        return PortalCommands.SWITCHED.stream().map(this::offNow).toList();
    }
    /** Whether a subcommand's feature is switched off NOW (read from the current config). */
    boolean offNow(String sub) {
        var c = runtime.getConfig();
        if (switchOf(sub) != null) return true;
        return switch (sub) {
            case "menu" -> !PortalSwitches.menu(runtime.getConfig());
            case "trip" -> !PortalSwitches.on(c, PortalSwitches.TRIPS) || !PortalSwitches.manual(runtime.getConfig());
            case "home", "sethome", "delhome", "homes" -> !c.getBoolean("travel-gates.enabled", true) || !PortalSwitches.on(c, PortalSwitches.HOMES);
            case "warp", "setwarp", "delwarp", "warps" -> !c.getBoolean("travel-gates.enabled", true) || !PortalSwitches.on(c, PortalSwitches.WARPS);
            case "energy" -> !c.getBoolean("travel-gates.enabled", true) || !c.getBoolean("travel-gates.energy.enabled", false);
            case "upgrades" -> !PortalSwitches.on(c, PortalSwitches.UPGRADES) || !(c.getBoolean("travel-gates.enabled", true) || PortalSwitches.spawn(c));
            case "import" -> !PortalSwitches.on(c, PortalSwitches.IMPORT);
            case "spawn", "setspawn" -> !PortalSwitches.spawn(c);
            case "rtp" -> !PortalSwitches.on(c, PortalSwitches.RANDOM);
            default -> false;
        };
    }
    /** {@code /vportal menu defaulthome NAME | effects particles|sound on|off | worlds}: a player preference, answered in the player's language. */
    void preference(Player player, String input) {
        String[] parts = input.strip().split("\\s+");
        if (!player.hasPermission("vystormportals.use")) { runtime.say(player,"denied"); return; }
        if (parts.length == 1 && parts[0].equals("worlds")) {
            if (runtime.menu == null || !player.hasPermission("vystormportals.admin")) { runtime.say(player,"denied"); return; }
            runtime.menu.worlds(player,null);
        } else if (parts.length == 2 && parts[0].equals("defaulthome")) {
            if (runtime.gates == null || !player.hasPermission("vystormportals.home")) { runtime.say(player,"denied"); return; }
            String name = parts[1].toLowerCase(Locale.ROOT);
            if (!runtime.gates.points().homes(player.getUniqueId()).containsKey(name)) { runtime.say(player,"gate.unknown-home",name); return; }
            for (String tag : Set.copyOf(player.getScoreboardTags())) if (tag.startsWith("vportal.home.")) player.removeScoreboardTag(tag);
            player.addScoreboardTag("vportal.home." + name);
            runtime.say(player, "gate.default-home", name);
        } else if (parts.length == 3 && parts[0].equals("effects") && Set.of("particles","sound").contains(parts[1])
                && Set.of("on","off").contains(parts[2])) {
            String tag = "vportal.mute." + parts[1];
            if (parts[2].equals("on")) player.removeScoreboardTag(tag); else player.addScoreboardTag(tag);
            runtime.say(player, "effects-" + parts[1] + "-" + parts[2]);
        } else runtime.say(player,"usage");
    }

    /**
     * {@code /vportal import huskhomes} (1.22.0, players with vystormportals.admin and the console): copies HuskHomes
     * homes and warps into travel.yml. Existing homes and warps are kept. The database is read off the server thread.
     */
    /** Work for a command sender from an async task: next tick on the player's thread, else on the global thread. */
    private void toSender(CommandSender sender, Runnable work) {
        if (sender instanceof org.bukkit.entity.Entity entity) runtime.regions().nextFor(entity, work);
        else runtime.regions().next(work);
    }

    void importHuskHomes(CommandSender sender) {
        if (!PortalSwitches.on(runtime.getConfig(), PortalSwitches.IMPORT)) {
            runtime.say(sender, PortalSwitches.OFF);
            return;
        }
        if (runtime.gates == null) {
            runtime.say(sender, "gate.disabled");
            return;
        }
        java.nio.file.Path husk = runtime.getDataFolder().toPath().resolveSibling("HuskHomes");
        runtime.say(sender, "gate.import-started");
        runtime.tasks.async(() -> {
            List<HuskHomesImport.Row> rows;
            try {
                rows = HuskHomesImport.read(husk);
            } catch (Exception failure) {
                runtime.getLogger().warning("HuskHomes import failed: " + failure);
                String reason = String.valueOf(failure.getMessage());
                toSender(sender, () -> runtime.say(sender, "gate.import-failed", reason));
                return;
            }
            toSender(sender, () -> {
                if (runtime.gates == null) return;
                try {
                    List<String> report = new ArrayList<>();
                    var done = HuskHomesImport.apply(rows, runtime.gates.points(), (uuid, name) -> {
                        World world = null;
                        try {
                            if (uuid != null) world = Bukkit.getWorld(UUID.fromString(uuid));
                        } catch (IllegalArgumentException noUuid) { }
                        if (world == null && name != null) world = Bukkit.getWorld(name);
                        return world == null ? null : world.getUID();
                    }, report::add);
                    runtime.core.data().files().write(runtime.getDataFolder().toPath().resolve("huskhomes-import.txt"), String.join("\n",report).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    runtime.say(sender, "gate.import-done", done.homes(), done.warps(), done.existing(), done.noWorld());
                    runtime.getLogger().info("HuskHomes import: " + done + ". Details in huskhomes-import.txt");
                } catch (java.io.IOException failure) {
                    runtime.say(sender, "failed");
                    runtime.getLogger().warning("Cannot save travel.yml: " + failure.getMessage());
                }
            });
        });
    }
    /**
     * Runs a travel gate action; each action checks its own switch first and then names {@code travel-gates.enabled}
     * when only that one is off (1.24.1).
     */
    void gates(java.util.function.Consumer<TravelGates> action, Player player) {
        if (runtime.gates == null) runtime.say(player, PortalSwitches.OFF);
        else action.accept(runtime.gates);
    }
    /**
     * The other plugin that names the root command {@code label} (or an alias of it) in its plugin.yml, or null. The
     * descriptions are read, not the command map: a plugin that enables after Portals has not registered its commands
     * yet, but its plugin.yml is known from load on (review fix).
     */
    String foreignOwner(String label) {
        for (org.bukkit.plugin.Plugin other : runtime.getServer().getPluginManager().getPlugins()) {
            if (other == runtime.owner) continue;
            Map<String, Map<String, Object>> commands = other.getDescription().getCommands();
            if (commands == null) continue;
            for (var entry : commands.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(label)) return other.getName();
                Object aliases = entry.getValue() == null ? null : entry.getValue().get("aliases");
                if (aliases instanceof String alias && alias.equalsIgnoreCase(label)) return other.getName();
                if (aliases instanceof List<?> list && list.stream().anyMatch(a -> label.equalsIgnoreCase(String.valueOf(a)))) return other.getName();
            }
        }
        return null;
    }
    /** {@code /spawn} and {@code /vportal spawn} (1.28.0). */
    void rtpCommand(Player player, String className) {
        if (runtime.gates == null) runtime.say(player, PortalSwitches.OFF);
        else runtime.gates.rtp(player, className);
    }
    List<String> rtpClasses(Player player) {
        if (runtime.gates == null || player == null || runtime.gates.rtpRefusal(player) != null) return List.of();
        return runtime.gates.rtpClasses(player);
    }
    void spawnCommand(Player player) {
        if (runtime.gates == null) runtime.say(player, PortalSwitches.OFF);
        else runtime.gates.spawn(player);
    }
    void setSpawnCommand(Player player) { setSpawnCommand(player, null, null); }
    /** {@code /setspawn [first [clear]]} (1.28.0): the spawn, or the first-join spawn, or clear the first-join spawn. */
    void setSpawnCommand(Player player, String point, String action) {
        if (runtime.gates == null) { runtime.say(player, PortalSwitches.OFF); return; }
        boolean first = point != null && point.equalsIgnoreCase("first");
        if (point != null && !first || action != null && !(first && action.equalsIgnoreCase("clear"))) { runtime.say(player, "gate.setspawn-usage"); return; }
        TravelGates.Msg msg = !first ? runtime.gates.setSpawnMsg(player) : action == null ? runtime.gates.setSpawnMsg(player, SpawnPoints.Kind.FIRST) : runtime.gates.clearFirstSpawnMsg(player);
        runtime.say(player, msg.key(), msg.args());
    }
}
