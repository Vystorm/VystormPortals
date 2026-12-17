package at.esoren.vystormportals.portal;

import at.esoren.vystormportals.Portal;

import at.esoren.vystormportals.PortalSwitches;

import Vystorm.vystorm_core.visual.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Sends localized messages and honors legacy configuration overrides. Server thread only. */
final class PortalMessages {
    private final PortalsPlugin runtime;

    PortalMessages(PortalsPlugin runtime) { this.runtime = runtime; }

    /** German texts that 1.4.0 and older shipped in config.yml; only texts changed by the admin still override the language files. */
    static final Map<String, String> OLD_DEFAULTS = Map.ofEntries(
            Map.entry("denied", "Dafür fehlt dir die Berechtigung."),
            Map.entry("player-only", "Diesen Befehl im Spiel ausführen."),
            Map.entry("list", "Portale: {0}"),
            Map.entry("created", "Portal {0} angelegt. Mit /vportal link <Name> <Ziel> verbinden."),
            Map.entry("linked", "{0} und {1} sind in beide Richtungen verbunden."),
            Map.entry("deleted", "Portal {0} entfernt."),
            Map.entry("updated", "Portal {0} aktualisiert."),
            Map.entry("invalid", "Ungültige Eingabe: {0}"),
            Map.entry("failed", "Speichern fehlgeschlagen. Bisheriger Stand bleibt erhalten; siehe Serverlog."),
            Map.entry("warming", "Portal öffnet in {0} Sekunden. Zum Abbrechen weggehen."),
            Map.entry("unavailable", "Die Zielwelt ist nicht geladen."),
            Map.entry("unsafe", "Der Ausgang ist nicht geladen oder nicht sicher begehbar."),
            Map.entry("cancelled", "Die Teleportation wurde von einem anderen Plugin abgebrochen."),
            Map.entry("usage", "/vportal create <Name> [Breite Höhe] | link <Name> <Ziel> | delete <Name> | access <Name> public/private | warmup <Name> <Ticks> | list")
    );
    void say(CommandSender sender, String key, Object... args) {
        String custom = runtime.getConfig().getString("messages." + key);
        if (custom != null && !custom.equals(OLD_DEFAULTS.get(key)) || runtime.lang == null) {
            String text = custom == null ? key : custom;
            for (int i = 0; i < args.length; i++) text = text.replace("{" + i + "}", String.valueOf(args[i]));
            runtime.core.compat().platform().sendMessage(sender, "[VystormPortals] " + text);
            return;
        }
        Object[] pairs = new Object[args.length * 2];
        for (int i = 0; i < args.length; i++) {
            pairs[2 * i] = Integer.toString(i);
            pairs[2 * i + 1] = args[i];
        }
        runtime.core.compat().platform().sendMessage(sender, net.kyori.adventure.text.Component.text("[VystormPortals] ", net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY).append(runtime.lang.component(sender, key, pairs)));
    }
    /** The text {@link #say} sends, as plain text without the prefix (1.27.0: the status line of the homes and warps screen). */
    String sayText(CommandSender sender, String key, Object... args) {
        String custom = runtime.getConfig().getString("messages." + key);
        if (custom != null && !custom.equals(OLD_DEFAULTS.get(key)) || runtime.lang == null) {
            String text = custom == null ? key : custom;
            for (int i = 0; i < args.length; i++) text = text.replace("{" + i + "}", String.valueOf(args[i]));
            return text;
        }
        Object[] pairs = new Object[args.length * 2];
        for (int i = 0; i < args.length; i++) {
            pairs[2 * i] = Integer.toString(i);
            pairs[2 * i + 1] = args[i];
        }
        return runtime.lang.plain(sender, key, pairs);
    }
    /** "This needs <name> (<path>), which is switched off on this server." for a feature that depends on {@code path} (1.24.1). */
    void needs(CommandSender sender, String path) {
        runtime.say(sender, PortalSwitches.NEEDS, runtime.plain(sender, PortalSwitches.labelKey(path)), path);
    }
    /** A language text as plain string (key itself without the language system). */
    String plain(CommandSender sender, String key) {
        return runtime.lang == null ? key : runtime.lang.plain(sender, key);
    }
    /** A language text in the action bar; {0}, {1}… are the arguments. */
    void actionBar(Player player, String key, Object... args) {
        if (runtime.lang == null) return;
        Object[] pairs = new Object[args.length * 2];
        for (int i = 0; i < args.length; i++) {
            pairs[2 * i] = Integer.toString(i);
            pairs[2 * i + 1] = args[i];
        }
        runtime.core.compat().platform().sendActionBar(player, runtime.lang.component(player, key, pairs));
    }
}
