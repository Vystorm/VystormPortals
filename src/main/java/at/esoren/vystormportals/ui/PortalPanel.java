package at.esoren.vystormportals.ui;

import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.portal.PortalCommandActions;
import at.esoren.vystormportals.portal.storage.PortalHours;
import at.esoren.vystormportals.portal.storage.PortalStyles;

import Vystorm.vystorm_core.panel.*;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Pure panel rendering. Services and per-player navigation live in PortalPanels. */
final class PortalPanel {
    static final String NAME = "portals";
    static final int PAGE_SIZE = 9;

    @FunctionalInterface interface Text { String get(String key, Object... args); }
    interface Actions {
        default String zone() { return java.time.ZoneId.systemDefault().toString(); }
        default boolean visible(String feature) { return true; }
        Result choose(Player player, String scope, String value);
        Result change(Player player, String portal, String setting, Object value);
        void leave(Player player, String portal, String action);
    }
    record Row(Portal portal, String world, String owner, boolean editable,
               PortalStyles.Style style, PortalHours.Schedule hours) {}
    /** {@code travel} (1.27.0): the player may open the homes and warps menu. */
    record Overview(List<Row> rows, Row selected, int page, int pages, boolean create,
                    List<Row> targets, String target, int targetPage, int targetPages, boolean travel, boolean doors) {
        Overview(List<Row> rows, Row selected, int page, int pages, boolean create, List<Row> targets, String target, int targetPage, int targetPages, boolean travel) {
            this(rows, selected, page, pages, create, targets, target, targetPage, targetPages, travel, false);
        }
        Overview(List<Row> rows, Row selected, int page, int pages, boolean create, List<Row> targets, String target, int targetPage, int targetPages) {
            this(rows, selected, page, pages, create, targets, target, targetPage, targetPages, false);
        }
    }

    static int pages(int count) { return Math.max(1, (count + PAGE_SIZE - 1) / PAGE_SIZE); }
    static int page(int wanted, int count) { return Math.clamp(wanted, 0, pages(count) - 1); }
    static <T> List<T> slice(List<T> rows, int page) {
        int start = page(page, rows.size()) * PAGE_SIZE;
        return rows.subList(start, Math.min(rows.size(), start + PAGE_SIZE));
    }

    static Panel panel(Text t, Overview o, Actions actions) {
        Ui.ListView list = Ui.list("portals").empty(t.get("menu.empty"))
                .items(o.rows(), r -> Ui.listItem(r.portal().id(), r.portal().id())
                        .icon(Ui.item(icon(r.portal())))
                        .subtitle(r.world()).right(t.get(r.portal().paused() ? "menu.paused" : "menu.open")))
                .selected(o.selected() == null ? null : o.selected().portal().id())
                .onSelect((a, id) -> refresh(a, actions.choose(a.player(), "portal", id))).grow(2);
        Ui.Box detail = Ui.col().grow(3);
        if (o.selected() != null) detail.child(detail(t, o, actions));
        else detail.child(Ui.text(t.get("menu.empty")));
        // 1.34.0: the page counter only when there is a second page (the title said "Portals" twice before)
        Panel panel = Panel.page(t.get("menu.entry")).icon(Ui.item(Material.ENDER_EYE)).size(Panel.Size.LARGE);
        if (o.pages() > 1) panel.subtitle(t.get("panel.page", "page", o.page() + 1, "pages", o.pages()));
        Ui.Box browser = Ui.col().gap(6).grow(2).child(list);
        // 1.34.0: "Nearby" (was only /vportal nearby), trips, then the way back to /vmenu as the quiet button
        browser.child(Ui.button("nearby").label(t.get("panel.nearby")).icon(Ui.item(Material.COMPASS)).tooltip(t.get("panel.nearby-desc"))
                .onClick(a -> { a.closeAndThen(p -> actions.leave(p, "", "nearby")); return Result.ok(); }));
        if (actions.visible("trips")) browser.child(Ui.button("open-trips").label(t.get("qol.trips")).icon(Ui.item(Material.MINECART))
                .onClick(a -> { a.closeAndThen(p -> actions.leave(p, "", "trips")); return Result.ok(); }));
        browser.child(Ui.button("open-hub").label(t.get("qol.hub")).ghost()
                .onClick(a -> { a.closeAndThen(p -> actions.leave(p, "", "hub")); return Result.ok(); }));
        panel.child(Ui.row().gap(8).children(browser, detail));
        // 1.34.0: most used first: create, door, homes and warps; page arrows after them
        if (o.create()) panel.footer(Ui.button("create").label(t.get("panel.create")).icon(Ui.item(Material.NETHER_STAR)).primary()
                .tooltip(t.get("panel.create-desc"))
                .onClick(a -> { a.closeAndThen(p -> actions.leave(p, "", "create")); return Result.ok(); }));
        // 1.28.0: look at a door and press this; the next door marked within ten minutes is linked with it
        if (o.doors()) panel.footer(Ui.button("door").label(t.get("menu.door")).icon(Ui.item(Material.OAK_DOOR)).tooltip(t.get("menu.door-hint"))
                .onClick(a -> { a.closeAndThen(p -> actions.leave(p, "", "door")); return Result.ok(); }));
        if (o.travel()) panel.footer(Ui.button("travel").label(t.get("travel.entry")).icon(Ui.item(Material.RED_BED)).navigate(TravelMenu.NAME, ""));
        if (o.page() > 0) panel.footer(pageButton(t, actions, "previous", "page", o.page() - 1));
        if (o.page() + 1 < o.pages()) panel.footer(pageButton(t, actions, "next", "page", o.page() + 1));
        return panel.footer(Ui.button("close").label(t.get("menu.close")).ghost()
                .onClick(a -> { a.closeAndThen(p -> {}); return Result.ok(); }));
    }

