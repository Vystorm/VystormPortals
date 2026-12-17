package at.esoren.vystormportals.integration;

import at.esoren.vystormportals.Portal;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderNamespace;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingInfo;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.bukkit.plugin.Plugin;

/**
 * The rankings of Vystorm Portals in the namespace {@code portals} (Core 0.67.0, capability
 * {@code placeholder-rankings}):
 * <ul>
 *   <li>{@code portals:travels}: trips through manual portals and travel gates, counted in {@link PlayerCounts}
 *       since 1.26.0;</li>
 *   <li>{@code portals:built}: manual portals each player owns, from portals.yml (the same number as
 *       {@code %vystorm_portals_portals_owned%}); private portals count too, but no portal name or place is shown.</li>
 * </ul>
 * The only class that mentions Core's ranking types; it is loaded only after {@link PortalsPlaceholders#rankings}
 * checked the capability, so the plugin still loads on an older Core.
 */
final class PortalsRankings {
    static final String TRAVELS = "travels", BUILT = "built";

    private PortalsRankings() {}

    static void apply(Plugin owner, PlaceholderInterface registry, boolean travelsOn, boolean builtOn, PlayerCounts counts,
                      Supplier<Map<String, Portal>> portals, Function<UUID, String> names, UnaryOperator<String> ref) {
        if (!travelsOn && !builtOn) {
            registry.namespace(PortalsPlaceholders.NAMESPACE).ifPresent(ns -> { ns.removeRanking(TRAVELS); ns.removeRanking(BUILT); });
            return;
        }
        PlaceholderNamespace ns = registry.register(owner, PortalsPlaceholders.NAMESPACE);
        if (travelsOn) ns.ranking(TRAVELS, RankingInfo.of(ref.apply("rankings.travels.label"), ref.apply("rankings.travels.description")),
                n -> counts.topTravels(n).stream().map(e -> new RankingSource.Row(e.getKey(), name(e.getValue().name), e.getValue().travels)).toList());
        else ns.removeRanking(TRAVELS);
        if (builtOn) ns.ranking(BUILT, RankingInfo.of(ref.apply("rankings.built.label"), ref.apply("rankings.built.description")),
                n -> built(portals.get(), names, n));
        else ns.removeRanking(BUILT);
    }

    /** Portals per owner, most first; ties keep the order of the first portal id. */
    static List<RankingSource.Row> built(Map<String, Portal> portals, Function<UUID, String> names, int n) {
        Map<UUID, Integer> owned = new LinkedHashMap<>();
        for (Portal portal : portals.values()) owned.merge(portal.owner(), 1, Integer::sum);
        List<RankingSource.Row> rows = new ArrayList<>(owned.size());
        owned.forEach((player, count) -> rows.add(new RankingSource.Row(player, name(names.apply(player)), count)));
        rows.sort(Comparator.comparingDouble(RankingSource.Row::value).reversed());
        return rows.size() > n ? rows.subList(0, n) : rows;
    }

    private static String name(String known) { return known == null || known.isBlank() ? "?" : known; }
}
