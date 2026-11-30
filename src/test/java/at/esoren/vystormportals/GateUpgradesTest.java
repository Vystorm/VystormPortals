package at.esoren.vystormportals;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.visual.BlockPosition;
import Vystorm.vystorm_core.visual.Point3;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 1.29.0: gate upgrades, bigger gates, floor gates and the gate at the destination. */
class GateUpgradesTest {
    static final UUID W = TravelGateTest.W;

    static TravelGateTest.World flat() { return new TravelGateTest.World(Set.of()); }

    @Test
    void theShippedConfigGivesFiveSecondsDownToOneAndFourSizes() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.load(new java.io.File("src/main/resources/config.yml"));
        GateUpgrades.Rules rules = GateUpgrades.Rules.read(config);
        assertTrue(rules.enabled());
        assertEquals(100, rules.buildTicks(0), "5 s by default");
        assertEquals(20, rules.buildTicks(rules.maxLevel(GateUpgrades.Track.BUILD)), "1 s at the highest level");
        assertEquals(4, rules.maxLevel(GateUpgrades.Track.BUILD));
        assertEquals(new TravelGate.Size(1, 2), rules.size(0));
        assertEquals(new TravelGate.Size(3, 3), rules.size(3));
        assertEquals(200, rules.openTicks(0), "lifetime-seconds");
        assertEquals(600, rules.openTicks(3), "10 s + 20 s");
        // the same without any upgrades section: the defaults in code
        GateUpgrades.Rules bare = GateUpgrades.Rules.read(new YamlConfiguration());
        assertEquals(rules.buildSeconds(), bare.buildSeconds());
        assertEquals(rules.sizes(), bare.sizes());
        assertEquals(rules.costs(), bare.costs());
    }

    @Test
    void switchedOffEverybodyHasTheFirstValuesAndLevelsStaySaved(@TempDir Path dir) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        GateUpgrades upgrades = new GateUpgrades(dir.resolve("upgrades.yml"), GateUpgrades.Rules.read(config), AtomicFilesInterface.DEFAULT);
        UUID p = UUID.randomUUID();
        upgrades.set(p, GateUpgrades.Track.BUILD, 4);
        assertEquals(20, upgrades.buildTicks(p));
        config.set("travel-gates.upgrades.enabled", false);
        upgrades.rules(GateUpgrades.Rules.read(config));
        assertEquals(100, upgrades.buildTicks(p));
        assertEquals(GateUpgrades.Outcome.OFF, upgrades.buy(p, GateUpgrades.Track.SIZE, 99, cost -> fail("nothing is paid")));
        config.set("travel-gates.upgrades.enabled", true);
        upgrades.rules(GateUpgrades.Rules.read(config));
        assertEquals(20, upgrades.buildTicks(p));
    }

    @Test
    void buyingTakesThePriceOnceSavesAndStopsAtTheTop(@TempDir Path dir) {
        Path file = dir.resolve("upgrades.yml");
        GateUpgrades.Rules rules = GateUpgrades.Rules.read(new YamlConfiguration());
        GateUpgrades upgrades = new GateUpgrades(file, rules, AtomicFilesInterface.DEFAULT);
        UUID p = UUID.randomUUID();
        int[] paid = {0};
        assertEquals(GateUpgrades.Outcome.TOO_FEW_LEVELS, upgrades.buy(p, GateUpgrades.Track.SIZE, 9, c -> paid[0] += c));
        assertEquals(0, upgrades.level(p, GateUpgrades.Track.SIZE));
        assertEquals(GateUpgrades.Outcome.BOUGHT, upgrades.buy(p, GateUpgrades.Track.SIZE, 10, c -> paid[0] += c));
        assertEquals(10, paid[0]);
        assertEquals(new TravelGate.Size(2, 2), upgrades.size(p));
        assertEquals(GateUpgrades.Outcome.BOUGHT, upgrades.buy(p, GateUpgrades.Track.SIZE, 20, c -> paid[0] += c));
        assertEquals(GateUpgrades.Outcome.BOUGHT, upgrades.buy(p, GateUpgrades.Track.SIZE, 30, c -> paid[0] += c));
        assertEquals(60, paid[0]);
        assertEquals(GateUpgrades.Outcome.MAXED, upgrades.buy(p, GateUpgrades.Track.SIZE, 99, c -> paid[0] += c));
        assertEquals(60, paid[0]);
        // a restart reads the levels again; other players stay at 0
        GateUpgrades again = new GateUpgrades(file, rules, AtomicFilesInterface.DEFAULT);
        assertEquals(3, again.level(p, GateUpgrades.Track.SIZE));
        assertEquals(new TravelGate.Size(3, 3), again.size(p));
        assertEquals(0, again.level(UUID.randomUUID(), GateUpgrades.Track.SIZE));
        assertEquals(100, again.buildTicks(p), "another track is untouched");
    }

    @Test
    void aTrackHasAsManyLevelsAsItHasValuesAndPrices() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("travel-gates.upgrades.build-time.seconds", List.of(5, 3, 1));
        config.set("travel-gates.upgrades.build-time.costs", List.of(7));
        config.set("travel-gates.upgrades.size.sizes", List.of("1x2"));
        GateUpgrades.Rules rules = GateUpgrades.Rules.read(config);
        assertEquals(1, rules.maxLevel(GateUpgrades.Track.BUILD), "one price: one level to buy");
        assertEquals(60, rules.buildTicks(5));
        assertEquals(0, rules.maxLevel(GateUpgrades.Track.SIZE));
        assertEquals(GateUpgrades.Track.BUILD, GateUpgrades.Track.of("build-time"));
        assertEquals(GateUpgrades.Track.OPEN, GateUpgrades.Track.of("OPEN"));
        assertNull(GateUpgrades.Track.of("speed"));
        assertEquals(new TravelGate.Size(3, 3), TravelGate.Size.parse("9x9"), "clamped");
        assertEquals(TravelGate.Size.DOOR, TravelGate.Size.parse("big"));
    }

    @Test
    void aBiggerGateFormsInAWideWallOrStandsFreeAndFallsBackToTheDoor() {
        TravelGate.Size big = new TravelGate.Size(3, 3);
        TravelGate wall = TravelGate.place(W, 0, 64, 0, 0, big, new TravelGateTest.World(TravelGateTest.wallAt(2, -3, 3)));
        assertTrue(wall.inWall());
        assertEquals(9, wall.blocks().size());
        assertEquals(List.of(new BlockPosition(0, 64, 2), new BlockPosition(0, 65, 2), new BlockPosition(0, 66, 2)), wall.blocks().subList(0, 3), "the player's column first");
        assertTrue(wall.contains(1.9, 64, 1.7), "the whole width is the way in");
        assertTrue(wall.contains(-0.9, 64, 1.7));
        assertFalse(wall.contains(2.1, 64, 1.7));
        // a wall only one block wide: the door size
        TravelGate narrow = TravelGate.place(W, 0, 64, 0, 0, big, new TravelGateTest.World(TravelGateTest.wallAt(2, 0, 0)));
        assertTrue(narrow.inWall());
        assertEquals(1, narrow.width());
        TravelGate free = TravelGate.place(W, 0, 64, 0, 0, new TravelGate.Size(2, 3), flat());
        assertFalse(free.inWall());
        assertEquals(6, free.blocks().size());
        assertEquals(3, free.entry().height());
        assertEquals(1.0, free.entry().halfWidth());
        // an even width lies on its two columns: the middle is the edge between them
        Set<Integer> columns = new HashSet<>();
        for (BlockPosition b : free.blocks()) columns.add(b.x());
        assertEquals(2, columns.size());
        double middle = columns.stream().mapToInt(Integer::intValue).average().orElseThrow() + .5;
        assertEquals(middle, free.centre().x(), 1e-9);
        assertEquals(TravelGate.place(W, 0, 64, 0, 0, flat()), TravelGate.place(W, 0, 64, 0, 0, TravelGate.Size.DOOR, flat()), "the old call is the door");
    }

    @Test
    void lookingDownPutsTheGateIntoTheFloorAhead() {
        for (int q = 0; q < 4; q++) {
            int[] f = TravelGate.forward(q);
            TravelGate one = TravelGate.placeFloor(W, 0, 64, 0, q, 1, flat());
            assertTrue(one.floor());
            assertEquals(new BlockPosition(f[0] * 2, 63, f[1] * 2), one.base(), "the floor block two ahead");
            assertEquals(List.of(one.base()), one.blocks());
            assertTrue(one.contains(f[0] * 2 + .5, 64, f[1] * 2 + .5), "standing on it");
            assertFalse(one.contains(.5, 64, .5), "the player's own block is not part of it");
            assertFalse(one.contains(f[0] * 2 + .5, 65.2, f[1] * 2 + .5), "jumping over it");
            assertTrue(one.seenFrom(new Point3(.5, 65.6, .5)));
            assertFalse(one.seenFrom(new Point3(.5, 62, .5)), "not from below");
            Point3 back = one.front();
            assertFalse(one.contains(back.x(), back.y(), back.z()), "who comes back stands beside it");
            assertEquals(64, back.y(), 1e-9);
            TravelGate three = TravelGate.placeFloor(W, 0, 64, 0, q, 3, flat());
            assertEquals(9, three.blocks().size());
            assertFalse(three.blocks().contains(new BlockPosition(0, 63, 0)), "never under the player");
            assertEquals(1.5, three.horizontal().halfWidth());
            for (BlockPosition b : three.blocks()) assertTrue(three.contains(b.x() + .5, 64, b.z() + .5));
            assertEquals(16, three.edges(4).size());
            assertEquals(8, three.edges(4, .5).size(), "half formed");
        }
        // no solid floor ahead (a pit): no floor gate, the caller opens an upright one
        TravelGate.Probe pit = new TravelGate.Probe() {
            public boolean wall(int x, int y, int z) { return y < 60; }
            public boolean free(int x, int y, int z) { return y >= 60; }
            public boolean floor(int x, int y, int z) { return y < 60; }
        };
        assertNull(TravelGate.placeFloor(W, 0, 64, 0, 0, 1, pit));
    }

    @Test
    void theGateAtTheDestinationStandsBehindTheArrivalAndLeadsBack() {
        for (int q = 0; q < 4; q++) {
            int[] f = TravelGate.forward(q);
            // free standing behind somebody who arrives at 100.5/64/100.5 looking along q
            TravelGate behind = TravelGate.placeBehind(W, 100.5, 64, 100.5, q * 90f, TravelGate.Size.DOOR, flat());
            assertNotNull(behind);
            assertFalse(behind.inWall());
            assertEquals(new BlockPosition(100 - f[0], 64, 100 - f[1]), behind.base());
            assertTrue(behind.seenFrom(new Point3(100.5, 65.6, 100.5)), "its window faces the arrival");
            assertTrue(behind.contains(100.5 - f[0] * .6, 64, 100.5 - f[1] * .6), "turning round and walking in");
            Point3 out = behind.front();
            assertEquals(100.5, out.x(), 1e-9);
            assertEquals(100.5, out.z(), 1e-9);
            assertEquals(q * 90f, behind.frontYaw(), "who comes out looks away from the gate");
            // a wall right behind the arrival: the gate forms in it
            Set<BlockPosition> wall = new HashSet<>();
            for (int a = -2; a <= 2; a++) for (int y = 64; y < 68; y++) wall.add(new BlockPosition(100 - f[0] + (f[0] == 0 ? a : 0), y, 100 - f[1] + (f[1] == 0 ? a : 0)));
            TravelGate inWall = TravelGate.placeBehind(W, 100.5, 64, 100.5, q * 90f, new TravelGate.Size(3, 3), new TravelGateTest.World(wall));
            assertTrue(inWall.inWall());
            assertEquals(3, inWall.width());
        }
        // half a wall behind (one block, nothing above it): neither a wall gate nor free room, the way is one-way
        assertNull(TravelGate.placeBehind(W, 100.5, 64, 100.5, 0, TravelGate.Size.DOOR, new TravelGateTest.World(Set.of(new BlockPosition(100, 64, 99)))));
        // a slab under the arrival point (y 64.5): the gate stands on the next full block level
        assertEquals(65, TravelGate.placeBehind(W, 100.5, 64.5, 100.5, 0, TravelGate.Size.DOOR, flat()).base().y());
    }

    @Test
    void aGateHasTwoEndsAndEachShowsWhereItLeads() {
        TravelGate shape = TravelGate.place(W, 0, 64, 0, 0, flat());
        UUID opener = UUID.randomUUID();
        TravelPoints.Point home = new TravelPoints.Point(W, 100.5, 70, 100.5, 90f, 0f);
        TravelGates.Gate gate = new TravelGates.Gate(shape, opener, TravelGates.Kind.HOME, "home", home, 100, 300, 0, TravelGate.Size.DOOR);
        assertSame(home, gate.ends[1].arrival, "walking in at the first end arrives at the home");
        assertNull(gate.ends[1].shape, "the far gate is placed once the home is loaded");
        TravelPoints.Point back = gate.ends[0].arrival;
        assertEquals(0.5, back.x(), 1e-9);
        assertEquals(1.5, back.z(), 1e-9, "one block in front of the gate at z 2");
        assertEquals(64, back.y(), 1e-9);
        assertEquals(180f, back.yaw(), "looking away from the gate");
        assertFalse(Float.isNaN(back.yaw()));
        assertEquals(gate.exit, gate.exitFrame(0), "the first end still shows the home as before");
        gate.ends[1].shape = TravelGate.placeBehind(W, home.x(), home.y(), home.z(), home.yaw(), TravelGate.Size.DOOR, flat());
        Point3 seen = gate.exitFrame(1).global(new Point3(0, 0, .8));
        assertEquals(back.x(), seen.x(), 1e-9);
        assertEquals(back.z(), seen.z(), 1e-9, "the far end shows the place where the way back ends");
        assertEquals(new TravelGates.Side(gate, 0).other(), gate.ends[1]);
    }
}
