package at.esoren.vystormportals.ui;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.portal.storage.PortalExtras;
import at.esoren.vystormportals.trips.PortalTrip;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import at.esoren.vystormportals.ui.PortalMenu.*;

/**
 * The list pages one {@link PortalMenu} opens for a portal: worlds, trusted players, destinations, commands and
 * trip routes with their stops. Server thread only.
 */
final class PortalMenuLists {
    private final PortalMenu owner;

    PortalMenuLists(PortalMenu owner) { this.owner = owner; }

    /** Internal, not API. */
    void worlds(Player player, org.bukkit.World source) {
        if (!player.hasPermission("vystormportals.admin")) return;
        List<Choice> rows = new ArrayList<>();
        for (org.bukkit.World world : owner.plugin.getServer().getWorlds()) {
            String key = switch (world.getEnvironment()) {
                case NORMAL -> "overworld"; case NETHER -> "nether"; case THE_END -> "end"; default -> null;
            };
            if (key == null || source != null && (world.getEnvironment() == source.getEnvironment()
                    || source.getEnvironment() != org.bukkit.World.Environment.NORMAL && !key.equals("overworld"))) continue;
            rows.add(new Choice(world.getName(),Material.COMPASS,() -> {
                if (source == null) worlds(player,world);
                else if (player.hasPermission("vystormportals.admin")) {
                    var path = owner.plugin.getDataFolder().toPath().resolve("config.yml");
                    try {
                        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
                        yaml.load(path.toFile());
                        yaml.set("world-links." + source.getUID() + "." + key,world.getName());
                        owner.plugin.core().data().files().write(path,yaml);
                        owner.plugin.reloadSettings();
                        player.sendMessage(source.getName() + " → " + world.getName());
                    } catch (Exception failure) { owner.plugin.say(player,"failed"); owner.plugin.getLogger().warning("Cannot save world mapping: " + failure); }
                }
            }));
        }
        owner.choices(player, source == null ? "🌐 →" : source.getName() + " →",rows,0,() -> owner.open(player));
    }

    void trusted(Player player,String id,int page) {
        Portal portal=owner.plugin.portals().get(id);
        if(portal==null || !owner.plugin.canEdit(player,portal) || !owner.plugin.trust().enabled()) return;
        List<Choice> rows=new ArrayList<>();
        rows.add(new Choice(owner.lang.plain(player,"qol.add"),Material.PLAYER_HEAD,()->{
            List<Choice> candidates=owner.plugin.getServer().getOnlinePlayers().stream()
                    .filter(p->!p.getUniqueId().equals(portal.owner()) && !portal.trusted().contains(p.getUniqueId()))
                    .sorted(Comparator.comparing(Player::getName)).map(p->new Choice(p.getName(),Material.PLAYER_HEAD,()->{
                        owner.plugin.run(player,"trust",id,p.getName());trusted(player,id,0);
                    })).toList();
            owner.choices(player,owner.lang.plain(player,"qol.add"),candidates,0,()->trusted(player,id,0));
        }));
        portal.trusted().stream().sorted(Comparator.comparing(owner.plugin::playerName)).forEach(uuid->rows.add(
                new Choice(owner.lang.plain(player,"qol.revoke","name",owner.plugin.playerName(uuid)),Material.SHEARS,()->{
                    owner.plugin.run(player,"untrust",id,uuid.toString());trusted(player,id,page);
                })));
        owner.choices(player,owner.lang.plain(player,"qol.trusted"),rows,page,()->owner.detail(player,id));
    }

