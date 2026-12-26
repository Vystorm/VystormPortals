package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.PortalSwitches;
import at.esoren.vystormportals.portal.DestinationChunks;
import at.esoren.vystormportals.portal.PortalFlags;
import at.esoren.vystormportals.portal.PortalsPlugin;
import at.esoren.vystormportals.portal.TestCore;
import at.esoren.vystormportals.travel.internal.TravelGate;
import at.esoren.vystormportals.travel.internal.TravelGateTest;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import Vystorm.vystorm_core.visual.Point3;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** /rtp refusals, who may follow through a random gate, and that it shows a model instead of a window (1.35.0). */
class RandomTeleportTest {
    @TempDir Path folder;

    private TravelGates gates(PortalsPlugin plugin, YamlConfiguration config) {
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getDataFolder()).thenReturn(folder.toFile());
        when(plugin.core()).thenReturn(TestCore.api());
        plugin.flags = mock(PortalFlags.class);
        return new TravelGates(plugin, mock(DestinationChunks.class), () -> 0);
    }

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration c = new YamlConfiguration();
        c.loadFromString(text);
        return c;
    }

    private static Player player(UUID id, String... permissions) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        for (String p : permissions) when(player.hasPermission(p)).thenReturn(true);
        return player;
    }

    @Test void givenUnknownClass_whenRtp_thenNamesTheClassesAndStartsNothing() {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, new YamlConfiguration());
        Player player = player(UUID.randomUUID(), "vystormportals.rtp");
        gates.rtp(player, "nowhere");
        verify(plugin).say(player, "rtp.unknown-class", "nowhere", "near, medium, far");
        verify(player, never()).getWorld();
        verifyNoInteractions(plugin.flags);
    }

    @Test void givenClassWithPermission_whenPlayerLacksIt_thenDeniedAndNotOffered() throws Exception {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, yaml("""
                random-teleport:
                  classes:
                    near: {min: 10, max: 20}
                    vip: {min: 100, max: 200, permission: rtp.vip}
                """));
        Player player = player(UUID.randomUUID(), "vystormportals.rtp");
        gates.rtp(player, "vip");
        verify(plugin).say(player, "denied");
        assertEquals(java.util.List.of("near"), gates.rtpClasses(player));
    }

    @Test void givenSwitchOff_whenRtp_thenFeatureOffMessage() throws Exception {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, yaml("random-teleport: {enabled: false}"));
        Player player = player(UUID.randomUUID(), "vystormportals.rtp");
        gates.rtp(player, null);
        verify(plugin).say(player, PortalSwitches.OFF);
        assertNotNull(gates.rtpRefusal(player));
    }

    @Test void givenNoRtpPermission_whenRtp_thenDenied() {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, new YamlConfiguration());
        Player player = player(UUID.randomUUID());
        gates.rtp(player, "near");
        verify(plugin).say(player, "denied");
    }

    private static TravelGates.Gate randomGate(UUID opener) {
        TravelGate shape = TravelGate.placeFloorAhead(TravelGateTest.W, 0, 64, 0, 0, 3, 10, new TravelGateTest.World(Set.of()));
        return new TravelGates.Gate(shape, opener, TravelGates.Kind.RANDOM, "near", new TravelPoints.Point(TravelGateTest.W, 500.5, 70, 0.5, Float.NaN, Float.NaN),
                0, 400, 0, TravelGate.Size.DOOR);
    }

    @Test void givenRandomGate_whenOthersStepIn_thenOnlyThoseWithRtpPermissionFollow() throws Exception {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, new YamlConfiguration());
        UUID opener = UUID.randomUUID();
        TravelGates.Gate gate = randomGate(opener);
        assertTrue(gates.mayEnter(player(opener), gate));
        assertTrue(gates.mayEnter(player(UUID.randomUUID(), "vystormportals.rtp"), gate));
        assertFalse(gates.mayEnter(player(UUID.randomUUID()), gate));
        TravelGates alone = gates(mock(PortalsPlugin.class), yaml("random-teleport: {take-others-along: false}"));
        assertFalse(alone.mayEnter(player(UUID.randomUUID(), "vystormportals.rtp"), gate));
    }

    @Test void givenRandomFloorGate_whenLookingAtIt_thenNoWindowOpensButAHomeGateWouldShowOne() throws Exception {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, new YamlConfiguration());
        UUID opener = UUID.randomUUID();
        Player player = player(opener);
        World world = mock(World.class);
        when(world.getUID()).thenReturn(TravelGateTest.W);
        when(player.getWorld()).thenReturn(world);
        var field = TravelGates.class.getDeclaredField("gates");
        field.setAccessible(true);
        @SuppressWarnings("unchecked") var active = (Map<UUID, TravelGates.Gate>) field.get(gates);
        TravelGates.Gate random = randomGate(opener);
        active.put(opener, random);
        Point3 eye = new Point3(0.5, 65.62, 6.5);
        assertNull(gates.nearest(player, eye), "the random gate shows its model, not a window");
        TravelGates.Gate home = new TravelGates.Gate(random.shape, opener, TravelGates.Kind.HOME, "home", random.target, 0, 400, 0, TravelGate.Size.DOOR);
        active.put(opener, home);
        assertNotNull(gates.nearest(player, eye), "the same floor gate as a home gate has a window");
    }

    @Test void givenOneWayRandomGate_whenTravelling_thenNoOneWayWarningButAHomeGateWarns() {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, new YamlConfiguration());
        UUID opener = UUID.randomUUID();
        Player player = player(opener);
        TravelGates.Gate random = randomGate(opener);
        gates.opening.warnOneWay(player, random);
        verify(plugin, never()).say(player, "gate.one-way");
        TravelGates.Gate home = new TravelGates.Gate(random.shape, opener, TravelGates.Kind.HOME, "home", random.target, 0, 400, 0, TravelGate.Size.DOOR);
        gates.opening.warnOneWay(player, home);
        verify(plugin).say(player, "gate.one-way");
    }

    @Test void givenShippedConfig_whenRead_thenNoClassesAreWrittenSoDeletedOnesStayDeleted() throws Exception {
        YamlConfiguration shipped = new YamlConfiguration();
        try (var in = getClass().getClassLoader().getResourceAsStream("config.yml")) {
            shipped.loadFromString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        var classes = shipped.getConfigurationSection("random-teleport.classes");
        assertTrue(classes == null || classes.getKeys(false).isEmpty(), "Core would merge shipped classes back into every config");
        assertEquals(java.util.List.of("near", "medium", "far"),
                java.util.List.copyOf(at.esoren.vystormportals.travel.internal.RtpClasses.Settings.read(shipped).classes().keySet()));
    }

    @Test void givenGateCooldownRunning_whenRtp_thenRefusedBeforeAnySearch() {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, new YamlConfiguration());
        UUID id = UUID.randomUUID();
        Player player = player(id, "vystormportals.rtp");
        gates.cooldown.put(id, 60L);
        gates.rtp(player, "near");
        verify(plugin).say(player, "gate.cooldown", 3L);
        verify(player, never()).getWorld();
    }

    @Test void givenTooLittleEnergyForTheFarEnd_whenRtp_thenRefusedBeforeAnySearch() throws Exception {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, yaml("""
                travel-gates:
                  energy: {enabled: true, max: 100, recharge-per-minute: 0, base-cost: 5, cost-per-100-blocks: 1}
                """));
        UUID id = UUID.randomUUID();
        Player player = player(id, "vystormportals.rtp");
        gates.energy.take(id, 99, 0);   // 1 left; near can cost up to 5 + 10
        gates.rtp(player, "near");
        verify(plugin).say(eq(player), eq("gate.no-recharge"), any(Object[].class));
        verify(player, never()).getWorld();
    }

    @Test void givenGateOfAProtectedClass_whenSomeoneWithoutThatPermissionStepsIn_thenTheyMayNot() throws Exception {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, yaml("""
                random-teleport:
                  classes:
                    vip: {min: 100, max: 200, permission: rtp.vip}
                """));
        TravelGates.Gate gate = randomGate(UUID.randomUUID());
        TravelGates.Gate vip = new TravelGates.Gate(gate.shape, gate.opener, TravelGates.Kind.RANDOM, "vip", gate.target, 0, 400, 0, TravelGate.Size.DOOR);
        assertFalse(gates.mayEnter(player(UUID.randomUUID(), "vystormportals.rtp"), vip));
        assertTrue(gates.mayEnter(player(UUID.randomUUID(), "vystormportals.rtp", "rtp.vip"), vip));
    }

    @Test void givenSearchJustStarted_whenRtpAgain_thenToldToWaitInsteadOfSearchingAgain() {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, new YamlConfiguration());
        UUID id = UUID.randomUUID();
        Player player = player(id, "vystormportals.rtp");
        World world = mock(World.class);
        when(world.getUID()).thenReturn(TravelGateTest.W);
        org.bukkit.WorldBorder border = mock(org.bukkit.WorldBorder.class);
        when(world.getWorldBorder()).thenReturn(border);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new org.bukkit.Location(world, 0, 64, 0));
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.flags.allowed(any(), any(), any(), anyBoolean())).thenReturn(true);
        gates.rtp(player, "near");
        gates.random.cancel(id);            // the search ended (found nothing, say)
        gates.rtp(player, "far");
        verify(plugin).say(eq(player), eq("gate.cooldown"), any(Object[].class));
    }

    @SuppressWarnings("unchecked")
    @Test void givenRunOutCooldowns_whenGatesTickOnCleanupTick_thenOnlyRunningCooldownsStay() throws Exception {
        PortalsPlugin plugin = mock(PortalsPlugin.class);
        TravelGates gates = gates(plugin, new YamlConfiguration());
        var field = RandomTeleport.class.getDeclaredField("cooldowns");
        field.setAccessible(true);
        Map<String, Long> cooldowns = (Map<String, Long>) field.get(gates.random);
        cooldowns.put(UUID.randomUUID() + ":near", 150L);    // ran out before tick 200
        cooldowns.put(UUID.randomUUID() + ":far", 5000L);    // still running
        gates.tick(200);
        assertEquals(1, gates.random.cooldownEntries());
        assertTrue(cooldowns.containsValue(5000L));
    }
}
