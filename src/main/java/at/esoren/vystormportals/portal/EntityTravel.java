package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.internal.PortalGeometry;
import at.esoren.vystormportals.portal.internal.PortalShapes;
import at.esoren.vystormportals.travel.GateCompany;
import at.esoren.vystormportals.travel.GateEntities;
import at.esoren.vystormportals.travel.TravelGates;
import at.esoren.vystormportals.travel.internal.GateRules;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Non-player entities (items, projectiles, mobs, vehicles, TNT) crossing a public manual portal arrive at the linked
 * portal with their momentum rotated like a player's. Only loaded destinations; nothing is force-loaded here. Internal, not API. */
public final class EntityTravel {
    /** Internal, not API. */
    public record Options(boolean enabled,boolean objects,boolean projectiles,boolean mobs,boolean vehicles,int perTick) {
        /** Internal, not API. */
        public static Options read(ConfigurationSection c) {
            return new Options(c.getBoolean("entity-travel.enabled",true),c.getBoolean("entity-travel.objects",true),
                    c.getBoolean("entity-travel.projectiles",true),c.getBoolean("entity-travel.mobs",true),
                    c.getBoolean("entity-travel.vehicles",true),Math.clamp(c.getInt("entity-travel.max-per-tick",16),1,256));
        }
    }
    /** Internal, not API. */
    public enum Kind { OBJECT, PROJECTILE, MOB, VEHICLE }
    /** Exit point and momentum at the destination. */
    record Exit(Point3 position,Point3 velocity,Point3 facing) {}
    private record Seen(UUID world,Point3 at) {}
    private final PortalsPlugin plugin;
    private final Options options;
    // Folia (2026-12): every portal is looked at on its region's thread; the positions seen in one tick are read in
    // the next, the maps are shared
    private volatile Map<UUID,Seen> previous=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID,Long> cooldown=new java.util.concurrent.ConcurrentHashMap<>();
    /** 1.29.0: a mob that hunted {@code player} when he went through {@code portal}; it may follow until {@code until}. */
    private record Chase(String portal,UUID player,long until,boolean hunts) {}
    private final Map<UUID,Chase> chases=new java.util.concurrent.ConcurrentHashMap<>();
    static final double HUNT_RANGE=24;
    static final int CHASE_TICKS=600;

