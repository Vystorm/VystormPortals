package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.travel.TravelGates;
import at.esoren.vystormportals.travel.storage.GateUpgrades;
import at.esoren.vystormportals.ui.PortalMenu;
import at.esoren.vystormportals.ui.PortalPanels;
import at.esoren.vystormportals.ui.TravelChest;
import at.esoren.vystormportals.ui.TravelMenu;
import at.esoren.vystormportals.ui.TrustMenuEntries;
import at.esoren.vystormportals.ui.UpgradeChest;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Opens portal, travel and trust menus with their feature checks. Server thread only. */
final class PortalMenus {
    private final PortalsPlugin runtime;

    PortalMenus(PortalsPlugin runtime) { this.runtime = runtime; }

    void register() {
        // the menu object always exists so menu.enabled can be switched at runtime; access checks the switch
        if (runtime.lang != null) {
            runtime.menu = new PortalMenu(runtime, runtime.lang);
            runtime.travel = new TravelMenu(runtime, runtime.lang);
        }
        if (runtime.lang != null) {
            try {
                PortalPanels created = new PortalPanels(runtime, runtime.lang, runtime.menu);
                try {
                    created.register(true);
                    runtime.panelMenus = created;
                } catch (RuntimeException | LinkageError failure) {
                    created.close();
                    throw failure;
                }
            } catch (RuntimeException | LinkageError unavailable) {
                runtime.getLogger().info("Core panels unavailable; using chest menus: " + unavailable);
            }
        }
        if (runtime.menu != null && runtime.panelMenus == null) {
            try {
                runtime.core.gui().registerMenu(runtime.owner, "portals", runtime.lang.ref("menu.entry"), Material.ENDER_EYE,
                    p -> PortalSwitches.menu(runtime.getConfig()) && p.hasPermission("vystormportals.menu") && p.hasPermission("vystormportals.use"), this::openMenu,
                    Vystorm.vystorm_core._uiMethods.menu.MenuCategory.WORLD.group(), runtime.lang.ref("menu.entry-desc"));
                } catch (RuntimeException unavailable) {
                runtime.getLogger().info("Core main menu unavailable; /vportal menu still works");
            }
        }
        if (runtime.travel != null && runtime.panelMenus == null) {
            try {
                runtime.core.gui().registerMenu(runtime.owner, TravelMenu.NAME, runtime.lang.ref("travel.entry"), Material.RED_BED, runtime.travel::access,
                    p -> TravelChest.open(runtime.travel, p), Vystorm.vystorm_core._uiMethods.menu.MenuCategory.WORLD.group(), runtime.lang.ref("travel.entry-desc"));
            } catch (RuntimeException unavailable) {
                runtime.getLogger().info("Core main menu unavailable; /homes and /warps still work");
            }
        }
        // always registered; the entry is only shown while trust.enabled, trust.player-menu and manual portals are on
        if (runtime.lang != null) {
            try {
                TrustMenuEntries.register(runtime, runtime.lang);
            } catch (RuntimeException failure) {
                runtime.getLogger().warning("Player menu entry unavailable: " + failure.getMessage());
            }
        }
    }

    void openMenu(Player player) {
        if (runtime.menu == null || !runtime.isEnabled() || !PortalSwitches.menu(runtime.getConfig()) || !player.hasPermission("vystormportals.menu") || !player.hasPermission("vystormportals.use")) return;
        if (runtime.panelMenus != null) {
            try {
                if (runtime.panelMenus.open(player)) return;
            } catch (RuntimeException unavailable) {
                runtime.getLogger().fine("Portal panel unavailable: " + unavailable);
            }
        }
        runtime.menu.open(player);
    }
    boolean creatingFlat(Player player) {
        return PortalSwitches.flat(runtime.getConfig()) && runtime.creation.lookedAtHole(player)!=null;
    }
    boolean openChoices(Player player,String title,List<PortalMenu.Choice> rows,int page,Runnable back) {
        return runtime.panelMenus!=null && runtime.panelMenus.choices(player,title,rows,page,back);
    }
    /** {@code /vportal upgrades}: the upgrades (menu, or the list in chat); with a track: buys its next level (1.29.0). */
    void upgradeCommand(Player player, String word) {
        if (runtime.gates == null) { runtime.say(player, PortalSwitches.OFF); return; }
        TravelGates.Msg refused = runtime.gates.upgradeRefusal(player);
        if (refused != null) { runtime.say(player, refused.key(), refused.args()); return; }
        if (word != null) {
            GateUpgrades.Track track = GateUpgrades.Track.of(word);
            if (track == null) runtime.say(player, "upgrade.unknown", word); else runtime.gates.upgrade(player, track);
            return;
        }
        if (runtime.travel != null && runtime.getConfig().getBoolean("menu.enabled", true)) { UpgradeChest.open(runtime.travel, player); return; }
        for (TravelMenu.Offer offer : TravelMenu.offers(runtime.gates, player)) runtime.say(player, offer.next() == null ? "upgrade.line-max" : "upgrade.line",
                runtime.plain(player, "upgrade.track-" + offer.track().key), offer.now(), offer.next(), offer.cost());
    }
    /**
     * Opens the homes and warps menu (1.27.0): as a screen when the player can get one, else as the chest. False when
     * the player may not open it (menu.enabled off, travel gates off, no permission).
     */
    boolean openTravel(Player player) {
        if (runtime.travel == null || !runtime.travel.access(player)) return false;
        if (runtime.panelMenus != null) {
            try {
                if (runtime.panelMenus.openTravel(player)) return true;
            } catch (RuntimeException unavailable) {
                runtime.getLogger().fine("Travel panel unavailable: " + unavailable);
            }
        }
        TravelChest.open(runtime.travel, player);
        return true;
    }
    /** Plain {@code /homes} and {@code /warps} (1.27.0): the menu for players who may open it, else the chat list as before. */
    void travelList(Player player, TravelGates.Kind kind) {
        runtime.gates(g -> {
            boolean part = runtime.travel != null && (kind == TravelGates.Kind.HOME ? runtime.travel.homes(player) : runtime.travel.warps(player));
            if (part) {
                runtime.travel.browse(player,kind,"",0);
                if(openTravel(player)) return;
            }
            if (kind == TravelGates.Kind.HOME) g.homes(player); else g.warps(player);
        }, player);
    }
    void openTrust(Player viewer, Player target) {
        if (!runtime.isEnabled() || !runtime.trust.playerMenu() || !target.isOnline() || !TrustMenuEntries.visible(runtime, viewer, target)) return;
        if (runtime.panelMenus != null) {
            try {
                if (runtime.panelMenus.openTrust(viewer, target)) return;
            } catch (RuntimeException unavailable) {
                runtime.getLogger().fine("Trust panel unavailable: " + unavailable);
            }
        }
        TrustMenuEntries.picker(runtime, runtime.lang, viewer, target);
    }
}
