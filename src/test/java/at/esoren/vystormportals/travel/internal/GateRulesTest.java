package at.esoren.vystormportals.travel.internal;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Checks join selection and gate timing without a server. Any thread. */
class GateRulesTest {
    @Test void givenDisabledSpawn_whenJoining_thenNoDestinationIsRead() {
        assertNull(GateRules.joinTarget(false, true, true, true, Optional.empty(), () -> fail("spawn read")));
    }

    @Test void givenHunterDistance_whenCalculatingDelay_thenRoundAndRespectMinimum() {
        assertEquals(20, GateRules.followTicks(1));
        assertEquals(26, GateRules.followTicks(5.1));
    }

    @Test void givenSeconds_whenFormatting_thenKeepMinuteBoundaryAndMissingValue() {
        assertEquals("-", GateRules.time(-1));
        assertEquals("59s", GateRules.time(59));
        assertEquals("1m 0s", GateRules.time(60));
    }
}
