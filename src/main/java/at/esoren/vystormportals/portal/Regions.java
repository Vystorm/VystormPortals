package at.esoren.vystormportals.portal;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.schedule.TaskGroup;
import Vystorm.vystorm_core.schedule.TaskGroupInterface;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Folia (2026-12): where work about a place, an entity or a teleport runs. One code path for every server: on Paper,
 * Purpur and Spigot the current (main) thread owns everything, so every method here runs its work at once, exactly as
 * the code did before; on Folia work about a place or an entity that another region owns is handed to that region's
 * thread through Core's {@link TaskGroup}. Without a task group (unit tests, plugin stopping) everything runs at once. Internal, not API. */
public final class Regions {
    private final TaskGroupInterface scheduler;
    private final PlatformCompatInterface platform;
    private final TaskGroup tasks;

    /** Runs everything at once (no task group). Internal, not API. */
    public static final Regions NONE = new Regions(null);

    /** Internal, not API. */
    public Regions(TaskGroup tasks) { this(TaskGroupInterface.DEFAULT, PlatformCompatInterface.DEFAULT, tasks); }

    Regions(TaskGroupInterface scheduler, PlatformCompatInterface platform, TaskGroup tasks) {
        this.scheduler = scheduler;
        this.platform = platform;
        this.tasks = tasks;
    }

    /** {@code regions}, or {@link #NONE} when it is null (mocked plugins in unit tests). Internal, not API. */
    public static Regions or(Regions regions) { return regions == null ? NONE : regions; }

    /** True on Folia. Internal, not API. */
    public boolean threaded() {
        try { return scheduler.regionThreaded(); } catch (RuntimeException | LinkageError unknown) { return false; }
    }

    /** Whether this thread may touch the place (always outside Folia). Internal, not API. */
    public boolean owns(Location at) {
        if (!threaded()) return true;
        try { return scheduler.owns(at); } catch (RuntimeException | LinkageError unknown) { return true; }
    }

    /** Whether this thread may touch the entity (always outside Folia). Internal, not API. */
    public boolean owns(Entity entity) {
        if (!threaded()) return true;
        try { return scheduler.owns(entity); } catch (RuntimeException | LinkageError unknown) { return true; }
    }

    /** Runs {@code work} at once when this thread owns {@code at} (always outside Folia), else on that region's next tick. Internal, not API. */
    public void at(Location at, Runnable work) {
        if (tasks == null || at == null || at.getWorld() == null || owns(at)) { work.run(); return; }
        try { tasks.region(at, work); } catch (RuntimeException stopping) { /* plugin stopping: the group is closed or the plugin disabled */ }
    }

    /** {@link #at(Location, Runnable)} for a chunk. Internal, not API. */
    public void at(World world, int chunkX, int chunkZ, Runnable work) {
        at(world == null ? null : new Location(world, (chunkX << 4) + 8, 64, (chunkZ << 4) + 8), work);
    }

    /** Runs {@code work} at once when this thread owns the entity (always outside Folia), else on its next tick. Internal, not API. */
    public void with(Entity entity, Runnable work) {
        if (tasks == null || entity == null || owns(entity)) { work.run(); return; }
        try { tasks.entity(entity, work); } catch (RuntimeException stopping) { /* plugin stopping: the group is closed or the plugin disabled */ }
    }

    /**
     * Work about one viewer's own client-only blocks (closing a portal window): at once when this thread owns him
     * (always on Paper) or when he has left (Core then forgets the view without reading the world), else on his next
     * tick. When he leaves before that tick, {@code work} runs as he is retired, so the view is never left open. Internal, not API. */
    public void forViewer(org.bukkit.entity.Player viewer, Runnable work) {
        if (tasks == null || viewer == null || owns(viewer) || !viewer.isOnline()) { work.run(); return; }
        org.bukkit.scheduler.BukkitTask task;
        try { task = tasks.entityLater(viewer, -1, work, work); }
        catch (RuntimeException stopping) { work.run(); return; }   // plugin stopping: close now (server shutdown owns everything)
        if (task == null) work.run();   // Folia already knows he is gone: nothing was scheduled, not even the retired part
    }

