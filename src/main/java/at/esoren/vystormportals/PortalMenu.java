package at.esoren.vystormportals;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.visual.ParticlePaths;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.Visuals;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Chest menu for manual portals (/vportal menu, Core /vmenu → World): every portal the player may use, and for owners
 * and admins the buttons for access, link, unlink, warmup, delete and "create here". Every change runs through the
 * matching /vportal action, so permissions, checks and messages are exactly those of the commands.
 */
final class PortalMenu {
    static final int PAGE_SIZE=45;
    static final int WARMUP_STEP=10, WARMUP_SHIFT_STEP=50;
    private final PortalsPlugin plugin;
    private final Lang lang;
    PortalMenu(PortalsPlugin plugin,Lang lang){this.plugin=plugin;this.lang=lang;}

    /** Visible portals, the viewer's own first, then by name. */
    static List<Portal> ordered(Collection<Portal> all,UUID viewer,Predicate<Portal> visible) {
        return all.stream().filter(visible)
                .sorted(Comparator.comparing((Portal p)->!p.owner().equals(viewer)).thenComparing(Portal::id)).toList();
    }
    static int pages(int count) { return Math.max(1,(count+PAGE_SIZE-1)/PAGE_SIZE); }
    static int page(int wanted,int count) { return Math.clamp(wanted,0,pages(count)-1); }
    /** Left click adds, right click removes; shift uses the big step. Always 0..200 ticks. */
    static int warmupStep(int current,boolean remove,boolean shift) {
        int step=shift?WARMUP_SHIFT_STEP:WARMUP_STEP;
        return Math.clamp(current+(remove?-step:step),0,200);
    }

    void open(Player player) { overview(player,0); }

