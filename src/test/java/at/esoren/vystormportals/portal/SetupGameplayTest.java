package at.esoren.vystormportals.portal;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._uiMethods.settings.SetupDefinition;
import Vystorm.vystorm_core._uiMethods.settings.SetupDefinition.Target;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** VystormPortals's setup.yml gameplay section (Core 0.84.0): parsed by Core against the shipped config.yml. */
class SetupGameplayTest {
    private static final List<String> SWITCHES = List.of(
            "instant-travel",
            "nether-portals.enabled",
            "nether-portals.prepare-counterpart",
            "nether-portals.match-size",
            "end-portals.enabled",
            "end-portals.prepare-arrival-platform",
            "end-portals.generate-destination-chunks",
            "manual-portals.enabled",
            "flat-portals.enabled",
            "doors.enabled",
            "trips.enabled",
            "opening-hours.enabled",
            "entity-travel.enabled",
            "entity-travel.objects",
            "entity-travel.tnt-and-falling-blocks",
            "entity-travel.private-hunters",
            "entity-travel.projectiles",
            "entity-travel.mobs",
            "entity-travel.vehicles",
            "travel-gates.enabled",
            "travel-gates.return",
            "travel-gates.floor-gates",
            "travel-gates.entities",
            "travel-gates.bring-from-home",
            "travel-gates.homes.enabled",
            "travel-gates.warps.enabled",
            "travel-gates.warps.take-others-along",
            "travel-gates.energy.enabled",
            "travel-gates.upgrades.enabled",
            "spawn.enabled",
            "spawn.use-gate",
            "spawn.energy",
            "spawn.take-others-along",
            "spawn.on-first-join",
            "spawn.on-join",
            "spawn.on-respawn");
    private static final List<String> INERT_SWITCHES = List.of();
    private static final List<String> GROUPS = List.of("instant",
            "nether",
            "end",
            "built",
            "entities",
            "gates",
            "spawn");
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el", "it", "pt_br", "ru", "zh_cn");

    private static SetupDefinition setup() throws SetupDefinition.Invalid {
        return SetupDefinition.fromResources(Path.of("src/main/resources"));
    }

    @Test
    void wholeSetupIsAcceptedByCore() throws Exception {
        SetupDefinition setup = setup();
        assertTrue(setup.gameplay().declared());
        assertFalse(setup.questions().isEmpty(), "the existing questions stay");
    }

    @Test
    void everyGameplaySwitchIsDeclared() throws Exception {
        var gameplay = setup().gameplay();
        for (String path : SWITCHES)
            assertTrue(gameplay.switches().contains(new Target("config.yml", path)), path);
        assertEquals(SWITCHES.size(), gameplay.switches().size(), "no switch beyond the list");
        for (String path : INERT_SWITCHES)
            assertEquals(false, gameplay.inert().get(new Target("config.yml", path)), path);
    }

    @Test
    void freshInstallHasEverythingOff() throws Exception {
        var gameplay = setup().gameplay();
        var inert = gameplay.inertValues();
        for (Target t : gameplay.switches()) assertEquals(false, inert.get(t), t.toString());
        for (String path : INERT_SWITCHES) assertEquals(false, inert.get(new Target("config.yml", path)), path);
        assertEquals(SWITCHES.size() + INERT_SWITCHES.size(), inert.size());
    }

    @Test
    void anyGroupOnRestoresTheMasterSwitch() throws Exception {
        var gameplay = setup().gameplay();
        for (String id : GROUPS) {
            var values = gameplay.values(Set.of(id), t -> Boolean.TRUE);
            for (String path : INERT_SWITCHES) assertEquals(true, values.get(new Target("config.yml", path)), id + " " + path);
            for (Target t : gameplay.group(id).switches()) assertEquals(true, values.get(t), id + " " + t);
        }
    }

    @Test
    void groupsPresetsAndTexts() throws Exception {
        var gameplay = setup().gameplay();
        assertEquals(GROUPS, gameplay.groups().stream().map(SetupDefinition.Group::id).toList());
        for (var group : gameplay.groups()) {
            for (String lang : LANGUAGES) {
                assertFalse(group.label().getOrDefault(lang, "").isBlank(), group.id() + " label " + lang);
                assertFalse(group.description().getOrDefault(lang, "").isBlank(), group.id() + " description " + lang);
            }
        }
        assertFalse(gameplay.presets().isEmpty());
        for (var preset : gameplay.presets()) {
            for (String lang : LANGUAGES) assertFalse(preset.label().getOrDefault(lang, "").isBlank(), preset.id() + " " + lang);
            for (String id : preset.groups()) assertNotNull(gameplay.group(id), preset.id() + " -> " + id);
            assertNotNull(gameplay.groupsOf(preset.id()));
        }
        assertTrue(gameplay.groups().stream().anyMatch(SetupDefinition.Group::recommended));
    }
}
