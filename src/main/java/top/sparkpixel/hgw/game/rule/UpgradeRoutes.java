package top.sparkpixel.hgw.game.rule;

import top.sparkpixel.hgw.game.rule.ItemKind.Metal;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Equipment upgrade routes and value tables (Rules §9, §10.1). Pure data + pure logic, no Bukkit dependency.
 * <p>
 * Each route consists of several "steps": {@code from → to} represents the equipment's upgrade stage (T0…T7 in rule §8.4).
 * The template cost of the first step is expressed by the route's own unlock template ({@link Route#template()} being null means that route consumes no template,
 * such as the mace's three main lines and wind burst line, which consume the other two "unlock" routes).
 */
public final class UpgradeRoutes {

    /** Configurable options (places marked "configurable / optional" in the rules) */
    public record Options(boolean netherite, String bowSecondary, int efficiencyMaxTier) {
        public static final String BOW_INFINITY = "INFINITY";
        public static final String BOW_UNBREAKING = "UNBREAKING";

        public static Options defaults() {
            return new Options(true, BOW_INFINITY, 7);
        }

        public Options {
            if (efficiencyMaxTier < 1) {
                efficiencyMaxTier = 1;
            }
        }
    }

    public enum Route {
        PROTECTION("protection", TemplateType.PROTECTION),
        SHARPNESS("sharpness", TemplateType.SHARPNESS),
        ARCHERY("archery", TemplateType.ARCHERY),
        EFFICIENCY("efficiency", TemplateType.EFFICIENCY),
        CROSSBOW("crossbow", TemplateType.CROSSBOW),
        HARNESS("harness", TemplateType.HARNESS),
        /** Unlocks the mace upgrade tree (rule §9.5: mace template + 2D) */
        MAUL_UNLOCK("maul", TemplateType.MAUL),
        /** Unlocks the wind burst line (rule §9.5: wind burst template + 2WC) */
        MAUL_WIND_UNLOCK("maul_wind", TemplateType.WIND_BURST),
        MAUL_SHARPNESS("maul_sharpness", null),
        MAUL_DENSITY("maul_density", null),
        MAUL_BREACH("maul_breach", null),
        MAUL_WIND_BURST("maul_wind_burst", null);

        private final String id;
        private final TemplateType template;

        Route(String id, TemplateType template) {
            this.id = id;
            this.template = template;
        }

        public String id() {
            return id;
        }

        /** Template consumed by the first step; null means this route consumes no template */
        public TemplateType template() {
            return template;
        }

        public boolean isMaceLine() {
            return this == MAUL_SHARPNESS || this == MAUL_DENSITY || this == MAUL_BREACH || this == MAUL_WIND_BURST;
        }

        /** A route usable only for the mace */
        public boolean isMace() {
            return this == MAUL_UNLOCK || this == MAUL_WIND_UNLOCK || isMaceLine();
        }

        public static Route byId(String id) {
            if (id == null) {
                return null;
            }
            for (Route route : values()) {
                if (route.id.equals(id)) {
                    return route;
                }
            }
            return null;
        }
    }

    /** Enchantment result: id is the lowercase vanilla enchantment name, mapped to an {@code Enchantment} constant by the Bukkit adapter layer */
    public record Enchant(String id, int level) {
    }

    /** Material change: rule 9.1 "material can be upgraded to netherite", rule 9.2 optional material upgrade */
    public enum MaterialRule {
        NONE,
        /** This step always upgrades the material to netherite (disabled via {@link Options#netherite()} if netherite should not be introduced) */
        TO_NETHERITE,
        /** This step optionally consumes an extra 1NA to upgrade the material to netherite */
        OPTIONAL_NETHERITE
    }

    /**
     * An upgrade step.
     *
     * @param from             current stage
     * @param to                target stage
     * @param materials         additional materials
     * @param optionalMaterial  extra cost for the optional material upgrade (1NA for {@link MaterialRule#OPTIONAL_NETHERITE}, otherwise empty)
     * @param enchants          resulting enchantments (records the "final level", not the increment)
     * @param material          material change
     */
    public record Step(int from, int to, Cost materials, Cost optionalMaterial, List<Enchant> enchants,
                       MaterialRule material) {
        public boolean consumesTemplate() {
            return from == 0;
        }
    }