    /** Runs {@code work} on the global thread: at once on Paper (main thread), else on its next tick. */
    void global(Runnable work) {
        if (tasks == null || ownsGlobal()) { work.run(); return; }
        try { tasks.now(work); } catch (RuntimeException stopping) { /* plugin stopping: the group is closed or the plugin disabled */ }
    }

    /** Whether this thread may touch the global state (always the main thread outside Folia). */
    boolean ownsGlobal() {
        if (!threaded()) return true;
        try { return scheduler.ownsGlobal(); } catch (RuntimeException | LinkageError unknown) { return true; }
    }

    /** Work for the next tick of the global thread (Paper: the main thread, as {@code runTask} did). */
    void next(Runnable work) {
        if (tasks == null) { work.run(); return; }
        try { tasks.now(work); } catch (RuntimeException stopping) { /* plugin stopping: the group is closed or the plugin disabled */ }
    }

    /** Work for the next tick of the entity's thread (Paper: the main thread, as {@code runTask} did). Internal, not API. */
    public void nextFor(Entity entity, Runnable work) {
        if (tasks == null) { work.run(); return; }
        try { tasks.entity(entity, work); } catch (RuntimeException stopping) { /* plugin stopping: the group is closed or the plugin disabled */ }
    }

    /** Work for the next tick at a place (Paper: the main thread, as {@code runTask} did). */
    void nextAt(Location at, Runnable work) {
        if (tasks == null) { work.run(); return; }
        try { tasks.region(at, work); } catch (RuntimeException stopping) { /* plugin stopping: the group is closed or the plugin disabled */ }
    }

    /** Work {@code delay} ticks later at a place (Paper: the main thread, as {@code runTaskLater} did). */
    void laterAt(Location at, long delay, Runnable work) {
        if (tasks == null) { work.run(); return; }
        try { tasks.regionLater(at, delay, work); } catch (RuntimeException stopping) { /* plugin stopping: the group is closed or the plugin disabled */ }
    }

    /**
     * Reads something at {@code there} and continues with it on the entity's thread. Outside Folia, or when this
     * thread owns both, both parts run at once and the answer of {@code then} is returned. On Folia otherwise the
     * first part runs on the region of {@code there}, the second back on the entity's thread, and the answer is
     * true (started), like Core's teleport on Folia. Internal, not API. */
    public <T> boolean via(Location there, Entity back, Supplier<T> read, java.util.function.Function<T, Boolean> then) {
        if (tasks == null || there == null || there.getWorld() == null || owns(there)) return Boolean.TRUE.equals(then.apply(read.get()));
        try {
            tasks.region(there, () -> {
                T value = read.get();
                with(back, () -> then.apply(value));
            });
        } catch (RuntimeException stopping) { return false; }
        return true;
    }

    /** Runs a console command on the global thread (Paper: at once on the main thread, as before). */
    CompletableFuture<Boolean> console(String line) {
        if (tasks == null) return CompletableFuture.completedFuture(org.bukkit.Bukkit.dispatchCommand(org.bukkit.Bukkit.getConsoleSender(), line));
        return tasks.console(line);
    }

    /** Runs a command as the player on his thread (Paper: at once, as before). Internal, not API. */
    public CompletableFuture<Boolean> command(org.bukkit.entity.Player player, String line) {
        if (tasks == null) return CompletableFuture.completedFuture(player.performCommand(line));
        return tasks.command(player, line);
    }

    /**
     * Teleports the entity and runs {@code after} with the answer. Outside Folia the plain synchronous teleport, then
     * {@code after} at once; the answer is the teleport's. On Folia the asynchronous teleport; {@code after} runs on
     * the entity's thread once it is done, and the answer is true (started). Internal, not API. */
    public boolean teleport(Entity entity, Location to, Consumer<Boolean> after) {
        if (!threaded()) {
            boolean moved = entity.teleport(to, PlayerTeleportEvent.TeleportCause.PLUGIN);
            after.accept(moved);
            return moved;
        }
        // through Core, so the Paper-only method is never linked on Spigot
        CompletableFuture<Boolean> started = platform.teleportAsync(entity, to, PlayerTeleportEvent.TeleportCause.PLUGIN);
        started.whenComplete((moved, failure) -> with(entity, () -> after.accept(failure == null && Boolean.TRUE.equals(moved))));
        return true;
    }
}
