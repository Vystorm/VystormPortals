package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.travel.TravelGates;
import at.esoren.vystormportals.travel.storage.TravelPoints;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.InputStream;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** 1.32.1: /vportal menu defaulthome and effects answer with a language text, no longer with a raw English line. */
class PreferenceRepliesTest {
    private static final String[] LANGUAGES = {"en", "de", "fr", "es", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el", "it", "pt_br", "ru", "zh_cn"};

    private static Player player(Set<String> tags) {
        Player player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(true);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getScoreboardTags()).thenReturn(tags);
        return player;
    }

    @Test void defaultHomeAndEffectsReplyThroughLanguageKeys() {
        PortalsPlugin plugin = TestCore.mode(CALLS_REAL_METHODS);
        doNothing().when(plugin).say(any(), anyString(), any(Object[].class));
        plugin.gates = mock(TravelGates.class);
        TravelPoints points = mock(TravelPoints.class);
        when(plugin.gates.points()).thenReturn(points);
        Player player = player(Set.of("vportal.home.old"));
        when(points.homes(player.getUniqueId())).thenReturn(new TreeMap<>(Map.of("base", mock(TravelPoints.Point.class))));

        plugin.preference(player, "defaulthome Base");
        verify(player).removeScoreboardTag("vportal.home.old");
        verify(player).addScoreboardTag("vportal.home.base");
        verify(plugin).say(player, "gate.default-home", "base");

        plugin.preference(player, "effects particles off");
        verify(player).addScoreboardTag("vportal.mute.particles");
        verify(plugin).say(player, "effects-particles-off");
        plugin.preference(player, "effects sound on");
        verify(player).removeScoreboardTag("vportal.mute.sound");
        verify(plugin).say(player, "effects-sound-on");

        verify(player, never()).sendMessage(anyString());
    }

    @Test void everyLanguageHasTheReplyTexts() throws Exception {
        for (String language : LANGUAGES) {
            YamlConfiguration yaml = new YamlConfiguration();
            try (InputStream in = getClass().getResourceAsStream("/lang/" + language + ".yml")) {
                yaml.loadFromString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            assertTrue(yaml.getString("gate.default-home", "").contains("{0}"), language);
            for (String kind : List.of("particles", "sound")) for (String state : List.of("on", "off"))
                assertFalse(yaml.getString("effects-" + kind + "-" + state, "").isBlank(), language + " " + kind + " " + state);
        }
    }
}