    private UpgradeRoutes() {
    }

    /** When netherite is not introduced, 1NA is replaced by 5I + 5C + 5W (legacy material economy) */
    public static final Cost NETHERITE_SUBSTITUTE = Cost.of(Currency.IRON, 5, Currency.COAL, 5, Currency.WOOD, 5);

    private static final Map<Route, List<Step>> TABLE = buildTable();

    private static Step step(Route route, int from, int to, String cost, MaterialRule material, Enchant... enchants) {
        Cost optional = material == MaterialRule.OPTIONAL_NETHERITE ? Cost.of(Currency.NETHERITE, 1) : Cost.empty();
        List<Step> steps = TABLE.get(route);
        Step value = new Step(from, to, Cost.parse(cost), optional, List.of(enchants), material);
        if (steps == null) {
            TABLE.put(route, new ArrayList<>(List.of(value)));
        } else {
            steps.add(value);
        }
        return value;
    }

    private static Enchant e(String id, int level) {
        return new Enchant(id, level);
    }

    private static Map<Route, List<Step>> buildTable() {
        Map<Route, List<Step>> table = new EnumMap<>(Route.class);
        for (Route route : Route.values()) {
            table.put(route, new ArrayList<>());
        }
        return table;
    }

    static {
        // Prices follow the legacy material economy: W = wood (OAK_LOG), C = coal, I = iron ingot, NA = netherite ingot
        // 9.1 Armor (per piece)
        step(Route.PROTECTION, 0, 1, "5I", MaterialRule.NONE, e("protection", 1));
        step(Route.PROTECTION, 1, 2, "7I+10C", MaterialRule.NONE, e("protection", 2));
        step(Route.PROTECTION, 2, 3, "10I+15C", MaterialRule.NONE, e("protection", 3));
        step(Route.PROTECTION, 3, 4, "12I+20C+15W", MaterialRule.NONE, e("protection", 4));
        step(Route.PROTECTION, 4, 5, "7NA+10I", MaterialRule.TO_NETHERITE, e("protection", 5));
        step(Route.PROTECTION, 5, 6, "15I+25C+25W", MaterialRule.NONE, e("protection", 6));
        step(Route.PROTECTION, 6, 7, "25I+35C+35W", MaterialRule.NONE, e("protection", 7));

        // 9.2 Sword / axe / spear
        step(Route.SHARPNESS, 0, 1, "5I", MaterialRule.NONE, e("sharpness", 1));
        step(Route.SHARPNESS, 1, 3, "8I+15W", MaterialRule.NONE, e("sharpness", 3));
        step(Route.SHARPNESS, 3, 5, "10I+10C+20W", MaterialRule.OPTIONAL_NETHERITE, e("sharpness", 5));
        step(Route.SHARPNESS, 5, 7, "8NA", MaterialRule.NONE, e("sharpness", 7));

        // 9.3 Bow (Infinity + Power; "Infinity" can be configured as "Unbreaking III")
        step(Route.ARCHERY, 0, 1, "5W", MaterialRule.NONE, e("infinity", 1), e("power", 1));
        step(Route.ARCHERY, 1, 3, "10W+5I", MaterialRule.NONE, e("infinity", 1), e("power", 3));
        step(Route.ARCHERY, 3, 5, "15W+10I+10C", MaterialRule.NONE, e("infinity", 1), e("power", 5));
        step(Route.ARCHERY, 5, 7, "20W+15I+15C", MaterialRule.NONE, e("infinity", 1), e("power", 7));

        // 9.4 Pickaxe (Efficiency VII is the design cap; configurable to V)
        step(Route.EFFICIENCY, 0, 1, "5I", MaterialRule.NONE, e("efficiency", 1));
        step(Route.EFFICIENCY, 1, 3, "10I+20W", MaterialRule.NONE, e("efficiency", 3));
        step(Route.EFFICIENCY, 3, 5, "15I+25W+15C", MaterialRule.NONE, e("efficiency", 5));
        step(Route.EFFICIENCY, 5, 7, "5NA+20C", MaterialRule.NONE, e("efficiency", 7));

        // 9.6 Crossbow (optional design, disabled by default)
        step(Route.CROSSBOW, 0, 1, "5I+5W", MaterialRule.NONE, e("quick_charge", 1));
        step(Route.CROSSBOW, 1, 3, "10I+10W+5C", MaterialRule.NONE, e("quick_charge", 3));
        step(Route.CROSSBOW, 3, 5, "15I+15W+10C", MaterialRule.NONE, e("quick_charge", 5), e("piercing", 2));
        step(Route.CROSSBOW, 5, 7, "20I+20W+20C", MaterialRule.NONE, e("quick_charge", 7), e("piercing", 4));

        // 10.1 Harness (legacy Ghast upgrade prices)
        step(Route.HARNESS, 0, 1, "20W", MaterialRule.NONE);
        step(Route.HARNESS, 1, 2, "30W+10I", MaterialRule.NONE);
        step(Route.HARNESS, 2, 3, "30I+20C", MaterialRule.NONE);
        step(Route.HARNESS, 3, 4, "5NA+20C+20W", MaterialRule.NONE);

        // 9.5 Mace: unlock + wind burst unlock
        step(Route.MAUL_UNLOCK, 0, 1, "10I+10C", MaterialRule.NONE);
        step(Route.MAUL_WIND_UNLOCK, 0, 1, "10W+10C", MaterialRule.NONE);

        // 9.5.1 Sharpness line
        step(Route.MAUL_SHARPNESS, 0, 1, "5I", MaterialRule.NONE, e("sharpness", 1));
        step(Route.MAUL_SHARPNESS, 1, 2, "8I+10W", MaterialRule.NONE, e("sharpness", 3));
        step(Route.MAUL_SHARPNESS, 2, 3, "12I+15W+10C", MaterialRule.NONE, e("sharpness", 5));
        step(Route.MAUL_SHARPNESS, 3, 4, "15I+20W+20C", MaterialRule.NONE, e("sharpness", 7));

        // 9.5.2 Density line
        step(Route.MAUL_DENSITY, 0, 1, "10C", MaterialRule.NONE, e("density", 2));
        step(Route.MAUL_DENSITY, 1, 2, "10C+5I", MaterialRule.NONE, e("density", 3));
        step(Route.MAUL_DENSITY, 2, 3, "15C+10I+10W", MaterialRule.NONE, e("density", 5));

        // 9.5.3 Breach line
        step(Route.MAUL_BREACH, 0, 1, "10W", MaterialRule.NONE, e("breach", 2));
        step(Route.MAUL_BREACH, 1, 2, "10W+5I", MaterialRule.NONE, e("breach", 3));
        step(Route.MAUL_BREACH, 2, 3, "15W+10I+10C", MaterialRule.NONE, e("breach", 4));

        // 9.5.4 Wind burst line (requires binding the wind burst template first)
        step(Route.MAUL_WIND_BURST, 0, 1, "10W+5C", MaterialRule.NONE, e("wind_burst", 1));
        step(Route.MAUL_WIND_BURST, 1, 2, "10W+5C+5I", MaterialRule.NONE, e("wind_burst", 2));
    }