    /** The mobs that hunt the player now (before he travels); empty with entity travel or mob travel off. */
    List<Mob> hunters(Player player) {
        return options.enabled() && options.mobs() ? GateCompany.following(player,HUNT_RANGE) : List.of();
    }
    /** The animals the player holds on a lead (they arrive with him); empty with entity travel or mob travel off. */
    List<LivingEntity> leashed(Player player) {
        return options.enabled() && options.mobs() ? GateCompany.leashed(player,12) : List.of();
    }
    /**
     * The player went through {@code portal}: these mobs are led to it and may follow him, also through a private
     * portal, and hunt him again on the other side.
     */
    void chase(List<Mob> hunters,Player player,Portal portal,long tick) {
        for(Mob mob:hunters)chases.put(mob.getUniqueId(),new Chase(portal.id(),player.getUniqueId(),tick+CHASE_TICKS,player.equals(mob.getTarget())));
    }
    private boolean chased(Portal portal) {
        if(chases.isEmpty())return false;
        for(Chase c:chases.values())if(c.portal().equals(portal.id()))return true;
        return false;
    }
    /**
     * Leads the hunters of somebody who used this portal to it (Paper's pathfinder); without one (Spigot) a hunter
     * within {@link TravelGates#FOLLOW_NEAR} blocks of the portal follows through it after its walking time.
     */
    private void lead(Portal portal,Portal destination,World world,long tick,Map<UUID,Seen> previous) {
        List<Mob> follow=new ArrayList<>(),elsewhere=new ArrayList<>();
        for(var e:chases.entrySet()) {
            if(!e.getValue().portal().equals(portal.id()) || !(Bukkit.getEntity(e.getKey()) instanceof Mob mob) || mob.isDead() || !mob.getWorld().equals(world))continue;
            // Folia (2026-12): a hunter in another region is led on its own thread (never on Paper)
            if(!regions().owns(mob)){elsewhere.add(mob);continue;}
            if(follows(mob,e.getValue(),portal,world,tick))follow.add(mob);
        }
        for(Mob mob:follow)lead(mob,portal,destination,tick,previous);   // send() takes the chase off the list
        for(Mob mob:elsewhere)regions().with(mob,()->{
            Chase chase=chases.get(mob.getUniqueId());
            if(chase!=null && chase.portal().equals(portal.id()) && !mob.isDead() && mob.getWorld().equals(world) && follows(mob,chase,portal,world,tick))lead(mob,portal,destination,tick,previous);
        });
    }
    /** Walks the hunter to the portal; true when it goes through now (it cannot walk, or it is near and had its time). */
    private boolean follows(Mob mob,Chase chase,Portal portal,World world,long tick) {
        Location at=mob.getLocation();
        Point3 goal=portal.flat()?portal.frame().origin():PortalGeometry.oriented(portal.frame(),new Point3(at.getX(),at.getY(),at.getZ())).global(new Point3(0,0,-.7));
        Location target=new Location(world,goal.x(),portal.frame().origin().y(),goal.z());
        double away=at.distance(target); if(away>HUNT_RANGE+8)return false;   // a mob that lost the trail far away does not walk to the portal
        return !(GateCompany.walk(mob,target) || away>GateEntities.FOLLOW_NEAR || tick-(chase.until()-CHASE_TICKS)<GateRules.followTicks(away));
    }
    private void lead(Mob mob,Portal portal,Portal destination,long tick,Map<UUID,Seen> previous) {
        Location at=mob.getLocation();
        Point3 from=new Point3(at.getX(),at.getY(),at.getZ());
        if(send(mob,portal,destination,PortalGeometry.oriented(portal.frame(),from),from,tick))previous.remove(mob.getUniqueId());
    }
    private Regions regions(){return Regions.or(plugin.regions());}
    EntityTravel(PortalsPlugin plugin,Options options){this.plugin=plugin;this.options=options;}

    /** Which travel group an entity belongs to, or null when it never travels by itself. Internal, not API. */
    public static Kind kind(Entity entity) {
        if(entity instanceof Player || entity instanceof FishHook || entity instanceof EnderDragon || entity instanceof Wither
                || entity instanceof EnderDragonPart || entity instanceof ComplexEntityPart)return null;
        if(entity instanceof Item || entity instanceof ExperienceOrb || entity instanceof TNTPrimed || entity instanceof FallingBlock)return Kind.OBJECT;
        if(entity instanceof Projectile)return Kind.PROJECTILE;
        if(entity instanceof Vehicle && !(entity instanceof LivingEntity))return Kind.VEHICLE;
        if(entity instanceof Mob)return Kind.MOB;
        return null;
    }
    boolean allows(Kind kind) {
        return kind!=null && switch(kind) {
            case OBJECT -> options.objects(); case PROJECTILE -> options.projectiles();
            case MOB -> options.mobs(); case VEHICLE -> options.vehicles();
        };
    }

    /** Same mapping as player travel: mirrored across the aperture, kept inside the destination frame. */
    static Exit exit(ViewFrame entry,ViewFrame exit,Point3 from,Point3 velocity,double entityHeight) {
        Point3 local=entry.local(from);
        double top=Math.max(.05,exit.height()-entityHeight);
        double x=Math.clamp(-local.x(),-exit.halfWidth()+.2,exit.halfWidth()-.2);
        Point3 position=exit.global(new Point3(x,Math.clamp(local.y(),.05,top),.6));
        Point3 moved=entry.directionTo(exit,velocity);
        Point3 facing=entry.directionTo(exit,new Point3(0,0,1));
        return new Exit(position,moved,facing);
    }

