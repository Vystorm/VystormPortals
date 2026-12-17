package at.esoren.vystormportals.portal;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.AreaFlag;
import Vystorm.vystorm_core.visual.Point3;
import Vystorm.vystorm_core.visual.ViewFrame;
import java.util.EnumMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Internal, not API. */
public interface PortalFlags {
    enum Key {
        USE("portals-use"), CREATE("portals-create"), ENTITIES("entity-travel"),
        GATES("travel-gates"), COMMANDS("teleport-commands");

        final String id;
        Key(String id) { this.id = id; }
    }

    PortalFlags NONE = (key, player, at, tell) -> true;

    static PortalFlags register(API core, Plugin plugin, Lang lang) {
        if (core == null) return NONE;
        try {
            if (!CoreApi.has(CoreApi.Capability.AREA_FLAGS)) return NONE;
        } catch (NoSuchMethodError olderCore) {
            return NONE;
        }
        return new Registered(core, plugin, lang);
    }

    boolean allowed(Key key, Player player, Location at, boolean tell);

    static Location origin(World world, ViewFrame frame) {
        Point3 at = frame.origin();
        return new Location(world, at.x(), at.y(), at.z());
    }

    final class Registered implements PortalFlags {
        private final EnumMap<Key, AreaFlag> flags = new EnumMap<>(Key.class);

        Registered(API core, Plugin plugin, Lang lang) {
            var registry = core.area().flags();
            for (Key key : Key.values()) {
                String label = "area-flag." + key.id;
                flags.put(key, registry.register(plugin, key.id,
                        key == Key.ENTITIES ? AreaFlag.Kind.WORLD : AreaFlag.Kind.PLAYER,
                        lang == null ? key.id : lang.ref(label), lang == null ? key.id : lang.ref(label + "-desc")));
            }
        }

        @Override public boolean allowed(Key key, Player player, Location at, boolean tell) {
            AreaFlag flag = flags.get(key);
            if (key == Key.ENTITIES) return flag.allowed(at);
            return tell ? flag.allowedOrTell(player, at) : flag.allowed(player, at);
        }
    }
}