    private static Ui.Tabs detail(Text t, Overview o, Actions actions) {
        Row r = o.selected(); Portal p = r.portal(); String id = p.id();
        Object[] info = PortalCommandActions.info(p, r.world(), r.owner());
        Ui.Box summary = Ui.col().gap(6).children(Ui.heading(id),
                Ui.badge(t.get(p.paused() ? "menu.paused" : "menu.open")),
                Ui.kv().id("details")
                        .row(t.get("panel.world"), r.world())
                        .row(t.get("panel.position"), info[2])
                        .row(t.get("panel.size"), info[3])
                        .row(t.get("panel.owner"), r.owner())
                        .row(t.get("menu.link"), info[6])
                        .row(t.get("panel.access"), t.get(p.publicAccess() ? "menu.public" : "menu.private")),
                Ui.button("locate").label(t.get("menu.locate")).icon(Ui.item(Material.COMPASS))
                        .onClick(a -> { a.closeAndThen(v -> actions.leave(v, id, "locate")); return Result.ok(); }));
        Ui.Tabs tabs = Ui.tabs("portal-tabs").tab("details", t.get("panel.details"), summary);
        if (!r.editable()) return tabs;
        // 1.25.0: the settings of a portal are a list on Vystorm Screens (Core 0.66.0): name left, value right.
        Ui.Section settings = Ui.section(t.get("panel.setting.title")).list().id("settings")
                .child(Ui.toggle("public", t.get("panel.setting.public")).description(t.get("panel.setting.public-desc")).value(p.publicAccess())
                        .onChange((a, value) -> refresh(a, actions.change(a.player(), id, "access", value))));
        if (actions.visible("maintenance")) settings.child(Ui.toggle("paused", t.get("panel.setting.paused")).description(t.get("panel.setting.paused-desc")).value(p.paused())
                .onChange((a, value) -> refresh(a, actions.change(a.player(), id, "paused", value))));
        settings.child(Ui.number("warmup", t.get("panel.setting.warmup")).tooltip(t.get("panel.setting.warmup-desc"))
                .range(0, 200, 10).value(p.warmupTicks()).decimals(0)
                .onChange((a, value) -> refresh(a, actions.change(a.player(), id, "warmup", value))));
        summary.child(settings);

        Ui.Box controls = Ui.col().gap(6).child(Ui.input("rename", t.get("qol.rename")).maxLength(40)
                .onChange((a, name) -> refresh(a, actions.change(a.player(), id, "rename", name))));
        if (actions.visible("trust")) controls.child(Ui.button("trusted").label(t.get("qol.trusted"))
                .onClick(a -> { a.closeAndThen(v -> actions.leave(v, id, "trusted")); return Result.ok(); }));
        if (actions.visible("destinations")) controls.child(Ui.button("destinations").label(t.get("extras.destinations")).icon(Ui.item(Material.RECOVERY_COMPASS))
                .onClick(a -> { a.closeAndThen(v -> actions.leave(v, id, "destinations")); return Result.ok(); }));
        if (actions.visible("commands")) controls.child(Ui.button("commands").label(t.get("extras.commands")).icon(Ui.item(Material.COMMAND_BLOCK))
                .onClick(a -> { a.closeAndThen(v -> actions.leave(v, id, "commands")); return Result.ok(); }));
        controls.child(Ui.button("delete").label(t.get("menu.delete")).icon(Ui.item(Material.LAVA_BUCKET)).danger()
                .onClick(a -> { a.closeAndThen(v -> actions.leave(v, id, "delete")); return Result.ok(); }));
        tabs.tab("edit", t.get("panel.tab-edit"), controls);

        Ui.Box links = Ui.col().gap(6).child(Ui.list("targets").empty(t.get("menu.empty"))
                .items(o.targets(), target -> Ui.listItem(target.portal().id(), target.portal().id()).icon(Ui.item(icon(target.portal())))
                        .subtitle(target.world()))
                .selected(o.target()).onSelect((a, target) -> refresh(a, actions.choose(a.player(), "target", target))));
        Ui.Box navigation = Ui.row().gap(6);
        if (o.targetPage() > 0) navigation.child(pageButton(t, actions, "previous", "target-page", o.targetPage() - 1));
        if (o.targetPage() + 1 < o.targetPages()) navigation.child(pageButton(t, actions, "next", "target-page", o.targetPage() + 1));
        links.children(Ui.text(t.get("menu.link-title", "page", o.targetPage() + 1, "pages", o.targetPages())), navigation);
        if (o.target() != null) links.child(Ui.button("link").label(t.get("menu.link")).icon(Ui.item(Material.LEAD)).primary()
                .onClick(a->{a.closeAndThen(v->actions.leave(v,id,"link/"+o.target()));return Result.ok();}));
        if (p.target() != null) links.child(Ui.button("unlink").label(t.get("menu.unlink")).icon(Ui.item(Material.SHEARS))
                .confirm(t.get("menu.unlink"), t.get("panel.unlink-confirm", "name", id))
                .onClick(a -> refresh(a, actions.change(a.player(), id, "unlink", ""))));
        tabs.tab("links", t.get("menu.link"), links);
        if (r.style() != null) {
            PortalStyles.Style s = r.style();
            tabs.tab("style", t.get("panel.setting.style"), Ui.col().gap(6).children(
                    Ui.section(t.get("panel.setting.style")).list().id("style-settings").children(
                            style(t, actions, id, "particle", s.particle(), PortalStyles.PARTICLES),
                            style(t, actions, id, "sound", s.sound(), PortalStyles.SOUNDS),
                            style(t, actions, id, "arrival", s.arrival(), PortalStyles.ARRIVALS)),
                    Ui.button("preview").label(t.get("style.preview")).icon(Ui.item(Material.SPYGLASS))
                            .onClick(a -> { a.closeAndThen(v -> actions.leave(v, id, "preview")); return Result.ok(); })));
        }
        if(!actions.visible("hours")) return tabs;
        PortalHours.Schedule s = r.hours() == null ? PortalHours.Schedule.DEFAULT : r.hours();
        Ui.Section hours = Ui.section(t.get("hours.menu")).list().id("hours-settings")
                .child(Ui.toggle("always", t.get("hours.always")).description(t.get("panel.setting.always-desc")).value(r.hours() == null)
                .onChange((a, value) -> refresh(a, actions.change(a.player(), id, "always", value))));
        if (r.hours() != null) {
            for (int day = 0; day < 7; day++) {
                int d = day;
                hours.child(Ui.toggle("day-" + day, t.get("panel.setting.day-" + (day + 1))).description(t.get("panel.setting.day-desc"))
                        .value((s.days() & (1 << day)) != 0)
                        .onChange((a, value) -> refresh(a, actions.change(a.player(), id, "day-" + d, value))));
            }
            hours.children(time(t, actions, id, "open", s.open()), time(t, actions, id, "close", s.close()));
        }
        return tabs.tab("hours", t.get("panel.tab-hours"), Ui.col().gap(6).child(hours));
    }