    /** All steps of a route (with configurable options applied) */
    public static List<Step> steps(Route route, Options options) {
        if (route == null) {
            return List.of();
        }
        Options opts = options == null ? Options.defaults() : options;
        List<Step> raw = TABLE.getOrDefault(route, List.of());
        List<Step> result = new ArrayList<>(raw.size());
        for (Step step : raw) {
            if (route == Route.EFFICIENCY && step.to() > opts.efficiencyMaxTier()) {
                continue;
            }
            result.add(applyOptions(route, step, opts));
        }
        return List.copyOf(result);
    }

    private static Step applyOptions(Route route, Step step, Options options) {
        Cost materials = step.materials();
        MaterialRule material = step.material();
        Cost optional = step.optionalMaterial();
        if (!options.netherite()) {
            // Rule 9.1 / 9.2: substitute form when netherite is not introduced
            materials = materials.substitute(Currency.NETHERITE, NETHERITE_SUBSTITUTE);
            material = MaterialRule.NONE;
            optional = Cost.empty();
        }
        List<Enchant> enchants = step.enchants();
        if (route == Route.ARCHERY && Options.BOW_UNBREAKING.equalsIgnoreCase(options.bowSecondary())) {
            enchants = enchants.stream()
                    .map(enchant -> enchant.id().equals("infinity") ? e("unbreaking", 3) : enchant)
                    .toList();
        }
        return new Step(step.from(), step.to(), materials, optional, enchants, material);
    }

