package at.esoren.vystormportals.ui;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.portal.Regions;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.playermenu.PlayerMenu;
import Vystorm.vystorm_core.playermenu.PlayerMenuEntry;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;

/**
 * "Portal access" entry in the Vystorm Core player menu (Core 0.43.0+, sneak + right-click a player): the owner picks
 * which of their portals the target may use, through the same code as {@code /vportal trust|untrust NAME PLAYER}. Internal, not API. */
public final class TrustMenuEntries {
    private TrustMenuEntries() {}

    /** The viewer's own portals by name, including every chest page. Internal, not API. */
    public static List<Portal> own(Collection<Portal> portals,UUID viewer) {
        return portals.stream().filter(p->p.owner().equals(viewer)).sorted(Comparator.comparing(Portal::id)).toList();
    }
    /** Internal, not API. */
    public static long trustedOn(Collection<Portal> portals,UUID viewer,UUID target) {
        return own(portals,viewer).stream().filter(p->p.trusted().contains(target)).count();
    }
    /** Internal, not API. */
    public static boolean visible(PortalsPlugin plugin,Player viewer,Player target) {
        return plugin.trust().enabled() && plugin.trust().playerMenu() && PortalSwitches.manual(plugin.getConfig()) && !viewer.equals(target) && viewer.hasPermission("vystormportals.use")
                && (viewer.hasPermission("vystormportals.create") || viewer.hasPermission("vystormportals.admin"))
                && !own(plugin.portals().values(),viewer.getUniqueId()).isEmpty();
    }

    /** Internal, not API. */
    public static void register(PortalsPlugin plugin,Lang lang) {
        plugin.core().gui().playerMenu().register(plugin.owner,PlayerMenuEntry.builder("portal-access")
                .priority(130)
                .visibleWhen((viewer,target)->visible(plugin,viewer,target))
                .icon((viewer,target)->MenuItems.item(plugin.core().compat().platform(),lang,viewer,Material.ENDER_EYE,"trust-menu.entry","trust-menu.entry-lore",
                        "player",target.getName(),"count",trustedOn(plugin.portals().values(),viewer.getUniqueId(),target.getUniqueId()),
                        "total",own(plugin.portals().values(),viewer.getUniqueId()).size()))
                .onClick((viewer,target,click)->{ plugin.openTrust(viewer,target); return PlayerMenu.Result.KEEP; })
                .build());
    }

    /** Internal, not API. */
    public static void picker(PortalsPlugin plugin,Lang lang,Player viewer,Player target) {
        picker(plugin,lang,viewer,target,0);
    }
    private static void picker(PortalsPlugin plugin,Lang lang,Player viewer,Player target,int wanted) {
        if(!target.isOnline() || !visible(plugin,viewer,target)) {viewer.closeInventory();return;}
        List<Portal> portals=own(plugin.portals().values(),viewer.getUniqueId());
        int page=PortalMenu.page(wanted,portals.size());
        boolean previous=page>0, next=page+1<PortalMenu.pages(portals.size());
        Map<Integer,String> slots=new HashMap<>();
        Inventory inventory=plugin.core().gui().createInventory(plugin.owner,null,viewer.getUniqueId(),54,
                lang.text(viewer,"trust-menu.title","player",target.getName()),new GuiCallbacks() {
                    @Override public void click(InventoryClickEvent event) {
                        event.setCancelled(true);
                        int slot=event.getRawSlot();
                        if(slot==49) {Regions.or(plugin.regions()).nextFor(viewer,()->viewer.closeInventory());return;}
                        if(slot==45 && previous || slot==53 && next) {
                            Regions.or(plugin.regions()).nextFor(viewer,()->picker(plugin,lang,viewer,target,page+(slot==45?-1:1)));
                            return;
                        }
                        String id=slots.get(slot);
                        if(id==null) return;
                        Regions.or(plugin.regions()).nextFor(viewer,()->{
                            Portal portal=plugin.portals().get(id);
                            if(portal==null || !viewer.isOnline() || !target.isOnline() || !visible(plugin,viewer,target)) return;
                            plugin.run(viewer,portal.trusted().contains(target.getUniqueId())?"untrust":"trust",id,target.getName());
                            picker(plugin,lang,viewer,target,page);
                        });
                    }
                });
        for(int i=0;i<PortalMenu.PAGE_SIZE && page*PortalMenu.PAGE_SIZE+i<portals.size();i++) {
            Portal portal=portals.get(page*PortalMenu.PAGE_SIZE+i);
            boolean trusted=portal.trusted().contains(target.getUniqueId());
            inventory.setItem(i,MenuItems.item(plugin.core().compat().platform(),lang,viewer,trusted?Material.LIME_DYE:Material.GRAY_DYE,
                    trusted?"trust-menu.trusted":"trust-menu.not-trusted",trusted?"trust-menu.trusted-lore":"trust-menu.not-trusted-lore",
                    "name",portal.id(),"player",target.getName(),"access",lang.plain(viewer,portal.publicAccess()?"menu.public":"menu.private")));
            slots.put(i,portal.id());
        }
        if(previous) inventory.setItem(45,MenuItems.item(plugin.core().compat().platform(),lang,viewer,Material.ARROW,"menu.previous",null));
        if(next) inventory.setItem(53,MenuItems.item(plugin.core().compat().platform(),lang,viewer,Material.ARROW,"menu.next",null));
        inventory.setItem(49,MenuItems.item(plugin.core().compat().platform(),lang,viewer,Material.BARRIER,"menu.close",null));
        viewer.openInventory(inventory);
    }
}