    private void overview(Player player,int wanted) {
        List<Portal> list=ordered(plugin.portals().values(),player.getUniqueId(),p->plugin.allowed(player,p));
        Map<Integer,Consumer<ClickType>> actions=new HashMap<>();
        Inventory inventory=list(player,"menu.title",list,wanted,p->icon(player,p,"menu.portal-lore"),p->detail(player,p.id()),this::overview,actions);
        if(player.hasPermission("vystormportals.create") || player.hasPermission("vystormportals.admin")) {
            inventory.setItem(53,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.NETHER_STAR,"menu.create","menu.create-lore"));
            actions.put(53,click->create(player));
            if(PortalSwitches.doors(plugin.getConfig())) {   // 1.28.0: link the door the player looks at
                inventory.setItem(52,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.OAK_DOOR,"menu.door-item","menu.door-lore"));
                actions.put(52,click->{player.closeInventory();plugin.run(player,"door");});
            }
        }
        button(inventory,actions,49,player,Material.COMPASS,"qol.hub",()->Regions.or(plugin.regions()).command(player,"vmenu"));
        if(plugin.tripsAvailable(player)) button(inventory,actions,48,player,Material.MAP,"qol.trips",()->trips(player));
        TravelMenu travel=plugin.travelMenu();
        if(travel!=null && travel.access(player)) {   // 1.27.0: homes and warps
            inventory.setItem(47,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.RED_BED,"travel.menu-item","travel.menu-item-lore"));
            actions.put(47,click->plugin.openTravel(player));
        }
        if(list.isEmpty()) inventory.setItem(22,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.GRAY_STAINED_GLASS_PANE,"menu.empty","menu.empty-lore"));
        player.openInventory(inventory);
    }

    /** One page of portal icons with page buttons; the caller adds extra buttons to actions before opening. */
    private Inventory list(Player player,String titleKey,List<Portal> list,int wanted,Function<Portal,ItemStack> icon,Consumer<Portal> click,
            PageOpener reopen,Map<Integer,Consumer<ClickType>> actions) {
        int page=page(wanted,list.size()),pages=pages(list.size());
        Inventory inventory=inventory(player,54,lang.text(player,titleKey,"page",page+1,"pages",pages),actions);
        for(int slot=0;slot<PAGE_SIZE && page*PAGE_SIZE+slot<list.size();slot++) {
            Portal portal=list.get(page*PAGE_SIZE+slot);
            inventory.setItem(slot,icon.apply(portal));
            actions.put(slot,c->click.accept(portal));
        }
        if(page>0) {inventory.setItem(45,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.ARROW,"menu.previous",null));actions.put(45,c->reopen.open(player,page-1));}
        if(page<pages-1) {inventory.setItem(51,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.ARROW,"menu.next",null));actions.put(51,c->reopen.open(player,page+1));}
        inventory.setItem(49,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.BARRIER,"menu.close",null));actions.put(49,c->player.closeInventory());
        return inventory;
    }

    private void detail(Player player,String id) {
        Portal portal=plugin.portals().get(id);
        if(portal==null || !plugin.allowed(player,portal)) {overview(player,0);return;}
        Map<Integer,Consumer<ClickType>> actions=new HashMap<>();
        Inventory inventory=inventory(player,27,lang.text(player,"menu.detail-title","name",portal.id()),actions);
        inventory.setItem(4,icon(player,portal,"menu.detail-lore"));
        inventory.setItem(14,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.COMPASS,"menu.locate","menu.locate-lore"));
        actions.put(14,c->locate(player,portal));
        inventory.setItem(22,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.ARROW,"menu.back",null));
        actions.put(22,c->overview(player,0));
        if(plugin.canEdit(player,portal)) {
            if(PortalSwitches.maintenance(plugin.getConfig())) {
                inventory.setItem(15,MenuItems.item(plugin.core().compat().platform(),lang,player,portal.paused()?Material.REDSTONE_TORCH:Material.LEVER,
                        portal.paused()?"menu.resume":"menu.pause","menu.pause-lore"));
                actions.put(15,c->change(player,id,portal.paused()?"resume":"pause",id));
            }
            button(inventory,actions,18,player,Material.NAME_TAG,"qol.rename",()->rename(player,id));
            if(plugin.trust().enabled()) button(inventory,actions,19,player,Material.PLAYER_HEAD,"qol.trusted",()->trusted(player,id,0));
            boolean open=portal.publicAccess();
            inventory.setItem(10,MenuItems.item(plugin.core().compat().platform(),lang,player,open?Material.LIME_DYE:Material.GRAY_DYE,open?"menu.access-public":"menu.access-private","menu.access-lore"));
            actions.put(10,c->change(player,id,"access",id,open?"private":"public"));
            inventory.setItem(11,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.LEAD,"menu.link","menu.link-lore","target",Objects.toString(portal.target(),"-")));
            actions.put(11,c->linkPicker(player,id,0));
            if(portal.target()!=null) {
                inventory.setItem(12,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.SHEARS,"menu.unlink","menu.unlink-lore","target",portal.target()));
                actions.put(12,c->change(player,id,"unlink",id));
            }
            inventory.setItem(13,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.CLOCK,"menu.warmup","menu.warmup-lore","ticks",portal.warmupTicks(),
                    "seconds",portal.warmupTicks()/20.0));
            actions.put(13,c->change(player,id,"warmup",id,Integer.toString(warmupStep(portal.warmupTicks(),c.isRightClick(),c.isShiftClick()))));
            if(plugin.hours()!=null && PortalSwitches.on(plugin.getConfig(),"opening-hours.enabled")) {
                String summary=plugin.hours().of(id).map(s->hoursSummary(player,s)).orElse(lang.plain(player,"hours.always"));
                inventory.setItem(9,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.DAYLIGHT_DETECTOR,"hours.menu","hours.menu-lore","hours",summary));
                actions.put(9,c->hours(player,id));
            }
            if(PortalSwitches.designer(plugin.getConfig())) {   // designer.enabled (1.24.0): no style button while it is off
                inventory.setItem(17,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.FIREWORK_STAR,"menu.style","menu.style-lore"));
                actions.put(17,c->style(player,id));
            }
            if(plugin.extras()!=null && PortalSwitches.on(plugin.getConfig(),PortalSwitches.MORE_DESTINATIONS))   // 1.33.0
                button(inventory,actions,20,player,Material.RECOVERY_COMPASS,"extras.destinations",()->destinations(player,id,0));
            if(plugin.extras()!=null && PortalSwitches.on(plugin.getConfig(),PortalSwitches.ENTRY_COMMANDS) && player.hasPermission("vystormportals.commands"))
                button(inventory,actions,21,player,Material.COMMAND_BLOCK,"extras.commands",()->commands(player,id,0));
            inventory.setItem(16,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.LAVA_BUCKET,"menu.delete","menu.delete-lore"));
            actions.put(16,c->{
                if(!c.isShiftClick()) {lang.send(player,"menu.delete-hint","name",id);return;}
                plugin.run(player,"delete",id);
            });
        }
        player.openInventory(inventory);
    }

    /** Style page: left click = next choice, right click = previous; every change is saved at once. */
    private void style(Player player,String id) {
        Portal portal=plugin.portals().get(id);
        if(portal==null || !plugin.canEdit(player,portal) || plugin.styles()==null || !PortalSwitches.designer(plugin.getConfig())) {overview(player,0);return;}
        PortalStyles.Style s=plugin.styles().of(id);
        Map<Integer,Consumer<ClickType>> actions=new HashMap<>();
        Inventory inventory=inventory(player,27,lang.text(player,"style.title","name",id),actions);
        inventory.setItem(10,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.BLAZE_POWDER,"style.particle","style.cycle-lore","value",lang.plain(player,"style.choice."+s.particle())));
        actions.put(10,c->setStyle(player,id,new PortalStyles.Style(PortalStyles.cycle(PortalStyles.PARTICLES,s.particle(),c.isRightClick()),s.sound(),s.arrival())));
        inventory.setItem(12,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.NOTE_BLOCK,"style.sound","style.cycle-lore","value",lang.plain(player,"style.choice."+s.sound())));
        actions.put(12,c->setStyle(player,id,new PortalStyles.Style(s.particle(),PortalStyles.cycle(PortalStyles.SOUNDS,s.sound(),c.isRightClick()),s.arrival())));
        inventory.setItem(14,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.ENDER_PEARL,"style.arrival","style.cycle-lore","value",lang.plain(player,"style.choice."+s.arrival())));
        actions.put(14,c->setStyle(player,id,new PortalStyles.Style(s.particle(),s.sound(),PortalStyles.cycle(PortalStyles.ARRIVALS,s.arrival(),c.isRightClick()))));
        inventory.setItem(16,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.SPYGLASS,"style.preview","style.preview-lore"));
        actions.put(16,c->preview(player,portal,s));
        inventory.setItem(22,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.ARROW,"menu.back",null));
        actions.put(22,c->detail(player,id));
        player.openInventory(inventory);
    }

    /** "Mon–Fri 08:00–22:00" style summary using the language's short day names. */
    private String hoursSummary(Player player,PortalHours.Schedule s) {
        StringBuilder days=new StringBuilder();
        for(int i=0;i<7;i++) if((s.days()>>i&1)==1) days.append(days.isEmpty()?"":" ").append(lang.plain(player,"hours.day."+(i+1)));
        if(days.isEmpty()) days.append(lang.plain(player,"hours.no-days"));
        return days+" · "+PortalHours.clock(s.open())+"–"+PortalHours.clock(s.close());
    }

    /** Opening hours page: day toggles, open and close time (left +1 h, right −1 h, shift ±15 min), always open. */
    private void hours(Player player,String id) {
        Portal portal=plugin.portals().get(id);
        if(portal==null || !plugin.canEdit(player,portal) || plugin.hours()==null || !PortalSwitches.on(plugin.getConfig(),"opening-hours.enabled")) {overview(player,0);return;}
        Optional<PortalHours.Schedule> current=plugin.hours().of(id);
        PortalHours.Schedule s=current.orElse(PortalHours.Schedule.DEFAULT);
        Map<Integer,Consumer<ClickType>> actions=new HashMap<>();
        Inventory inventory=inventory(player,27,lang.text(player,"hours.title","name",id),actions);
        for(int i=0;i<7;i++) {
            int day=i; boolean on=current.isPresent() && (s.days()>>i&1)==1;
            inventory.setItem(1+i,MenuItems.item(plugin.core().compat().platform(),lang,player,on?Material.LIME_DYE:Material.GRAY_DYE,on?"hours.day-on":"hours.day-off","hours.day-lore","day",lang.plain(player,"hours.day."+(i+1))));
            actions.put(1+i,c->setHours(player,id,current.isPresent()?s.toggleDay(day):PortalHours.Schedule.DEFAULT));
        }
        inventory.setItem(11,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.CLOCK,"hours.open","hours.time-lore","time",PortalHours.clock(s.open())));
        actions.put(11,c->setHours(player,id,s.open(s.open()+timeStep(c))));
        inventory.setItem(15,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.RECOVERY_COMPASS,"hours.close","hours.time-lore","time",PortalHours.clock(s.close())));
        actions.put(15,c->setHours(player,id,s.close(s.close()+timeStep(c))));
        inventory.setItem(13,MenuItems.item(plugin.core().compat().platform(),lang,player,current.isPresent()?Material.REDSTONE_LAMP:Material.GLOWSTONE,
                current.isPresent()?"hours.timed":"hours.always-item","hours.toggle-lore","hours",current.map(x->hoursSummary(player,x)).orElse(lang.plain(player,"hours.always"))));
        actions.put(13,c->setHours(player,id,current.isPresent()?null:PortalHours.Schedule.DEFAULT));
        inventory.setItem(22,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.ARROW,"menu.back",null));
        actions.put(22,c->detail(player,id));
        player.openInventory(inventory);
    }

    private static int timeStep(ClickType click) { return (click.isShiftClick()?15:60)*(click.isRightClick()?-1:1); }

    private void setHours(Player player,String id,PortalHours.Schedule schedule) {
        Portal portal=plugin.portals().get(id);
        if(portal==null || !plugin.canEdit(player,portal) || !PortalSwitches.on(plugin.getConfig(),"opening-hours.enabled")) {overview(player,0);return;}
        try { plugin.hours().set(id,schedule); }
        catch(java.io.IOException failure) { lang.send(player,"hours.save-failed"); plugin.getLogger().warning("hours.yml not saved: "+failure); }
        hours(player,id);
    }

    private void setStyle(Player player,String id,PortalStyles.Style style) {
        Portal portal=plugin.portals().get(id);
        if(portal==null || !plugin.canEdit(player,portal) || !PortalSwitches.designer(plugin.getConfig())) {overview(player,0);return;}
        try { plugin.styles().set(id,style); }
        catch(java.io.IOException failure) { lang.send(player,"style.save-failed"); plugin.getLogger().warning("styles.yml not saved: "+failure); }
        style(player,id);
    }

    /** Shows the frame particles and the arrival effect to the editor only. */
    void preview(Player player,Portal portal,PortalStyles.Style style) {
        World world=plugin.getServer().getWorld(portal.frame().world());
        if(world==null || !world.equals(player.getWorld())) {lang.send(player,"style.preview-far");return;}
        Particle particle=PortalStyles.particle(style.particle());
        if(particle!=null && particle.getDataType()==Void.class) plugin.core().particle().visuals().particles(player,particle,PortalShapes.outline(plugin.core().particle().paths(),portal,12),null);
        String sound=PortalStyles.sound(style.sound());
        if(sound!=null) player.playSound(player.getLocation(),sound,0.6f,1.0f);
        PortalStyles.arrival(player.getLocation(),style,player);
    }

    private void linkPicker(Player player,String id,int wanted) {
        Portal source=plugin.portals().get(id);
        if(source==null || !plugin.canEdit(player,source)) {overview(player,0);return;}
        List<Portal> targets=ordered(plugin.portals().values(),player.getUniqueId(),p->!p.id().equals(id) && plugin.canEdit(player,p));
        Map<Integer,Consumer<ClickType>> actions=new HashMap<>();
        Inventory inventory=list(player,"menu.link-title",targets,wanted,p->icon(player,p,"menu.link-target-lore"),
                p->plugin.run(player,"link",id,p.id()),(viewer,page)->linkPicker(viewer,id,page),actions);
        inventory.setItem(47,MenuItems.item(plugin.core().compat().platform(),lang,player,Material.ARROW,"menu.back",null));
        actions.put(47,c->detail(player,id));
        player.openInventory(inventory);
    }

    /** Runs the command action, then shows the portal again with fresh data. */
    private void change(Player player,String id,String... args) {
        plugin.run(player,args);
        detail(player,id);
    }

    void locate(Player player,Portal portal) {
        player.closeInventory();
        World world=plugin.getServer().getWorld(portal.frame().world());
        Point3 o=portal.frame().origin();
        String position=(int)Math.floor(o.x())+" "+(int)Math.floor(o.y())+" "+(int)Math.floor(o.z());
        if(world==null || !world.equals(player.getWorld())) {
            lang.send(player,"menu.locate-far","name",portal.id(),"world",world==null?"?":world.getName(),"position",position);
            return;
        }
        long distance=Math.round(player.getLocation().distance(new Location(world,o.x(),o.y(),o.z())));
        lang.send(player,"menu.locate-near","name",portal.id(),"position",position,"distance",distance);
        plugin.core().particle().visuals().particles(player,Particle.END_ROD,PortalShapes.outline(plugin.core().particle().paths(),portal,12),null);
    }

    private void button(Inventory inv, Map<Integer,Consumer<ClickType>> actions, int slot, Player player, Material icon, String key, Runnable action, Object... args) {
        inv.setItem(slot,MenuItems.item(plugin.core().compat().platform(),lang,player,icon,key,null,args));
        actions.put(slot,click->action.run());
    }

    record Choice(String label,Material icon,Runnable action) {}
    private void choices(Player player,String title,List<Choice> choices,int wanted, Runnable back) {
        if(plugin.openChoices(player,title,choices,wanted,back)) return;
        chestChoices(player,title,choices,wanted,back);
    }

    void chestChoices(Player player,String title,List<Choice> choices,int wanted,Runnable back) {
        int page=page(wanted,choices.size());
        Map<Integer,Consumer<ClickType>> actions=new HashMap<>();
        Inventory inv=inventory(player,54,title,actions);
        for(int i=0;i<PAGE_SIZE && page*PAGE_SIZE+i<choices.size();i++) {
            Choice choice=choices.get(page*PAGE_SIZE+i);
            button(inv,actions,i,player,choice.icon(),"menu.portal",choice.action(),"name",choice.label());
        }
        if(page>0) button(inv,actions,45,player,Material.ARROW,"menu.previous",()->chestChoices(player,title,choices,page-1,back));
        if(page+1<pages(choices.size())) button(inv,actions,53,player,Material.ARROW,"menu.next",()->chestChoices(player,title,choices,page+1,back));
        button(inv,actions,49,player,Material.ARROW,"menu.back",back);
        player.openInventory(inv);
    }

    void worlds(Player player, org.bukkit.World source) {
        if (!player.hasPermission("vystormportals.admin")) return;
        List<Choice> rows = new ArrayList<>();
        for (org.bukkit.World world : plugin.getServer().getWorlds()) {
            String key = switch (world.getEnvironment()) {
                case NORMAL -> "overworld"; case NETHER -> "nether"; case THE_END -> "end"; default -> null;
            };
            if (key == null || source != null && (world.getEnvironment() == source.getEnvironment()
                    || source.getEnvironment() != org.bukkit.World.Environment.NORMAL && !key.equals("overworld"))) continue;
            rows.add(new Choice(world.getName(),Material.COMPASS,() -> {
                if (source == null) worlds(player,world);
                else if (player.hasPermission("vystormportals.admin")) {
                    var path = plugin.getDataFolder().toPath().resolve("config.yml");
                    try {
                        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
                        yaml.load(path.toFile());
                        yaml.set("world-links." + source.getUID() + "." + key,world.getName());
                        plugin.core().data().files().write(path,yaml);
                        plugin.reloadSettings();
                        player.sendMessage(source.getName() + " → " + world.getName());
                    } catch (Exception failure) { plugin.say(player,"failed"); plugin.getLogger().warning("Cannot save world mapping: " + failure); }
                }
            }));
        }
        choices(player, source == null ? "🌐 →" : source.getName() + " →",rows,0,() -> open(player));
    }

    void trusted(Player player,String id,int page) {
        Portal portal=plugin.portals().get(id);
        if(portal==null || !plugin.canEdit(player,portal) || !plugin.trust().enabled()) return;
        List<Choice> rows=new ArrayList<>();
        rows.add(new Choice(lang.plain(player,"qol.add"),Material.PLAYER_HEAD,()->{
            List<Choice> candidates=plugin.getServer().getOnlinePlayers().stream()
                    .filter(p->!p.getUniqueId().equals(portal.owner()) && !portal.trusted().contains(p.getUniqueId()))
                    .sorted(Comparator.comparing(Player::getName)).map(p->new Choice(p.getName(),Material.PLAYER_HEAD,()->{
                        plugin.run(player,"trust",id,p.getName());trusted(player,id,0);
                    })).toList();
            choices(player,lang.plain(player,"qol.add"),candidates,0,()->trusted(player,id,0));
        }));
        portal.trusted().stream().sorted(Comparator.comparing(plugin::playerName)).forEach(uuid->rows.add(
                new Choice(lang.plain(player,"qol.revoke","name",plugin.playerName(uuid)),Material.SHEARS,()->{
                    plugin.run(player,"untrust",id,uuid.toString());trusted(player,id,page);
                })));
        choices(player,lang.plain(player,"qol.trusted"),rows,page,()->detail(player,id));
    }

    /** 1.33.0: more destinations of a portal (besides its link) and how one is picked; every change is saved at once. */
    void destinations(Player player,String id,int page) {
        Portal portal=plugin.portals().get(id);
        PortalExtras extras=plugin.extras();
        if(portal==null || extras==null || !plugin.canEdit(player,portal) || !PortalSwitches.on(plugin.getConfig(),PortalSwitches.MORE_DESTINATIONS)) return;
        PortalExtras.Extra e=extras.of(id);
        List<Choice> rows=new ArrayList<>();
        String mode=lang.plain(player,"extras.mode-"+e.mode().name().toLowerCase(Locale.ROOT));
        rows.add(new Choice(lang.plain(player,"extras.mode","mode",mode),Material.COMPARATOR,()->{
            saveExtra(player,id,new PortalExtras.Extra(e.destinations(),e.mode()==PortalExtras.Mode.RANDOM?PortalExtras.Mode.ROTATE:PortalExtras.Mode.RANDOM,e.commands()));
            destinations(player,id,page);
        }));
        if(portal.target()==null) rows.add(new Choice(lang.plain(player,"extras.needs-link"),Material.LEAD,()->linkPicker(player,id,0)));
        if(e.destinations().size()<PortalExtras.MAX_DESTINATIONS) rows.add(new Choice(lang.plain(player,"extras.add-destination"),Material.LIME_DYE,()->{
            List<Choice> candidates=plugin.portals().values().stream()
                    .filter(p->!p.id().equals(id) && !p.id().equals(portal.target()) && !e.destinations().contains(p.id()) && plugin.canEdit(player,p))
                    .sorted(Comparator.comparing(Portal::id)).map(p->new Choice(p.id(),Material.ENDER_PEARL,()->{
                        PortalExtras.Extra now=extras.of(id);
                        List<String> next=new ArrayList<>(now.destinations()); next.add(p.id());
                        saveExtra(player,id,new PortalExtras.Extra(next,now.mode(),now.commands()));
                        destinations(player,id,0);
                    })).toList();
            choices(player,lang.plain(player,"extras.add-destination"),candidates,0,()->destinations(player,id,page));
        }));
        if(portal.target()!=null) rows.add(new Choice(lang.plain(player,"extras.link","name",portal.target()),Material.ENDER_EYE,()->{}));
        for(String d:e.destinations()) rows.add(new Choice(lang.plain(player,"extras.remove-destination","name",d),Material.SHEARS,()->{
            PortalExtras.Extra now=extras.of(id);
            saveExtra(player,id,new PortalExtras.Extra(now.destinations().stream().filter(x->!x.equals(d)).toList(),now.mode(),now.commands()));
            destinations(player,id,page);
        }));
        choices(player,lang.plain(player,"extras.destinations-title","name",id),rows,page,()->detail(player,id));
    }

    /** 1.33.0: commands that run when somebody comes through; only for holders of vystormportals.commands. */
    void commands(Player player,String id,int page) {
        Portal portal=plugin.portals().get(id);
        PortalExtras extras=plugin.extras();
        if(portal==null || extras==null || !plugin.canEdit(player,portal) || !player.hasPermission("vystormportals.commands")
                || !PortalSwitches.on(plugin.getConfig(),PortalSwitches.ENTRY_COMMANDS)) return;
        PortalExtras.Extra e=extras.of(id);
        List<Choice> rows=new ArrayList<>();
        if(e.commands().size()<PortalExtras.MAX_COMMANDS) for(boolean console:new boolean[]{true,false})
            rows.add(new Choice(lang.plain(player,console?"extras.add-console":"extras.add-player"),console?Material.COMMAND_BLOCK:Material.PLAYER_HEAD,()->
                    prompt(player,console?"extras.add-console-question":"extras.add-player-question","",line->{
                        if(!player.hasPermission("vystormportals.commands")) return;
                        PortalExtras.Extra now=extras.of(id);
                        try {
                            List<PortalExtras.Command> next=new ArrayList<>(now.commands()); next.add(new PortalExtras.Command(console,line));
                            saveExtra(player,id,new PortalExtras.Extra(now.destinations(),now.mode(),next));
                        } catch(IllegalArgumentException empty) { lang.send(player,"extras.command-empty"); }
                        commands(player,id,0);
                    },()->commands(player,id,page))));
        for(int i=0;i<e.commands().size();i++) {
            PortalExtras.Command c=e.commands().get(i);
            int index=i;
            rows.add(new Choice(lang.plain(player,"extras.remove-command","command",c.stored()),Material.SHEARS,()->{
                PortalExtras.Extra now=extras.of(id);
                if(index>=now.commands().size() || !now.commands().get(index).equals(c)) { commands(player,id,page); return; }
                List<PortalExtras.Command> next=new ArrayList<>(now.commands()); next.remove(index);
                saveExtra(player,id,new PortalExtras.Extra(now.destinations(),now.mode(),next));
                commands(player,id,page);
            }));
        }
        choices(player,lang.plain(player,"extras.commands-title","name",id),rows,page,()->detail(player,id));
    }

    private void saveExtra(Player player,String id,PortalExtras.Extra extra) {
        try { plugin.extras().set(id,extra); }
        catch(java.io.IOException failure) { plugin.say(player,"failed"); plugin.getLogger().warning("Cannot save portal-extras.yml: "+failure); }
    }

    void trips(Player player) {
        if(!plugin.tripsAvailable(player)) return;
        List<Choice> rows=new ArrayList<>();
        rows.add(new Choice(lang.plain(player,"qol.new-trip"),Material.WRITABLE_BOOK,()->stops(player,List.of())));
        for(PortalTrip trip:plugin.trips().saved(player))
            rows.add(new Choice(trip.id(),Material.MAP,()->route(player,trip)));
        rows.add(new Choice(lang.plain(player,"qol.cancel"),Material.BARRIER,()->tripCommand(player,"cancel")));
        choices(player,lang.plain(player,"qol.trips"),rows,0,()->plugin.run(player,"menu"));
    }

    private void tripCommand(Player player,String args) {
        if(plugin.tripsAvailable(player)) plugin.trips().command(player,args);
    }

    private void route(Player player,PortalTrip trip) {
        if(!plugin.tripsAvailable(player)) return;
        String preview=String.join(" → ",trip.stops());
        List<Choice> rows=List.of(new Choice(preview,Material.MAP,()->tripCommand(player,"show "+trip.id())),
                new Choice(lang.plain(player,"qol.start"),Material.COMPASS,()->{
                    tripCommand(player,"start "+trip.id());
                    if(plugin.trips().previewing(player,trip)) plugin.confirm(player,"qol.start",preview,()->{if(plugin.trips().previewing(player,trip)) tripCommand(player,"confirm");},()->tripCommand(player,"cancel"));
                }),new Choice(lang.plain(player,"qol.delete-trip"),Material.LAVA_BUCKET,()->plugin.confirm(player,"qol.delete-trip",trip.id()+" · "+preview,()->{
                    if(plugin.trips().saved(player).contains(trip)) tripCommand(player,"delete "+trip.id());
                    trips(player);
                },()->route(player,trip))));
        choices(player,trip.id(),rows,0,()->trips(player));
    }

    private void stops(Player player,List<String> stops) {
        if(!plugin.tripsAvailable(player)) return;
        List<Choice> rows=new ArrayList<>();
        if(stops.size()>=2) rows.add(new Choice(lang.plain(player,"qol.save"),Material.WRITABLE_BOOK,()->
                prompt(player,"qol.new-trip","",name->{
                    if(name.matches("[a-zA-Z0-9_-]{1,24}")) tripCommand(player,"save "+name+" "+String.join(" ",stops));
                    else plugin.say(player,"trip-usage");
                    trips(player);
                },()->stops(player,stops))));
        if(stops.size()<8) for(String id:plugin.trips().suggest(player,new String[]{"save","route",""})) {
            if(!stops.contains(id)) rows.add(new Choice(id,Material.ENDER_EYE,()->{
                List<String> next=new ArrayList<>(stops);next.add(id);stops(player,List.copyOf(next));
            }));
        }
        choices(player,lang.plain(player,"qol.stops")+" "+String.join(" → ",stops),rows,0,
                ()->{if(stops.isEmpty()) trips(player);else stops(player,stops.subList(0,stops.size()-1));});
    }

    private void prompt(Player player,String key,String value,Consumer<String> done,Runnable back) {
        plugin.core().dialogs().prompt(plugin.owner,player,lang.ref(key),lang.ref(key),value,done,back,Player::isOnline);
    }

    void rename(Player player,String id) {
        prompt(player,"qol.rename",id,name->{plugin.run(player,"rename",id,name.strip());overview(player,0);},()->detail(player,id));
    }

    void create(Player player) {
        if(plugin.creatingFlat(player)) create(player,3,3);
        else dimensions(player,3,3);
    }

    private void dimensions(Player player,int width,int height) {
        List<Choice> fields=new ArrayList<>();
        for(boolean horizontal:List.of(true,false)) {
            String label=lang.plain(player,horizontal?"qol.width":"qol.height","value",horizontal?width:height);
            fields.add(new Choice(label,Material.REPEATER,()->{
                List<Choice> sizes=java.util.stream.IntStream.rangeClosed(2,8).mapToObj(value->
                        new Choice(Integer.toString(value),Material.REPEATER,()->dimensions(player,horizontal?value:width,horizontal?height:value))).toList();
                choices(player,label,sizes,0,()->dimensions(player,width,height));
            }));
        }
        fields.add(new Choice(lang.plain(player,"menu.create"),Material.NETHER_STAR,()->create(player,width,height)));
        choices(player,lang.plain(player,"menu.create-title"),fields,0,()->plugin.run(player,"menu"));
    }

    private void create(Player player,int width,int height) {
        player.closeInventory();
        try {
            Vystorm.vystorm_core.compat.dialog.DialogInterface dialogs=plugin.core().dialogs();
            dialogs.prompt(plugin.owner,player,lang.ref("menu.create-title"),lang.ref("menu.create-question"),"",
                    name->plugin.run(player,"create",name.strip().replace(' ','-'),Integer.toString(width),Integer.toString(height)),()->{},Player::isOnline);
        } catch(RuntimeException | LinkageError noDialogs) { lang.send(player,"menu.create-fallback"); }
    }

    private ItemStack icon(Player player,Portal portal,String loreKey) {
        World world=plugin.getServer().getWorld(portal.frame().world());
        Object[] info=PortalsPlugin.info(portal,world==null?"?":world.getName(),plugin.playerName(portal.owner()));
        Material material=portal.paused()?Material.REDSTONE_BLOCK:portal.target()==null?Material.ENDER_PEARL:Material.ENDER_EYE;
        return MenuItems.item(plugin.core().compat().platform(),lang,player,material,"menu.portal",loreKey,"name",info[0],"world",info[1],"position",info[2],"size",info[3],
                "access",lang.plain(player,portal.publicAccess()?"menu.public":"menu.private"),"warmup",info[5],"target",info[6],"owner",info[7],"status",lang.plain(player,portal.paused()?"menu.paused":"menu.open"));
    }

    private Inventory inventory(Player player,int size,String title,Map<Integer,Consumer<ClickType>> actions) {
        return plugin.core().gui().createInventory(plugin.owner,null,player.getUniqueId(),size,title,new GuiCallbacks() {
            @Override public void click(InventoryClickEvent event) {
                event.setCancelled(true);
                if(event.getRawSlot()<0 || event.getRawSlot()>=size) return;
                Consumer<ClickType> action=actions.get(event.getRawSlot());
                ClickType click=event.getClick();
                if(action!=null) Regions.or(plugin.regions()).nextFor(player,()->{ if(player.isOnline()) action.accept(click); });
            }
        });
    }
    @FunctionalInterface private interface PageOpener { void open(Player player,int page); }
}
