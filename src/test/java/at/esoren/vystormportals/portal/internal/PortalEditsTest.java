package at.esoren.vystormportals.portal.internal;

import at.esoren.vystormportals.Portal;

import java.util.HashMap;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Checks manual portal name allocation. Any thread. */
class PortalEditsTest {
    @Test void givenGapInNames_whenAllocating_thenUseFirstGapWithoutChangingMap() {
        var portals = new HashMap<String, Portal>();
        portals.put("flat-1", null);
        portals.put("flat-3", null);
        assertEquals("flat-2", PortalEdits.freeName(portals, "flat-"));
        assertEquals("door-1", PortalEdits.freeName(portals, "door-"));
        assertEquals(2, portals.size());
    }
}
