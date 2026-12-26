package at.esoren.vystormportals.travel.internal;

import at.esoren.vystormportals.travel.storage.TravelPoints;

import Vystorm.vystorm_core.lang.Lang;
import org.bukkit.command.CommandSender;

/** Selects join destinations and calculates travel durations. Any thread. Internal, not API. */
public final class GateRules {
    private GateRules() {}

    /** English short form ("1m 5s", "59s", "-" when negative); the fallback without a language bundle. Internal, not API. */
    public static String time(long seconds) {
        if (seconds < 0) return "-";
        return seconds >= 60 ? (seconds / 60) + "m " + (seconds % 60) + "s" : seconds + "s";
    }

    /**
     * The same duration in the viewer's language (duration.minutes / duration.seconds); a viewer that is not a command
     * sender (an offline player in a placeholder) gets the server language. Without a bundle the English short form.
     * Internal, not API. */
    public static String time(long seconds, Lang lang, Object viewer) {
        if (lang == null) return time(seconds);
        if (seconds < 0) return "-";
        if (viewer instanceof CommandSender sender) return seconds >= 60
                ? lang.plain(sender, "duration.minutes", "minutes", seconds / 60, "seconds", seconds % 60)
                : lang.plain(sender, "duration.seconds", "seconds", seconds);
        String language = lang.languageFor(null);
        return seconds >= 60
                ? lang.plain(language, "duration.minutes", "minutes", seconds / 60, "seconds", seconds % 60)
                : lang.plain(language, "duration.seconds", "seconds", seconds);
    }

    /**
     * Which point a join leads to (pure, tested): nothing with the spawn part off; a first join with spawn.on-first-join
     * goes to the first-join spawn when one is set, else to the spawn; any join with spawn.on-join goes to the spawn;
     * else nothing. Internal, not API. */
    public static TravelPoints.Point joinTarget(boolean spawnOn, boolean onFirstJoin, boolean onJoin, boolean firstJoin,
            java.util.Optional<TravelPoints.Point> first, java.util.function.Supplier<TravelPoints.Point> spawn) {
        if (!spawnOn) return null;
        if (firstJoin && onFirstJoin) return first.orElseGet(spawn);
        return onJoin ? spawn.get() : null;
    }

    /** Ticks a hunter {@code distance} blocks away needs to reach the gate: 4 blocks a second, at least one second. Internal, not API. */
    public static long followTicks(double distance) { return Math.max(20, Math.round(distance * 5)); }
}