    /** 1.33.0: more destinations of a portal (besides its link) and how one is picked; every change is saved at once. */
    void destinations(Player player,String id,int page) {
        Portal portal=owner.plugin.portals().get(id);
        PortalExtras extras=owner.plugin.extras();
        if(portal==null || extras==null || !owner.plugin.canEdit(player,portal) || !PortalSwitches.on(owner.plugin.getConfig(),PortalSwitches.MORE_DESTINATIONS)) return;
        PortalExtras.Extra e=extras.of(id);
        List<Choice> rows=new ArrayList<>();
        String mode=owner.lang.plain(player,"extras.mode-"+e.mode().name().toLowerCase(Locale.ROOT));
        rows.add(new Choice(owner.lang.plain(player,"extras.mode","mode",mode),Material.COMPARATOR,()->{
            saveExtra(player,id,new PortalExtras.Extra(e.destinations(),e.mode()==PortalExtras.Mode.RANDOM?PortalExtras.Mode.ROTATE:PortalExtras.Mode.RANDOM,e.commands()));
            destinations(player,id,page);
        }));
        if(portal.target()==null) rows.add(new Choice(owner.lang.plain(player,"extras.needs-link"),Material.LEAD,()->owner.linkPicker(player,id,0)));
        if(e.destinations().size()<PortalExtras.MAX_DESTINATIONS) rows.add(new Choice(owner.lang.plain(player,"extras.add-destination"),Material.LIME_DYE,()->{
            List<Choice> candidates=owner.plugin.portals().values().stream()
                    .filter(p->!p.id().equals(id) && !p.id().equals(portal.target()) && !e.destinations().contains(p.id()) && owner.plugin.canEdit(player,p))
                    .sorted(Comparator.comparing(Portal::id)).map(p->new Choice(p.id(),Material.ENDER_PEARL,()->{
                        PortalExtras.Extra now=extras.of(id);
                        List<String> next=new ArrayList<>(now.destinations()); next.add(p.id());
                        saveExtra(player,id,new PortalExtras.Extra(next,now.mode(),now.commands()));
                        destinations(player,id,0);
                    })).toList();
            owner.choices(player,owner.lang.plain(player,"extras.add-destination"),candidates,0,()->destinations(player,id,page));
        }));
        if(portal.target()!=null) rows.add(new Choice(owner.lang.plain(player,"extras.link","name",portal.target()),Material.ENDER_EYE,()->{}));
        for(String d:e.destinations()) rows.add(new Choice(owner.lang.plain(player,"extras.remove-destination","name",d),Material.SHEARS,()->{
            PortalExtras.Extra now=extras.of(id);
            saveExtra(player,id,new PortalExtras.Extra(now.destinations().stream().filter(x->!x.equals(d)).toList(),now.mode(),now.commands()));
            destinations(player,id,page);
        }));
        owner.choices(player,owner.lang.plain(player,"extras.destinations-title","name",id),rows,page,()->owner.detail(player,id));
    }

    /** 1.33.0: commands that run when somebody comes through; only for holders of vystormportals.commands. */
    void commands(Player player,String id,int page) {
        Portal portal=owner.plugin.portals().get(id);
        PortalExtras extras=owner.plugin.extras();
        if(portal==null || extras==null || !owner.plugin.canEdit(player,portal) || !player.hasPermission("vystormportals.commands")
                || !PortalSwitches.on(owner.plugin.getConfig(),PortalSwitches.ENTRY_COMMANDS)) return;
        PortalExtras.Extra e=extras.of(id);
        List<Choice> rows=new ArrayList<>();
        if(e.commands().size()<PortalExtras.MAX_COMMANDS) for(boolean console:new boolean[]{true,false})
            rows.add(new Choice(owner.lang.plain(player,console?"extras.add-console":"extras.add-player"),console?Material.COMMAND_BLOCK:Material.PLAYER_HEAD,()->
                    owner.prompt(player,console?"extras.add-console-question":"extras.add-player-question","",line->{
                        if(!player.hasPermission("vystormportals.commands")) return;
                        PortalExtras.Extra now=extras.of(id);
                        try {
                            List<PortalExtras.Command> next=new ArrayList<>(now.commands()); next.add(new PortalExtras.Command(console,line));
                            saveExtra(player,id,new PortalExtras.Extra(now.destinations(),now.mode(),next));
                        } catch(IllegalArgumentException empty) { owner.lang.send(player,"extras.command-empty"); }
                        commands(player,id,0);
                    },()->commands(player,id,page))));
        for(int i=0;i<e.commands().size();i++) {
            PortalExtras.Command c=e.commands().get(i);
            int index=i;
            rows.add(new Choice(owner.lang.plain(player,"extras.remove-command","command",c.stored()),Material.SHEARS,()->{
                PortalExtras.Extra now=extras.of(id);
                if(index>=now.commands().size() || !now.commands().get(index).equals(c)) { commands(player,id,page); return; }
                List<PortalExtras.Command> next=new ArrayList<>(now.commands()); next.remove(index);
                saveExtra(player,id,new PortalExtras.Extra(now.destinations(),now.mode(),next));
                commands(player,id,page);
            }));
        }
        owner.choices(player,owner.lang.plain(player,"extras.commands-title","name",id),rows,page,()->owner.detail(player,id));
    }

