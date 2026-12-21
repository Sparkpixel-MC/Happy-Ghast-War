package top.sparkpixel.hgw.game.rule;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Per-team purchase limits for each template type (Rules §8.5 / §16 {@code setuplimit}) and per-match purchase counts. Pure logic.
 * <p>
 * Limits are per team: all members of the same team share one quota. 0 means selling is unrestricted; negative or misconfigured values fall back to the default.
 */
public final class TemplateLimits {

    private static final Map<TemplateType, Integer> DEFAULTS = buildDefaults();

    private static Map<TemplateType, Integer> buildDefaults() {
        Map<TemplateType, Integer> map = new EnumMap<>(TemplateType.class);
        map.put(TemplateType.PROTECTION, 4);
        map.put(TemplateType.SHARPNESS, 4);
        map.put(TemplateType.ARCHERY, 3);
        map.put(TemplateType.EFFICIENCY, 3);
        map.put(TemplateType.MAUL, 2);
        map.put(TemplateType.WIND_BURST, 2);
        map.put(TemplateType.HARNESS, 2);
        map.put(TemplateType.CROSSBOW, 3);
        return map;
    }

    /** Rule-recommended values: 4 / 4 / 3 / 3 / 2 / 2 / 2 (the crossbow template is an optional design and defaults to 3) */
    public static int defaultLimit(TemplateType type) {
        return DEFAULTS.getOrDefault(type, 0);
    }

    private final Map<TemplateType, Integer> limits;

    public TemplateLimits(Map<TemplateType, Integer> limits) {
        Map<TemplateType, Integer> copy = new EnumMap<>(TemplateType.class);
        for (TemplateType type : TemplateType.values()) {
            Integer configured = limits == null ? null : limits.get(type);
            copy.put(type, configured == null || configured < 0 ? defaultLimit(type) : configured);
        }
        this.limits = copy;
    }

    public static TemplateLimits defaults() {
        return new TemplateLimits(Map.of());
    }

    /** Per-team purchase limit; 0 means unlimited */
    public int limit(TemplateType type) {
        return limits.getOrDefault(type, 0);
    }

    /** Whether a team can still buy another template of this type */
    public boolean canPurchase(int purchased, TemplateType type) {
        int limit = limit(type);
        return limit <= 0 || purchased < limit;
    }

    /** Per-match purchase counts (keyed by team identifier) */
    public static final class Tracker {
        private final Map<String, Map<TemplateType, Integer>> purchased = new HashMap<>();

        public int purchased(String team, TemplateType type) {
            Map<TemplateType, Integer> byType = purchased.get(team);
            return byType == null ? 0 : byType.getOrDefault(type, 0);
        }

        /** Record one purchase; returns the count after recording */
        public int record(String team, TemplateType type) {
            return purchased.computeIfAbsent(team, key -> new EnumMap<>(TemplateType.class)).merge(type, 1, Integer::sum);
        }

        /** Check whether a purchase is allowed based on the limit */
        public boolean canPurchase(String team, TemplateType type, TemplateLimits limits) {
            return limits.canPurchase(purchased(team, type), type);
        }

        /** Total purchased count for a team (shown as "template uses" in the result GUI) */
        public int total(String team) {
            Map<TemplateType, Integer> byType = purchased.get(team);
            if (byType == null) {
                return 0;
            }
            int total = 0;
            for (int amount : byType.values()) {
                total += amount;
            }
            return total;
        }

        public void clear() {
            purchased.clear();
        }
    }
}
