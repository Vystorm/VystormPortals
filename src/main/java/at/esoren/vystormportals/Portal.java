package at.esoren.vystormportals;

import at.esoren.vystormportals.portal.PortalInputException;
import at.esoren.vystormportals.portal.internal.FlatPortals;

import Vystorm.vystorm_core.visual.HorizontalFrame;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * A manual portal. {@code trusted} players may use it while it is private (1.6.0); never null, sorted and immutable.
 * {@code shape} (1.28.0): how the opening lies. {@link Shape#UPRIGHT} is the portal of every older version;
 * {@link Shape#FLOOR} and {@link Shape#CEILING} lie flat, {@link Shape#DOOR} is a real door in the world.
 */
public record Portal(String id, UUID owner, ViewFrame frame, String target, boolean publicAccess, int warmupTicks, Set<UUID> trusted, boolean paused, Shape shape) {
    /**
     * How a portal's opening lies (1.28.0). For a flat portal the frame is stored as a stand-in: {@code origin} is the
     * centre of its hole at the bottom of the hole layer, {@code halfWidth} is half its size along x and
     * {@code height} its size along z; {@code quarterTurns} is 0. A door portal's frame is the upright 1x2 (or 2x2 for a
     * double door) opening through the door's own cells.
     */
    public enum Shape {
        UPRIGHT, FLOOR, CEILING, DOOR;
        boolean flat() { return this == FLOOR || this == CEILING; }
        /** Internal, not API. */
        public static Shape parse(String text) {
            if (text == null) return UPRIGHT;
            for (Shape s : values()) if (s.name().equalsIgnoreCase(text.strip())) return s;
            throw new IllegalArgumentException("Unknown portal shape " + text);
        }
    }
    /** Hard cap per portal, independent of the configurable limit. Internal, not API. */
    public static final int MAX_TRUSTED = 64;
    public Portal {
        Objects.requireNonNull(id); Objects.requireNonNull(owner); Objects.requireNonNull(frame);
        if (!id.matches("[a-z0-9_-]{1,40}")) throw new PortalInputException("invalid-name","Invalid portal name");
        if (target != null && !target.matches("[a-z0-9_-]{1,40}")) throw new IllegalArgumentException("Invalid target");
        if (id.equals(target)) throw new PortalInputException("self-link","A portal cannot target itself");
        if (warmupTicks < 0 || warmupTicks > 200) throw new PortalInputException("warmup","Warmup must be 0..200 ticks");
        trusted = trusted == null ? Set.of() : Collections.unmodifiableSet(new TreeSet<>(trusted));
        if (trusted.size() > MAX_TRUSTED) throw new IllegalArgumentException("At most " + MAX_TRUSTED + " trusted players");
        if (trusted.contains(owner)) throw new IllegalArgumentException("The owner cannot be trusted on their own portal");
        shape = shape == null ? Shape.UPRIGHT : shape;
    }
    public Portal(String id, UUID owner, ViewFrame frame, String target, boolean publicAccess, int warmupTicks, Set<UUID> trusted, boolean paused) {
        this(id, owner, frame, target, publicAccess, warmupTicks, trusted, paused, Shape.UPRIGHT);
    }
    public Portal(String id, UUID owner, ViewFrame frame, String target, boolean publicAccess, int warmupTicks, Set<UUID> trusted) {
        this(id, owner, frame, target, publicAccess, warmupTicks, trusted, false);
    }
    public Portal(String id, UUID owner, ViewFrame frame, String target, boolean publicAccess, int warmupTicks) {
        this(id, owner, frame, target, publicAccess, warmupTicks, Set.of());
    }
    public Portal pause(boolean value) { return new Portal(id,owner,frame,target,publicAccess,warmupTicks,trusted,value,shape); }
    /** Both endpoints must be open, including for owners and admins. */
    /** Internal, not API. */
    public boolean routeOpen(Portal destination) { return destination!=null && !paused && !destination.paused(); }
    public Portal link(String target) { return new Portal(id,owner,frame,target,publicAccess,warmupTicks,trusted,paused,shape); }
    public Portal rename(String newId) { return new Portal(newId,owner,frame,target,publicAccess,warmupTicks,trusted,paused,shape); }
    public Portal access(boolean value) { return new Portal(id,owner,frame,target,value,warmupTicks,trusted,paused,shape); }
    public Portal warmup(int ticks) { return new Portal(id,owner,frame,target,publicAccess,ticks,trusted,paused,shape); }
    public Portal trust(UUID player) {
        Set<UUID> next = new TreeSet<>(trusted); next.add(player);
        return new Portal(id,owner,frame,target,publicAccess,warmupTicks,next,paused,shape);
    }
    public Portal untrust(UUID player) {
        Set<UUID> next = new TreeSet<>(trusted); next.remove(player);
        return new Portal(id,owner,frame,target,publicAccess,warmupTicks,next,paused,shape);
    }
    /** Internal, not API. */
    public boolean flat() { return shape.flat(); }
    /** The flat opening as Core's upward-facing frame; its plane lies 3/4 up the hole layer (like an End portal). Internal, not API. */
    public HorizontalFrame horizontal() {
        Point3 o = frame.origin();
        return new HorizontalFrame(frame.world(), new Point3(o.x(), o.y() + FlatPortals.PLANE, o.z()), frame.halfWidth(), frame.height() / 2);
    }
}