    /** The next step after the equipment's current stage; returns null when already maxed out */
    public static Step next(Route route, int currentTier, Options options) {
        for (Step step : steps(route, options)) {
            if (step.from() == currentTier) {
                return step;
            }
        }
        return null;
    }

    /** The route's maximum stage (with configurable options applied) */
    public static int maxTier(Route route, Options options) {
        int max = 0;
        for (Step step : steps(route, options)) {
            max = Math.max(max, step.to());
        }
        return max;
    }

    /** Primary upgrade route for an equipment category (rule §8.5: each equipment can bind only one primary upgrade route) */
    public static Route primaryRoute(ItemKind kind) {
        if (kind == null) {
            return null;
        }
        return switch (kind) {
            case HELMET, CHESTPLATE, LEGGINGS, BOOTS -> Route.PROTECTION;
            case SWORD, AXE, SPEAR -> Route.SHARPNESS;
            case BOW -> Route.ARCHERY;
            case PICKAXE -> Route.EFFICIENCY;
            case CROSSBOW -> Route.CROSSBOW;
            case MACE -> Route.MAUL_UNLOCK;
            case HARNESS -> Route.HARNESS;
            default -> null;
        };
    }

    /** All routes available to an equipment category (the mace includes the unlocks and four lines) */
    public static List<Route> routesFor(ItemKind kind) {
        List<Route> routes = new ArrayList<>();
        Route primary = primaryRoute(kind);
        if (primary == null) {
            return routes;
        }
        if (kind == ItemKind.MACE) {
            routes.add(Route.MAUL_UNLOCK);
            routes.add(Route.MAUL_WIND_UNLOCK);
            routes.add(Route.MAUL_SHARPNESS);
            routes.add(Route.MAUL_DENSITY);
            routes.add(Route.MAUL_BREACH);
            routes.add(Route.MAUL_WIND_BURST);
        } else {
            routes.add(primary);
        }
        return routes;
    }

    /** The mace's wind burst line requires completing the wind burst unlock first (see rule §9.5) */
    public static boolean requiresUnlock(Route route) {
        return route == Route.MAUL_WIND_BURST;
    }

    /** Stage names from rule §8.4: T0 base, T1 Reinforced I … T7 Reinforced VII (Roman numerals) */
    public static String roman(int tier) {
        return switch (tier) {
            case 0 -> "";
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            case 6 -> "VI";
            case 7 -> "VII";
            default -> String.valueOf(tier);
        };
    }

    /** Harness speed multiplier (rule §10.1: +25% / +50% / +100% / +100%) */
    public static double harnessSpeedMultiplier(int tier) {
        return switch (tier) {
            case 1 -> 1.25;
            case 2 -> 1.5;
            case 3, 4 -> 2.0;
            default -> 1.0;
        };
    }

    /** Harness "slow regeneration" starting at T4 (rule §10.1) */
    public static boolean harnessRegen(int tier) {
        return tier >= 4;
    }

    /** Material name after the material upgrade; returns null if the equipment has no corresponding metal version (e.g. leather, chainmail, or netherite, which is already the highest) */
    public static String upgradedMaterial(String material) {
        return Metal.of(material) == Metal.OTHER ? null : Metal.IRON.convert(material, Metal.NETHERITE);
    }
}