    private static Ui.Input time(Text t, Actions actions, String id, String key, int minute) {
        // 1.34.0: a short name ("Opens"); the list row shows the time as its value, the zone is in the tooltip
        return Ui.input("time-" + key, t.get("panel.hours-" + key))
                .value(PortalHours.clock(minute)).maxLength(5).placeholder("HH:mm").tooltip("HH:mm (" + actions.zone() + ")")
                .onChange((a, value) -> refresh(a, actions.change(a.player(), id, "time-" + key, value)));
    }
    private static Ui.Select style(Text t, Actions actions, String id, String key, String value, List<String> choices) {
        Ui.Select select = Ui.select(key, t.get("panel.setting." + key)).tooltip(t.get("panel.setting." + key + "-desc")).value(value);
        for (String choice : choices) select.option(choice, t.get("style.choice." + choice));
        return select.onChange((a, choice) -> refresh(a, actions.change(a.player(), id, key, choice)));
    }
    static Ui.Button pageButton(Text t, Actions actions, String direction, String scope, int page) {
        return Ui.button(scope + "-" + direction).label(t.get("menu." + direction)).icon(Ui.item(Material.ARROW)).ghost()
                .onClick(a -> refresh(a, actions.choose(a.player(), scope, Integer.toString(page))));
    }
    static Result refresh(PanelAction a, Result result) { if (result.success()) a.refresh(); return result; }
    static Material icon(Portal p) { return p.paused() ? Material.REDSTONE_BLOCK : p.target() == null ? Material.ENDER_PEARL : Material.ENDER_EYE; }
}