    void tick(long tick,Collection<Portal> portals) {
        if(!options.enabled())return;
        Map<UUID,Seen> previous=this.previous;
        Map<UUID,Seen> next=new java.util.concurrent.ConcurrentHashMap<>();
        this.previous=next;   // read by the next tick (Paper: as before, once this loop is done)
        java.util.concurrent.atomic.AtomicInteger moved=new java.util.concurrent.atomic.AtomicInteger();
        for(Portal portal:portals) {
            Portal destination=plugin.destination(portal);
            if(!plugin.routeOpen(portal,destination) || !plugin.active(portal) || !plugin.reachable(destination))continue;
            // a private portal lets only the mobs through that hunt somebody who just used it
            boolean open=portal.publicAccess() && destination.publicAccess(),chased=chased(portal);
            if(!open && !chased)continue;
            World world=Bukkit.getWorld(portal.frame().world());
            Point3 origin=portal.frame().origin();
            if(world==null || !world.isChunkLoaded((int)Math.floor(origin.x())>>4,(int)Math.floor(origin.z())>>4))continue;
            // Folia (2026-12): the entities at each portal are looked at on its region's thread (at once on Paper)
            regions().at(PortalFrames.place(world,portal),()->portal(portal,destination,world,open,chased,previous,next,moved,tick));
        }
        if(tick%200==0){cooldown.entrySet().removeIf(e->tick>=e.getValue());chases.values().removeIf(c->tick>=c.until());}
    }
    /** The entities at one portal, on the thread of its region. */
    private void portal(Portal portal,Portal destination,World world,boolean open,boolean chased,Map<UUID,Seen> previous,Map<UUID,Seen> next,
            java.util.concurrent.atomic.AtomicInteger moved,long tick) {
        {
            Point3 origin=portal.frame().origin();
            if(chased && tick%10==0)lead(portal,destination,world,tick,previous);
            double reach=Math.max(portal.frame().halfWidth(),portal.frame().height())+2;
            BoundingBox box=BoundingBox.of(new Vector(origin.x(),origin.y()+portal.frame().height()/2,origin.z()),reach,reach,reach);
            for(Entity entity:world.getNearbyEntities(box)) {
                Kind kind=kind(entity);
                if ((entity instanceof TNTPrimed || entity instanceof FallingBlock) && !PortalSwitches.on(plugin.getConfig(), "entity-travel.tnt-and-falling-blocks")) continue;
                if(!allows(kind) || entity.isDead() || entity.isInsideVehicle() || !entity.getPassengers().isEmpty() || GateCompany.leashed(entity))continue;
                if(!open && !follows(entity,portal))continue;
                Location at=entity.getLocation();
                Point3 now=new Point3(at.getX(),at.getY(),at.getZ());
                Seen before=previous.get(entity.getUniqueId());
                next.put(entity.getUniqueId(),new Seen(world.getUID(),now));
                if(before==null || !before.world().equals(world.getUID()) || tick<cooldown.getOrDefault(entity.getUniqueId(),0L))continue;
                ViewFrame entry=PortalGeometry.oriented(portal.frame(),before.at());
                if(!PortalShapes.crosses(portal,before.at(),now,entity.getWidth()/2,entity.getHeight()))continue;
                if(moved.get()>=options.perTick())continue;
                if (!plugin.flags.allowed(PortalFlags.Key.ENTITIES, null, PortalFlags.origin(world, portal.frame()), false)) continue;
                if(send(entity,portal,destination,entry,before.at(),tick)){moved.incrementAndGet();next.remove(entity.getUniqueId());}
            }
        }
    }
    private boolean follows(Entity entity,Portal portal) {
        Chase chase=chases.get(entity.getUniqueId());
        return chase!=null && chase.portal().equals(portal.id());
    }
    /** The mob arrived: it hunts its player again when he is there. */
    private void resume(Entity arrived,UUID id) {
        Chase chase=chases.remove(id);
        if(chase==null || !chase.hunts() || !(arrived instanceof Mob mob))return;   // a following animal or pet does not attack
        Player prey=Bukkit.getPlayer(chase.player());
        if(prey!=null && prey.getWorld().equals(mob.getWorld()) && regions().owns(prey) && !prey.isDead() && prey.getGameMode()!=GameMode.CREATIVE && prey.getGameMode()!=GameMode.SPECTATOR)mob.setTarget(prey);
    }

