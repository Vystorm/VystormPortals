package at.esoren.vystormportals.ui;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.portal.Regions;
import at.esoren.vystormportals.travel.TravelGates;

import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.lang.Lang;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;

/**
 * The gate upgrades as a chest (1.29.0): {@code /vportal upgrades} and the middle slot of the homes and warps chest
 * open it. One item per track; its name carries what the player has, what the next level gives and the price,
 * because a chest shown as a Vystorm Screen shows names only. A click previews the price for confirmation. Clicks run one tick later
 * on the server thread, like the other chests. Internal, not API. */
public final class UpgradeChest {
    static final int[] SLOTS = {11, 13, 15};
    static final int LEVELS = 4, BACK = 22;

    private UpgradeChest() {}

    /** Internal, not API. */
    public static void open(TravelMenu menu, Player player) { draw(menu, player); }

    static void confirm(TravelMenu menu,Player player,TravelMenu.Offer offer,Runnable back) {
        PortalsPlugin plugin=menu.plugin();
        String summary=menu.lang().plain(player,"travel.upgrade-"+offer.track().key,"now",offer.now(),"next",offer.next(),"cost",offer.cost());
        plugin.confirm(player,"travel.upgrade-title",summary,()->{
            TravelGates gates=plugin.travelGates();
            if(TravelMenu.offers(gates,player).contains(offer)) {
                TravelGates.Msg msg=gates.upgradeMsg(player,offer.track());
                plugin.say(player,msg.key(),msg.args());
            }
            back.run();
        },back);
    }

    private static void draw(TravelMenu menu, Player player) {
        PortalsPlugin plugin = menu.plugin();
        Lang lang = menu.lang();
        TravelGates gates = plugin.travelGates();
        List<TravelMenu.Offer> offers = TravelMenu.offers(gates, player);
        if (offers.isEmpty()) { player.closeInventory(); plugin.say(player, PortalSwitches.OFF); return; }
        var platform = plugin.core().compat().platform();
        Map<Integer, Runnable> actions = new HashMap<>();
        Inventory inventory = plugin.core().gui().createInventory(plugin.owner, null, player.getUniqueId(), 27,
                lang.text(player, "travel.upgrades-title"), new GuiCallbacks() {
                    @Override public void click(InventoryClickEvent event) {
                        event.setCancelled(true);
                        Runnable action = event.getRawSlot() < 0 || event.getRawSlot() >= 27 ? null : actions.get(event.getRawSlot());
                        if (action != null) Regions.or(plugin.regions()).nextFor(player, () -> { if (player.isOnline()) action.run(); });
                    }
                });
        inventory.setItem(LEVELS, MenuItems.item(platform, lang, player, Material.EXPERIENCE_BOTTLE, "travel.upgrades-levels", null, "levels", player.getLevel()));
        for (int i = 0; i < offers.size() && i < SLOTS.length; i++) {
            TravelMenu.Offer o = offers.get(i);
            String key = "travel.upgrade-" + o.track().key;
            if (o.next() == null) inventory.setItem(SLOTS[o.track().ordinal()], MenuItems.item(platform, lang, player, TravelMenu.icon(o.track()), key + "-max", key + "-lore", "now", o.now()));
            else {
                inventory.setItem(SLOTS[o.track().ordinal()], MenuItems.item(platform, lang, player, TravelMenu.icon(o.track()), key, key + "-lore", "now", o.now(), "next", o.next(), "cost", o.cost()));
                actions.put(SLOTS[o.track().ordinal()], () -> confirm(menu,player,o,()->draw(menu,player)));
            }
        }
        inventory.setItem(BACK, MenuItems.item(platform, lang, player, Material.ARROW, "travel.upgrades-back", null));
        actions.put(BACK, () -> { if (!plugin.openTravel(player)) player.closeInventory(); });
        player.openInventory(inventory);
    }
}
