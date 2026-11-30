package at.esoren.vystormportals;

import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * The homes and warps menu (1.27.0): plain {@code /homes} and {@code /warps}, a button in the portal menu and Core's
 * main menu ({@code /vmenu}) open it. It lists the player's homes and the warps they may use: a click opens the travel
 * gate as {@code /home NAME} and {@code /warp NAME} do, "Set home here" asks for a name, and each entry can be deleted
 * after a confirmation. Players with {@code vystormportals.warp.manage} also set and delete warps. Every action runs
 * the same code as the command, with its permission, switch, limit, cooldown and energy checks and its messages.
 * As a Vystorm Screen or client-mod panel it is {@link #build}; everybody else gets {@link TravelChest}. Server thread.
 */
final class TravelMenu {
    static final String NAME = "travel";

    /** A home or warp as the menu lists it: may the player open a gate to it, may they delete it. */
    record Entry(String name, boolean travel, boolean delete) {}

    /**
     * A gate upgrade as the menu offers it (1.29.0): what the player has now, what the next level gives ({@code next}
     * null = highest level) and what it costs in experience levels.
     */
    record Offer(GateUpgrades.Track track, String now, String next, int cost, int level, int max) {}

    /** Everything the menu shows; {@code homesOn}/{@code warpsOn}: the part is switched on and the player may use it. */
    record View(boolean homesOn, List<Entry> homes, int maxHomes, boolean warpsOn, boolean manage, List<Entry> warps, boolean portals, boolean spawnOn, boolean setSpawn, boolean firstSet,
            List<Offer> upgrades, int xpLevels) {
        View(boolean homesOn, List<Entry> homes, int maxHomes, boolean warpsOn, boolean manage, List<Entry> warps, boolean portals, boolean spawnOn, boolean setSpawn, boolean firstSet) {
            this(homesOn, homes, maxHomes, warpsOn, manage, warps, portals, spawnOn, setSpawn, firstSet, List.of(), 0);
        }
        View(boolean homesOn, List<Entry> homes, int maxHomes, boolean warpsOn, boolean manage, List<Entry> warps, boolean portals, boolean spawnOn, boolean setSpawn) {
            this(homesOn, homes, maxHomes, warpsOn, manage, warps, portals, spawnOn, setSpawn, false);
        }
        View(boolean homesOn, List<Entry> homes, int maxHomes, boolean warpsOn, boolean manage, List<Entry> warps, boolean portals) {
            this(homesOn, homes, maxHomes, warpsOn, manage, warps, portals, false, false, false);
        }
    }

    /** The upgrades this player can see: every track with its level; empty when upgrades are off or not allowed. */
    static List<Offer> offers(TravelGates gates, Player player) {
        if (gates == null || gates.upgradeRefusal(player) != null) return List.of();
        GateUpgrades.Rules rules = gates.upgrades().rules();
        List<Offer> out = new ArrayList<>();
        for (GateUpgrades.Track track : GateUpgrades.Track.values()) {
            int level = gates.upgrades().level(player.getUniqueId(), track), max = rules.maxLevel(track);
            if (max == 0) continue;   // a track with one value has nothing to buy
            boolean top = level >= max;
            out.add(new Offer(track, rules.value(track, level), top ? null : rules.value(track, level + 1), top ? 0 : rules.cost(track, level + 1), level, max));
        }
        return out;
    }

    /** What the buttons do; an interface so tests can render without a plugin. */
    interface Actions {
        Result travel(PanelAction a, TravelGates.Kind kind, String name);
        Result set(PanelAction a, TravelGates.Kind kind, String name);
        Result delete(PanelAction a, TravelGates.Kind kind, String name);
        /** 1.28.0: the Spawn button (a gate like /spawn) and "Set spawn here". */
        default Result spawn(PanelAction a) { return Result.ok(); }
        default Result setSpawn(PanelAction a) { return Result.ok(); }
        /** 1.28.0: the first-join spawn: set here, clear. */
        default Result setFirstSpawn(PanelAction a) { return Result.ok(); }
        default Result clearFirstSpawn(PanelAction a) { return Result.ok(); }
        /** 1.29.0: buys the next level of a gate upgrade. */
        default Result upgrade(PanelAction a, GateUpgrades.Track track) { return Result.ok(); }
    }

    private final PortalsPlugin plugin;
    private final Lang lang;

    TravelMenu(PortalsPlugin plugin, Lang lang) { this.plugin = plugin; this.lang = lang; }

    PortalsPlugin plugin() { return plugin; }
    Lang lang() { return lang; }

    // ------------------------------------------------------------------ who may open it

    /** menu.enabled, travel gates on, and homes or warps switched on with their permission. */
    boolean access(Player player) {
        TravelGates gates = plugin.travelGates();
        return plugin.isEnabled() && player.isOnline() && plugin.getConfig().getBoolean("menu.enabled", true)
                && gates != null && (gates.enabled() && (homes(player) || warps(player)) || spawn(player));
    }
    boolean homes(Player player) { return PortalSwitches.on(plugin.getConfig(), PortalSwitches.HOMES) && player.hasPermission("vystormportals.home"); }
    boolean warps(Player player) { return PortalSwitches.on(plugin.getConfig(), PortalSwitches.WARPS) && player.hasPermission("vystormportals.warp"); }
    /** 1.28.0: spawn.enabled and vystormportals.spawn; travel-gates.enabled is not needed. */
    boolean spawn(Player player) { return PortalSwitches.spawn(plugin.getConfig()) && player.hasPermission("vystormportals.spawn"); }
    boolean manage(Player player) { return warps(player) && player.hasPermission("vystormportals.warp.manage"); }

    // ------------------------------------------------------------------ what it shows

    View view(Player player) {
        TravelGates gates = plugin.travelGates();
        boolean gatesOn = gates != null && gates.enabled();
        boolean homesOn = gatesOn && homes(player), warpsOn = gatesOn && warps(player), manage = gatesOn && manage(player);
        List<Entry> homes = new ArrayList<>(), warps = new ArrayList<>();
        if (homesOn) for (String name : gates.points().homes(player.getUniqueId()).keySet()) homes.add(new Entry(name, true, true));
        if (warpsOn) for (String name : gates.points().warps().keySet()) {
            boolean travel = gates.mayUseWarp(player, name);
            if (travel || manage) warps.add(new Entry(name, travel, manage));
        }
        boolean portals = PortalSwitches.menu(plugin.getConfig()) && player.hasPermission("vystormportals.menu") && player.hasPermission("vystormportals.use");
        boolean spawnOn = gates != null && spawn(player);
        boolean setSpawn = spawnOn && player.hasPermission("vystormportals.spawn.set");
        return new View(homesOn, homes, homesOn ? gates.maxHomes(player) : 0, warpsOn, manage, warps, portals, spawnOn, setSpawn, setSpawn && gates.firstSpawnSet(player.getWorld()),
                offers(gates, player), player.getLevel());
    }

    /** The panel from a view; static and free of server calls so tests render it with Core's PanelTesting. */
    static Panel build(View v, PortalPanel.Text t, Actions actions) {
        Panel panel = Panel.page(t.get("travel.title")).icon(Ui.item(Material.RED_BED)).size(Panel.Size.MEDIUM);
        if (v.spawnOn()) {
            Ui.Section spawn = Ui.section(t.get("travel.spawn-section")).list().id("spawn");
            spawn.child(Ui.button("spawn").label(t.get("travel.spawn")).icon(Ui.item(Material.COMPASS))
                    .tooltip(t.get("travel.spawn-hint")).onClick(actions::spawn));
            if (v.setSpawn()) spawn.child(Ui.button("set-spawn").label(t.get("travel.set-spawn")).icon(Ui.item(Material.RESPAWN_ANCHOR))
                    .confirm(t.get("travel.set-spawn-title"), t.get("travel.set-spawn-text")).onClick(actions::setSpawn));
            if (v.setSpawn()) spawn.child(Ui.button("set-first").label(t.get("travel.set-first")).icon(Ui.item(Material.OAK_SAPLING)).tooltip(t.get("travel.set-first-hint"))
                    .confirm(t.get("travel.set-first-title"), t.get("travel.set-first-text")).onClick(actions::setFirstSpawn));
            if (v.firstSet()) spawn.child(Ui.button("clear-first").label(t.get("travel.clear-first")).icon(Ui.item(Material.BARRIER)).danger()
                    .confirm(t.get("travel.clear-first-title"), t.get("travel.clear-first-text")).onClick(actions::clearFirstSpawn));
            panel.child(spawn);
        }
        if (v.homesOn()) {
            Ui.Section homes = Ui.section(t.get("travel.homes", "count", v.homes().size(), "max", v.maxHomes())).list().id("homes");
            homes.child(Ui.input("set-home", t.get("travel.set-home")).placeholder(t.get("travel.name-hint")).maxLength(32)
                    .tooltip(t.get("travel.set-home-hint")).onChange((a, name) -> actions.set(a, TravelGates.Kind.HOME, name)));
            if (v.homes().isEmpty()) homes.child(Ui.text(t.get("travel.no-homes")).style(Ui.TextStyle.MUTED));
            for (Entry e : v.homes()) entry(homes, t, actions, TravelGates.Kind.HOME, e);
            panel.child(homes);
        }
        if (v.warpsOn()) {
            Ui.Section warps = Ui.section(t.get("travel.warps", "count", v.warps().size())).list().id("warps");
            if (v.manage()) warps.child(Ui.input("set-warp", t.get("travel.set-warp")).placeholder(t.get("travel.name-hint")).maxLength(32)
                    .tooltip(t.get("travel.set-warp-hint")).onChange((a, name) -> actions.set(a, TravelGates.Kind.WARP, name)));
            if (v.warps().isEmpty()) warps.child(Ui.text(t.get("travel.no-warps")).style(Ui.TextStyle.MUTED));
            for (Entry e : v.warps()) entry(warps, t, actions, TravelGates.Kind.WARP, e);
            panel.child(warps);
        }
        if (!v.upgrades().isEmpty()) {
            Ui.Section upgrades = Ui.section(t.get("travel.upgrades", "levels", v.xpLevels())).list().id("upgrades");
            for (Offer o : v.upgrades()) {
                String key = "travel.upgrade-" + o.track().key;
                if (o.next() == null) upgrades.child(Ui.text(t.get(key + "-max", "now", o.now())).style(Ui.TextStyle.MUTED));
                else upgrades.child(Ui.button("upgrade/" + o.track().key).label(t.get(key, "now", o.now(), "next", o.next(), "cost", o.cost()))
                        .icon(Ui.item(icon(o.track()))).tooltip(t.get(key + "-hint"))
                        .confirm(t.get("travel.upgrade-title"), t.get("travel.upgrade-text", "cost", o.cost()))
                        .onClick(a -> actions.upgrade(a, o.track())));
            }
            panel.child(upgrades);
        }
        if (v.portals()) panel.footer(Ui.button("portals").label(t.get("travel.portals")).icon(Ui.item(Material.ENDER_EYE)).navigate(PortalPanel.NAME, ""));
        return panel.footer(Ui.button("close").label(t.get("travel.close")).ghost().onClick(a -> { a.closeAndThen(p -> {}); return Result.ok(); }));
    }

    static Material icon(GateUpgrades.Track track) {
        return switch (track) { case SIZE -> Material.CRYING_OBSIDIAN; case BUILD -> Material.CLOCK; case OPEN -> Material.SOUL_LANTERN; };
    }

    private static void entry(Ui.Section section, PortalPanel.Text t, Actions actions, TravelGates.Kind kind, Entry e) {
        String part = kind == TravelGates.Kind.HOME ? "home" : "warp";
        if (e.travel()) section.child(Ui.button(id(part, e.name())).label(e.name())
                .icon(Ui.item(kind == TravelGates.Kind.HOME ? Material.RED_BED : Material.LODESTONE))
                .tooltip(t.get("travel." + part + "-hint")).onClick(a -> actions.travel(a, kind, e.name())));
        if (e.delete()) section.child(Ui.button(id(part + "-delete", e.name())).label(t.get("travel.delete", "name", e.name()))
                .icon(Ui.item(Material.BARRIER)).danger()
                .confirm(t.get("travel.delete-" + part + "-title"), t.get("travel.delete-" + part + "-text", "name", e.name()))
                .onClick(a -> actions.delete(a, kind, e.name())));
    }

    /** Element id from what it means; names outside the id rule (hand-edited travel.yml) get a stable hash. */
    static String id(String part, String name) {
        return part + "/" + (TravelPoints.validName(name) ? name : "x" + Integer.toHexString(name.hashCode()));
    }

    // ------------------------------------------------------------------ actions, shared by screen and chest

    /** The screen's handlers: the same command code; a gate opens after the screen closed (it forms where the player looks). */
    Actions actions() {
        return new Actions() {
            @Override public Result travel(PanelAction a, TravelGates.Kind kind, String name) {
                a.closeAndThen(p -> TravelMenu.this.travel(p, kind, name));
                return Result.ok();
            }
            @Override public Result set(PanelAction a, TravelGates.Kind kind, String name) {
                if (name == null || name.isBlank()) return Result.ok();
                return result(a, TravelMenu.this.set(a.player(), kind, name.strip()));
            }
            @Override public Result delete(PanelAction a, TravelGates.Kind kind, String name) { return result(a, TravelMenu.this.delete(a.player(), kind, name)); }
            @Override public Result spawn(PanelAction a) {
                a.closeAndThen(plugin::spawnCommand);
                return Result.ok();
            }
            @Override public Result setSpawn(PanelAction a) {
                TravelGates gates = plugin.travelGates();
                return result(a, gates == null ? new TravelGates.Msg(false, PortalSwitches.OFF) : gates.setSpawnMsg(a.player()));
            }
            @Override public Result setFirstSpawn(PanelAction a) {
                TravelGates gates = plugin.travelGates();
                return result(a, gates == null ? new TravelGates.Msg(false, PortalSwitches.OFF) : gates.setSpawnMsg(a.player(), SpawnPoints.Kind.FIRST));
            }
            @Override public Result upgrade(PanelAction a, GateUpgrades.Track track) {
                TravelGates gates = plugin.travelGates();
                return result(a, gates == null ? new TravelGates.Msg(false, PortalSwitches.OFF) : gates.upgradeMsg(a.player(), track));
            }
            @Override public Result clearFirstSpawn(PanelAction a) {
                TravelGates gates = plugin.travelGates();
                return result(a, gates == null ? new TravelGates.Msg(false, PortalSwitches.OFF) : gates.clearFirstSpawnMsg(a.player()));
            }
        };
    }

    /** Opens the gate exactly like {@code /home NAME} or {@code /warp NAME}. */
    void travel(Player player, TravelGates.Kind kind, String name) {
        plugin.gates(g -> { if (kind == TravelGates.Kind.HOME) g.home(player, name); else g.warp(player, name); }, player);
    }

    TravelGates.Msg set(Player player, TravelGates.Kind kind, String name) {
        TravelGates gates = plugin.travelGates();
        if (gates == null) return new TravelGates.Msg(false, PortalSwitches.OFF);
        String key = name.toLowerCase(Locale.ROOT).replace(' ', '-');
        return kind == TravelGates.Kind.HOME ? gates.setHomeMsg(player, key) : gates.setWarpMsg(player, key);
    }

    TravelGates.Msg delete(Player player, TravelGates.Kind kind, String name) {
        TravelGates gates = plugin.travelGates();
        if (gates == null) return new TravelGates.Msg(false, PortalSwitches.OFF);
        return kind == TravelGates.Kind.HOME ? gates.deleteHomeMsg(player, name) : gates.deleteWarpMsg(player, name);
    }

    private Result result(PanelAction a, TravelGates.Msg msg) {
        a.refresh();
        String text = plugin.sayText(a.player(), msg.key(), msg.args());
        return msg.ok() ? Result.ok(text) : Result.error(text);
    }

    /** "Set home/warp here" from the chest: a Core text prompt, then this menu again. */
    void prompt(Player player, TravelGates.Kind kind) {
        String part = kind == TravelGates.Kind.HOME ? "home" : "warp";
        try {
            player.closeInventory();
            plugin.core().dialogs().prompt(plugin, player, lang.ref("travel.prompt-" + part + "-title"), lang.ref("travel.prompt-" + part), "",
                    text -> {
                        if (!text.isBlank()) {
                            TravelGates.Msg msg = set(player, kind, text.strip());
                            plugin.say(player, msg.key(), msg.args());
                        }
                        if (player.isOnline()) plugin.openTravel(player);
                    },
                    () -> { if (player.isOnline()) plugin.openTravel(player); }, Player::isOnline);
        } catch (RuntimeException | LinkageError noDialog) {
            // a Core or server without text prompts: name the command instead
            plugin.getLogger().fine("Text prompt not available: " + noDialog);
            String command = (plugin.getConfig().getBoolean("travel-gates.short-commands", true) ? "/set" : "/vportal set") + part + " NAME";
            lang.send(player, "travel.prompt-failed", "command", command);
        }
    }
}