    private boolean send(Entity entity,Portal portal,Portal destination,ViewFrame entry,Point3 from,long tick) {
        World target=Bukkit.getWorld(destination.frame().world());
        if(target==null)return false;
        if(portal.flat() || destination.flat()) return sendFlat(entity,portal,destination,from,target,tick);
        ViewFrame exitFrame=entry.quarterTurns()==portal.frame().quarterTurns()?destination.frame():PortalGeometry.reverse(destination.frame());
        Vector v=entity.getVelocity();
        Exit exit=exit(entry,exitFrame,from,new Point3(v.getX(),v.getY(),v.getZ()),entity.getHeight());
        Point3 p=exit.position();
        if(!target.isChunkLoaded((int)Math.floor(p.x())>>4,(int)Math.floor(p.z())>>4) || !target.getWorldBorder().isInside(new Location(target,p.x(),p.y(),p.z())))return false;
        Location location=new Location(target,p.x(),p.y(),p.z());
        location.setDirection(new Vector(exit.facing().x(),exit.facing().y(),exit.facing().z()));
        if(!(entity instanceof Projectile)) {
            // Keep mobs and objects facing their own way, only rotated by the portal turn.
            Point3 look=entry.directionTo(exitFrame,toPoint(entity.getLocation().getDirection()));
            location.setDirection(new Vector(look.x(),look.y(),look.z()));
        }
        UUID id=entity.getUniqueId();
        Vector velocity=new Vector(exit.velocity().x(),exit.velocity().y(),exit.velocity().z());
        return regions().teleport(entity,location,moved->{
            if(!moved)return;
            cooldown.put(id,tick+20);
            // Cross-world teleports can replace the entity instance; look it up again.
            Entity arrived=Bukkit.getEntity(id);
            (arrived==null?entity:arrived).setVelocity(velocity);
            if(arrived!=null)arrived.setFallDistance(0);
            resume(arrived==null?entity:arrived,id);
            target.spawnParticle(Particle.REVERSE_PORTAL,location,6,.15,.15,.15,.02);
        });
    }
    /**
     * 1.28.0: into or out of a flat portal an entity comes out where a player would (PortalShapes.exits; the place
     * must be loaded, free and on a floor) and loses its momentum, so items dropped into a floor portal
     * lie beside the other end and never fall back and forth.
     */
    private boolean sendFlat(Entity entity,Portal portal,Portal destination,Point3 from,World target,long tick) {
        double height=Math.max(.25,entity.getHeight());
        float yaw=entity.getLocation().getYaw();
        // Folia (2026-12): the place is read on the destination's region thread (at once on Paper)
        return regions().via(PortalFrames.place(target,destination),entity,
                ()->PortalShapes.exits(portal,destination,from,yaw,height,(p,h)->free(target,p,h)),
                exits->!exits.isEmpty() && sendFlat(entity,exits.getFirst(),target,tick));
    }
    private boolean sendFlat(Entity entity,PortalShapes.Exit exit,World target,long tick) {
        Location location=new Location(target,exit.position().x(),exit.position().y(),exit.position().z(),exit.yaw(),0);
        UUID id=entity.getUniqueId();
        return regions().teleport(entity,location,moved->{
            if(!moved)return;
            cooldown.put(id,tick+20);
            Entity arrived=Bukkit.getEntity(id);
            Entity now=arrived==null?entity:arrived;
            now.setVelocity(new Vector());
            now.setFallDistance(0);
            resume(now,id);
            target.spawnParticle(Particle.REVERSE_PORTAL,location,6,.15,.15,.15,.02);
        });
    }
    private static boolean free(World world,Point3 p,double height) {
        int x=(int)Math.floor(p.x()),z=(int)Math.floor(p.z());
        if(!world.isChunkLoaded(x>>4,z>>4) || p.y()<world.getMinHeight() || p.y()+height>=world.getMaxHeight())return false;
        if(!world.getWorldBorder().isInside(new Location(world,p.x(),p.y(),p.z())))return false;
        for(int y=(int)Math.floor(p.y());y<=(int)Math.floor(p.y()+height);y++)if(!world.getBlockAt(x,y,z).isPassable())return false;
        return world.getBlockAt(x,(int)Math.floor(p.y())-1,z).getType().isSolid();
    }
    private static Point3 toPoint(Vector v){return new Point3(v.getX(),v.getY(),v.getZ());}
    /** An entity that came along with a player (on his lead): it does not travel back at once. */
    void arrived(UUID id,long tick){cooldown.put(id,tick+40);}
    void close(){previous.clear();cooldown.clear();chases.clear();}
}
