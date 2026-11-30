package at.esoren.vystormportals;

import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;

/**
 * The chest form of the homes and warps menu (1.27.0) for players without a Vystorm Screen (Spigot, Paper 1.20.6,
 * screens off). Homes first, then warps, 45 per page. Left click opens the gate, right click marks an entry and a
 * second right click deletes it. "Set home here" and "Set warp here" ask for the name in a Core text prompt.
 * Clicks run one tick later on the server thread, like the portal chest menu.
 */
final class TravelChest {
    static final int PAGE_SIZE = 45;
    static final int PREVIOUS = 45, SPAWN = 46, SET_HOME = 47, SET_WARP = 48, CLOSE = 49, PORTALS = 50, SET_SPAWN = 51, FIRST_SPAWN = 52, NEXT = 53;

    /** One chest slot of the list. */
    record Slot(TravelGates.Kind kind, TravelMenu.Entry entry) {}

    private TravelChest() {}

    static void open(TravelMenu menu, Player player) { draw(menu, player, 0, null); }

    /** Homes, then warps, as the chest lists them. */
    static List<Slot> slots(TravelMenu.View v) {
        List<Slot> out = new ArrayList<>();
        for (TravelMenu.Entry e : v.homes()) out.add(new Slot(TravelGates.Kind.HOME, e));
        for (TravelMenu.Entry e : v.warps()) out.add(new Slot(TravelGates.Kind.WARP, e));
        return out;
    }

    static int pages(int count) { return Math.max(1, (count + PAGE_SIZE - 1) / PAGE_SIZE); }

