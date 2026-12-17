package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.portal.EntityTravel;
import at.esoren.vystormportals.portal.Regions;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Who comes along when a player walks through a portal (1.29.0): the mobs that hunt him (they are led to the portal
 * and follow) and the animals he holds on a lead (they arrive with him). Walking a mob to a place uses Paper's
 * pathfinder, looked up by reflection: Spigot has none, there mobs only come through when they reach the portal by
 * themselves. Server thread. Internal, not API. */
public final class GateCompany {
    private GateCompany() {}

    /** Mobs within {@code range} blocks whose attack target is this player. */
    static List<Mob> hunters(Player player, double range) {
        List<Mob> out = new ArrayList<>();
        for (Entity entity : player.getNearbyEntities(range, range, range)) {
            if (entity instanceof Mob mob && !mob.isDead() && EntityTravel.kind(mob) != null && player.equals(mob.getTarget())) out.add(mob);
        }
        return out;
    }

    /**
     * Who follows the player through a portal (1.29.0): the mobs that hunt him and the animals that follow him, that
     * is animals within 10 blocks while he holds their food and his own tamed wolves, cats and parrots that are not
     * sitting. Leashed animals are not in it (they come along with him at once). Internal, not API. */
    public static List<Mob> following(Player player, double range) {
        List<Mob> out = new ArrayList<>();
        for (Entity entity : player.getNearbyEntities(range, range, range)) {
            if (!(entity instanceof Mob mob) || mob.isDead() || EntityTravel.kind(mob) == null || leashed(mob)) continue;
            if (player.equals(mob.getTarget()) || follows(mob, player)) out.add(mob);
        }
        return out;
    }

    /** Whether this animal follows the player now: his pet that is not sitting, or he holds its food close by. */
    static boolean follows(Mob mob, Player player) {
        try {
            if (mob instanceof org.bukkit.entity.Tameable tame && mob instanceof org.bukkit.entity.Sittable sit) {
                return tame.isTamed() && tame.getOwner() != null && player.getUniqueId().equals(tame.getOwner().getUniqueId()) && !sit.isSitting();
            }
            if (!(mob instanceof org.bukkit.entity.Animals animal) || mob.getLocation().distanceSquared(player.getLocation()) > 10 * 10) return false;
            org.bukkit.inventory.PlayerInventory hands = player.getInventory();
            return food(animal, hands.getItemInMainHand()) || food(animal, hands.getItemInOffHand());
        } catch (RuntimeException | LinkageError unknown) { return false; }
    }

    private static boolean food(org.bukkit.entity.Animals animal, org.bukkit.inventory.ItemStack item) {
        return item != null && !item.getType().isAir() && animal.isBreedItem(item);
    }

    /** Animals and other mobs within {@code range} blocks that this player holds on a lead. Internal, not API. */
    public static List<LivingEntity> leashed(Player player, double range) {
        List<LivingEntity> out = new ArrayList<>();
        for (Entity entity : player.getNearbyEntities(range, range, range)) {
            if (!(entity instanceof LivingEntity living) || living instanceof Player || living.isDead() || !living.isLeashed()) continue;
            try { if (player.equals(living.getLeashHolder())) out.add(living); }
            catch (IllegalStateException notLeashed) { /* the lead broke this tick */ }
        }
        return out;
    }

    /**
     * Brings the led animals to the player's arrival place and puts them on his lead again; returns the ids of those
     * that arrived (the caller keeps them from walking straight back through the portal they now stand in).
     */
    static List<java.util.UUID> bring(List<LivingEntity> leashed, Player player, Location arrival) {
        List<java.util.UUID> arrivedIds = new ArrayList<>();
        bring(Regions.NONE, leashed, player, arrival, arrivedIds::add);
        return arrivedIds;
    }

    /**
     * {@link #bring(List, Player, Location)} through {@link Regions} (Folia 2026-12): each animal is handled on its own
     * thread and teleported asynchronously, {@code arrived} gets its id once it is there. On Paper all of it happens at
     * once, in the same order as before. Internal, not API. */
    public static void bring(Regions regions, List<LivingEntity> leashed, Player player, Location arrival, java.util.function.Consumer<java.util.UUID> arrived) {
        for (LivingEntity living : leashed) regions.with(living, () -> {
            try {
                java.util.UUID id = living.getUniqueId();
                living.setLeashHolder(null);   // a lead that spans the trip would snap and drop
                regions.teleport(living, arrival, moved -> {
                    try {
                        if (!moved) { living.setLeashHolder(player); return; }
                        Entity there = org.bukkit.Bukkit.getEntity(id);
                        LivingEntity now = there instanceof LivingEntity l ? l : living;
                        now.setFallDistance(0);
                        now.setLeashHolder(player);
                        arrived.accept(id);
                    } catch (RuntimeException failure) { /* an animal that cannot travel stays where it is */ }
                });
            } catch (RuntimeException failure) { /* an animal that cannot travel stays where it is */ }
        });
    }

    /** A leashed animal never travels alone: it comes along with whoever holds its lead (a lead over a trip would snap). Internal, not API. */
    public static boolean leashed(Entity entity) {
        try { return entity instanceof LivingEntity living && living.isLeashed(); }
        catch (RuntimeException unknown) { return false; }
    }

    /**
     * Whether a mob is fighting somebody near {@code centre}: its target is a living entity in the same world within
     * {@code range} blocks. Such a mob stays; a mob whose target went through the portal is far from it and follows.
     */
    static boolean fightsHere(Entity entity, Location centre, double range) {
        if (!(entity instanceof Mob mob)) return false;
        LivingEntity target = mob.getTarget();
        return target != null && !target.isDead() && target.getWorld().equals(centre.getWorld()) && target.getLocation().distanceSquared(centre) <= range * range;
    }

    private static Method pathfinder, moveTo;
    private static boolean looked;

    /** Whether mobs can be led to a place on this server (Paper and its forks). */
    static boolean canWalk() {
        if (!looked) {
            looked = true;
            try {
                pathfinder = Mob.class.getMethod("getPathfinder");
                moveTo = Class.forName("com.destroystokyo.paper.entity.Pathfinder").getMethod("moveTo", Location.class, double.class);
            } catch (ReflectiveOperationException | LinkageError spigot) { pathfinder = null; moveTo = null; }
        }
        return moveTo != null;
    }

    /** Lets the mob walk to {@code goal}; false when this server cannot or the mob finds no way. Internal, not API. */
    public static boolean walk(Mob mob, Location goal) {
        if (!canWalk()) return false;
        try { return Boolean.TRUE.equals(moveTo.invoke(pathfinder.invoke(mob), goal, 1.2)); }
        catch (ReflectiveOperationException | RuntimeException failure) { return false; }
    }
}
