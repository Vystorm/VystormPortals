package at.esoren.vystormportals.portal.internal;

import at.esoren.vystormportals.Portal;
import at.esoren.vystormportals.portal.PortalInputException;

import Vystorm.vystorm_core.visual.*;
import java.util.*;

/** Builds updated portal maps for naming, linking and trust changes. Any thread. Internal, not API. */
public final class PortalEdits {
    private PortalEdits() {}

    /** {@code prefix} with the lowest free number (flat-1, door-2 ...). Internal, not API. */
    public static String freeName(Map<String, Portal> portals, String prefix) {
        for (int n = 1; ; n++) if (!portals.containsKey(prefix + n)) return prefix + n;
    }

    /** Links a and b both ways; former partners of either side lose their now one-way link back. Internal, not API. */
    public static Map<String, Portal> linked(Map<String, Portal> portals, String a, String b) {
        if (a.equals(b)) throw new PortalInputException("self-link", "A portal cannot target itself");
        Map<String, Portal> next = unlinked(unlinked(portals, a), b);
        next.put(a, next.get(a).link(b));
        next.put(b, next.get(b).link(a));
        return next;
    }
    /** Clears the link of id and every link pointing at it; both portals stay. Internal, not API. */
    public static Map<String, Portal> unlinked(Map<String, Portal> portals, String id) {
        Map<String, Portal> next = new TreeMap<>(portals);
        next.replaceAll((key, value) -> key.equals(id) || id.equals(value.target()) ? value.link(null) : value);
        return next;
    }
    /** Renames portal id to newId; its partner's link follows, owner, frame, access, warmup and trusted players stay. Internal, not API. */
    public static Map<String, Portal> renamed(Map<String, Portal> portals, String id, String newId) {
        Portal p = portals.get(id);
        if (p == null) throw new PortalInputException("unknown-portal", "Unknown portal: " + id, id);
        if (!newId.matches("[a-z0-9_-]{1,40}")) throw new PortalInputException("invalid-name", "Invalid portal name: " + newId);
        if (id.equals(newId)) throw new PortalInputException("same-name", "Portal " + id + " already has that name", id);
        if (portals.containsKey(newId)) throw new PortalInputException("name-exists", "Name already exists");
        Map<String, Portal> next = new TreeMap<>(portals);
        next.remove(id);
        next.replaceAll((key, value) -> id.equals(value.target()) ? value.link(newId) : value);
        next.put(newId, p.rename(newId));
        return next;
    }
    /** Adds or removes one trusted player of portal id; rejects the owner, duplicates, unknown entries and a full list. Internal, not API. */
    public static Map<String, Portal> trusted(Map<String, Portal> portals, String id, UUID player, boolean add, int max) {
        Portal p = portals.get(id);
        if (p == null) throw new PortalInputException("unknown-portal", "Unknown portal: " + id, id);
        if (add) {
            if (p.owner().equals(player)) throw new PortalInputException("owner-access", "The owner can always use " + id, id);
            if (p.trusted().contains(player)) throw new PortalInputException("already-trusted", "Already trusted on " + id, id);
            if (p.trusted().size() >= max) throw new PortalInputException("trust-limit", "At most " + max + " trusted players per portal", max);
        } else if (!p.trusted().contains(player)) throw new PortalInputException("not-trusted", "Not trusted on " + id, id);
        Map<String, Portal> next = new TreeMap<>(portals);
        next.put(id, add ? p.trust(player) : p.untrust(player));
        return next;
    }
}