    /**
     * @param armed the entry a first right click marked for deletion, else null
     */
    static void draw(TravelMenu menu, Player player, int wanted, Slot armed) {
        if (!menu.access(player)) { player.closeInventory(); return; }
        PortalsPlugin plugin = menu.plugin();
        Lang lang = menu.lang();
        var platform = plugin.core().compat().platform();
        TravelMenu.View v = menu.view(player);
        List<Slot> all = slots(v);
        int pages = pages(all.size()), page = Math.clamp(wanted, 0, pages - 1);
        Map<Integer, Consumer<ClickType>> actions = new HashMap<>();
        Inventory inventory = plugin.core().gui().createInventory(plugin, null, player.getUniqueId(), 54,
                lang.text(player, "travel.chest-title", "page", page + 1, "pages", pages), new GuiCallbacks() {
                    @Override public void click(InventoryClickEvent event) {
                        event.setCancelled(true);
                        if (event.getRawSlot() < 0 || event.getRawSlot() >= 54) return;
                        Consumer<ClickType> action = actions.get(event.getRawSlot());
                        ClickType click = event.getClick();
                        if (action != null) plugin.getServer().getScheduler().runTask(plugin, () -> { if (player.isOnline()) action.accept(click); });
                    }
                });
        for (int i = 0; i < PAGE_SIZE && page * PAGE_SIZE + i < all.size(); i++) {
            Slot slot = all.get(page * PAGE_SIZE + i);
            boolean home = slot.kind() == TravelGates.Kind.HOME, marked = slot.equals(armed);
            String name = slot.entry().name();
            Material material = marked ? Material.TNT : home ? Material.RED_BED : slot.entry().travel() ? Material.LODESTONE : Material.GRAY_DYE;
            inventory.setItem(i, MenuItems.item(platform, lang, player, material, home ? "travel.home-item" : "travel.warp-item",
                    marked ? "travel.armed-lore" : lore(slot.entry()), "name", name));
            actions.put(i, click -> {
                if (click.isRightClick() && slot.entry().delete()) {
                    if (!slot.equals(armed)) { draw(menu, player, page, slot); return; }
                    TravelGates.Msg msg = menu.delete(player, slot.kind(), name);
                    plugin.say(player, msg.key(), msg.args());
                    draw(menu, player, page, null);
                } else if (click.isLeftClick() && slot.entry().travel()) {
                    player.closeInventory();
                    menu.travel(player, slot.kind(), name);
                } else if (armed != null) draw(menu, player, page, null);
            });
        }
        if (all.isEmpty()) inventory.setItem(22, MenuItems.item(platform, lang, player, Material.GRAY_STAINED_GLASS_PANE, "travel.empty", null));
        if (page > 0) { inventory.setItem(PREVIOUS, MenuItems.item(platform, lang, player, Material.ARROW, "menu.previous", null)); actions.put(PREVIOUS, c -> draw(menu, player, page - 1, null)); }
        if (page < pages - 1) { inventory.setItem(NEXT, MenuItems.item(platform, lang, player, Material.ARROW, "menu.next", null)); actions.put(NEXT, c -> draw(menu, player, page + 1, null)); }
        if (v.homesOn()) {
            inventory.setItem(SET_HOME, MenuItems.item(platform, lang, player, Material.WHITE_BED, "travel.set-home-item", "travel.set-home-lore",
                    "count", v.homes().size(), "max", v.maxHomes()));
            actions.put(SET_HOME, c -> menu.prompt(player, TravelGates.Kind.HOME));
        }
        if (v.spawnOn()) {   // 1.28.0
            inventory.setItem(SPAWN, MenuItems.item(platform, lang, player, Material.COMPASS, "travel.spawn-item", "travel.spawn-lore"));
            actions.put(SPAWN, c -> { player.closeInventory(); plugin.spawnCommand(player); });
        }
        if (v.setSpawn()) {
            inventory.setItem(SET_SPAWN, MenuItems.item(platform, lang, player, Material.RESPAWN_ANCHOR, "travel.set-spawn-item", "travel.set-spawn-lore"));
            actions.put(SET_SPAWN, c -> {
                TravelGates.Msg msg = plugin.travelGates().setSpawnMsg(player);
                plugin.say(player, msg.key(), msg.args());
                draw(menu, player, page, null);
            });
        }
        if (v.setSpawn()) {   // 1.28.0 first-join spawn: left-click sets it here, right-click clears it
            inventory.setItem(FIRST_SPAWN, MenuItems.item(platform, lang, player, Material.OAK_SAPLING, "travel.first-item",
                    v.firstSet() ? "travel.first-lore-set" : "travel.first-lore"));
            actions.put(FIRST_SPAWN, c -> {
                TravelGates.Msg msg = c.isRightClick() ? plugin.travelGates().clearFirstSpawnMsg(player) : plugin.travelGates().setSpawnMsg(player, SpawnPoints.Kind.FIRST);
                plugin.say(player, msg.key(), msg.args());
                draw(menu, player, page, null);
            });
        }
        if (v.manage()) {
            inventory.setItem(SET_WARP, MenuItems.item(platform, lang, player, Material.BEACON, "travel.set-warp-item", "travel.set-warp-lore"));
            actions.put(SET_WARP, c -> menu.prompt(player, TravelGates.Kind.WARP));
        }
        if (v.upgrades().isEmpty()) {
            inventory.setItem(CLOSE, MenuItems.item(platform, lang, player, Material.BARRIER, "menu.close", null));
            actions.put(CLOSE, c -> player.closeInventory());
        } else {   // 1.29.0: the middle slot leads to the gate upgrades (Esc closes a chest anyway)
            inventory.setItem(CLOSE, MenuItems.item(platform, lang, player, Material.EXPERIENCE_BOTTLE, "travel.upgrades-item", "travel.upgrades-lore", "levels", v.xpLevels()));
            actions.put(CLOSE, c -> UpgradeChest.open(menu, player));
        }
        if (v.portals()) {
            inventory.setItem(PORTALS, MenuItems.item(platform, lang, player, Material.ENDER_EYE, "travel.portals-item", null));
            actions.put(PORTALS, c -> plugin.run(player, "menu"));
        }
        player.openInventory(inventory);
    }

    /** The lore of an entry: what a left and a right click do for this player. */
    static String lore(TravelMenu.Entry e) {
        if (e.travel() && e.delete()) return "travel.travel-delete-lore";
        return e.travel() ? "travel.travel-lore" : "travel.delete-only-lore";
    }
}