    void saveExtra(Player player,String id,PortalExtras.Extra extra) {
        try { owner.plugin.extras().set(id,extra); }
        catch(java.io.IOException failure) { owner.plugin.say(player,"failed"); owner.plugin.getLogger().warning("Cannot save portal-extras.yml: "+failure); }
    }

    /** Internal, not API. */
    void trips(Player player) {
        if(!owner.plugin.tripsAvailable(player)) return;
        List<Choice> rows=new ArrayList<>();
        rows.add(new Choice(owner.lang.plain(player,"qol.new-trip"),Material.WRITABLE_BOOK,()->stops(player,List.of())));
        for(PortalTrip trip:owner.plugin.trips().saved(player))
            rows.add(new Choice(trip.id(),Material.MAP,()->route(player,trip)));
        rows.add(new Choice(owner.lang.plain(player,"qol.cancel"),Material.BARRIER,()->tripCommand(player,"cancel")));
        owner.choices(player,owner.lang.plain(player,"qol.trips"),rows,0,()->owner.plugin.run(player,"menu"));
    }

    void tripCommand(Player player,String args) {
        if(owner.plugin.tripsAvailable(player)) owner.plugin.trips().command(player,args);
    }

    void route(Player player,PortalTrip trip) {
        if(!owner.plugin.tripsAvailable(player)) return;
        String preview=String.join(" → ",trip.stops());
        List<Choice> rows=List.of(new Choice(preview,Material.MAP,()->tripCommand(player,"show "+trip.id())),
                new Choice(owner.lang.plain(player,"qol.start"),Material.COMPASS,()->{
                    tripCommand(player,"start "+trip.id());
                    if(owner.plugin.trips().previewing(player,trip)) owner.plugin.confirm(player,"qol.start",preview,()->{if(owner.plugin.trips().previewing(player,trip)) tripCommand(player,"confirm");},()->tripCommand(player,"cancel"));
                }),new Choice(owner.lang.plain(player,"qol.delete-trip"),Material.LAVA_BUCKET,()->owner.plugin.confirm(player,"qol.delete-trip",trip.id()+" · "+preview,()->{
                    if(owner.plugin.trips().saved(player).contains(trip)) tripCommand(player,"delete "+trip.id());
                    trips(player);
                },()->route(player,trip))));
        owner.choices(player,trip.id(),rows,0,()->trips(player));
    }

    void stops(Player player,List<String> stops) {
        if(!owner.plugin.tripsAvailable(player)) return;
        List<Choice> rows=new ArrayList<>();
        if(stops.size()>=2) rows.add(new Choice(owner.lang.plain(player,"qol.save"),Material.WRITABLE_BOOK,()->
                owner.prompt(player,"qol.new-trip","",name->{
                    if(name.matches("[a-zA-Z0-9_-]{1,24}")) tripCommand(player,"save "+name+" "+String.join(" ",stops));
                    else owner.plugin.say(player,"trip-usage");
                    trips(player);
                },()->stops(player,stops))));
        if(stops.size()<8) for(String id:owner.plugin.trips().suggest(player,new String[]{"save","route",""})) {
            if(!stops.contains(id)) rows.add(new Choice(id,Material.ENDER_EYE,()->{
                List<String> next=new ArrayList<>(stops);next.add(id);stops(player,List.copyOf(next));
            }));
        }
        owner.choices(player,owner.lang.plain(player,"qol.stops")+" "+String.join(" → ",stops),rows,0,
                ()->{if(stops.isEmpty()) trips(player);else stops(player,stops.subList(0,stops.size()-1));});
    }

}
