package at.esoren.vystormportals.portal.internal;

import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Checks frame orientation on either side of the opening. Any thread. */
class PortalGeometryTest {
    @Test void givenEyesOnEitherSide_whenOrienting_thenReverseOnlyBehindTheFrame() {
        var frame = new ViewFrame(UUID.randomUUID(), new Point3(2, 64, 3), 1, 1, 3);
        assertSame(frame, PortalGeometry.oriented(frame, frame.global(new Point3(0, 1, 1))));
        assertEquals(PortalGeometry.reverse(frame), PortalGeometry.oriented(frame, frame.global(new Point3(0, 1, -1))));
    }
}
