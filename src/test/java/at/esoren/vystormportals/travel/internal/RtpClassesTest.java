package at.esoren.vystormportals.travel.internal;

import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Reading the random teleport settings and classes. Any thread. */
class RtpClassesTest {
    private static YamlConfiguration yaml(String text) {
        YamlConfiguration c = new YamlConfiguration();
        try { c.loadFromString(text); } catch (Exception e) { throw new AssertionError(e); }
        return c;
    }

    @Test void givenNoSection_whenReading_thenShippedClassesNearMediumFar() {
        RtpClasses.Settings s = RtpClasses.Settings.read(new YamlConfiguration());
        assertEquals(List.of("near", "medium", "far"), List.copyOf(s.classes().keySet()));
        RtpClasses.Spot near = s.classes().get("near");
        assertEquals(300, near.min()); assertEquals(1000, near.max());
        assertFalse(near.fromSpawn()); assertNull(near.world()); assertNull(near.permission()); assertTrue(near.energy());
        assertEquals(10, s.distanceAhead()); assertEquals(3, s.holeSize()); assertEquals(9, s.area()); assertEquals(16, s.attempts());
        assertTrue(s.takeOthersAlong()); assertFalse(s.returnGate());
        assertEquals("near", s.defaultClass());
    }

    @Test void givenOwnClasses_whenReading_thenOrderKeptAndFirstIsDefault() {
        RtpClasses.Settings s = RtpClasses.Settings.read(yaml("""
                random-teleport:
                  classes:
                    Wild: {min: 2000, max: 9000, from: spawn, cooldown-seconds: 60, permission: rtp.wild, energy: false}
                    home-area: {min: 50, max: 200}
                """));
        assertEquals(List.of("wild", "home-area"), List.copyOf(s.classes().keySet()));
        RtpClasses.Spot wild = s.classes().get("wild");
        assertTrue(wild.fromSpawn()); assertEquals(60, wild.cooldownSeconds()); assertEquals("rtp.wild", wild.permission()); assertFalse(wild.energy());
        assertEquals("wild", s.defaultClass());
    }

    @Test void givenMinAboveMaxAndNegative_whenReading_thenSwappedAndClamped() {
        RtpClasses.Spot spot = RtpClasses.Settings.read(yaml("""
                random-teleport:
                  classes:
                    odd: {min: 5000, max: -10, cooldown-seconds: -5}
                """)).classes().get("odd");
        assertEquals(0, spot.min()); assertEquals(5000, spot.max()); assertEquals(0, spot.cooldownSeconds());
    }

    @Test void givenOtherWorld_whenReading_thenMeasuredFromSpawn() {
        RtpClasses.Spot spot = RtpClasses.Settings.read(yaml("""
                random-teleport:
                  classes:
                    farm: {min: 100, max: 500, from: player, world: farmworld}
                """)).classes().get("farm");
        assertEquals("farmworld", spot.world()); assertTrue(spot.fromSpawn());
    }

    @Test void givenInvalidName_whenReading_thenSkippedAndDefaultsWhenNothingLeft() {
        RtpClasses.Settings s = RtpClasses.Settings.read(yaml("""
                random-teleport:
                  classes:
                    "bad name!": {min: 1, max: 2}
                """));
        assertEquals(List.of("near", "medium", "far"), List.copyOf(s.classes().keySet()));
    }

    @Test void givenPreviewValuesOutOfRange_whenReading_thenClamped() {
        RtpClasses.Settings s = RtpClasses.Settings.read(yaml("""
                random-teleport:
                  attempts: 999
                  distance-ahead: 50
                  preview: {hole-size: 9, area: 1000, relief: 9}
                """));
        assertEquals(64, s.attempts()); assertEquals(16, s.distanceAhead()); assertEquals(3, s.holeSize());
        assertEquals(24, s.area()); assertEquals(2.0, s.relief());
    }
}
