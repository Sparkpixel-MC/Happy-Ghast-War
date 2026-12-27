package top.sparkpixel.hgw.game.rule;

import org.junit.jupiter.api.Test;
import top.sparkpixel.hgw.game.rule.CrateLoot.CrateTier;
import top.sparkpixel.hgw.game.rule.CrateLoot.Loot;
import top.sparkpixel.hgw.game.rule.CrateLoot.LootKind;
import top.sparkpixel.hgw.game.rule.DropRules.Stack;
import top.sparkpixel.hgw.game.rule.DropRules.Tag;
import top.sparkpixel.hgw.game.rule.ItemKind.Metal;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes.MaterialRule;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes.Options;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes.Route;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes.Step;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Rule-system pure logic (V1). Maps one-to-one to the value tables in GAME_RULES §6–§13.
 */
class RuleSystemsTest {

    private static final Function<Currency, Integer> NOTHING = currency -> 0;

    // ---------------------------------------------------------------- Cost

    @Test
    void costParsesRuleNotation() {
        assertEquals(Cost.of(Currency.DIAMOND, 2, Currency.EMERALD, 8), Cost.parse("8E+2D"), "顺序不影响相等判断");
        assertEquals(Cost.of(Currency.HEAVY_CORE, 1, Currency.DIAMOND, 3, Currency.EMERALD, 6), Cost.parse("1HC + 3D + 6E"));
        assertEquals(Cost.of(Currency.NETHERITE, 1), Cost.parse("NA"));
        assertEquals(Cost.of(Currency.WIND_CHARGE, 2), Cost.parse(" 2wc "));
        assertEquals(Cost.of(Currency.WOOD, 15, Currency.COAL, 10, Currency.IRON, 5), Cost.parse("15W+10C+5I"));
        assertEquals(Cost.of(Currency.WOOD, 5), Cost.parse("5w"));
        assertTrue(Cost.parse("").isEmpty());
        assertEquals("2D+8E", Cost.parse("2D+8E").format(), "保持规则表的书写顺序");
        assertEquals("8E+2D", Cost.parse("8E+2D").format());
    }

    @Test
    void costRejectsUnknownCodes() {
        assertThrows(IllegalArgumentException.class, () -> Cost.parse("8X"));
        assertThrows(IllegalArgumentException.class, () -> Cost.parse("0E"));
        assertThrows(IllegalArgumentException.class, () -> Cost.parse("aE"));
    }

    @Test
    void costSubstitutionMatchesRule911() {
        Cost cost = Cost.parse("1NA+10I");
        assertEquals(Cost.parse("15I+5C+5W"), cost.substitute(Currency.NETHERITE, UpgradeRoutes.NETHERITE_SUBSTITUTE));
        assertEquals(Cost.parse("2E"), Cost.parse("2E").substitute(Currency.NETHERITE, UpgradeRoutes.NETHERITE_SUBSTITUTE),
                "不含该货币时原样返回");
    }

    @Test
    void costReportsMissingAmounts() {
        Cost cost = Cost.parse("1HC+3D+6E");
        Function<Currency, Integer> wallet = currency -> switch (currency) {
            case EMERALD -> 10;
            case DIAMOND -> 1;
            default -> 0;
        };
        assertFalse(cost.isAffordable(wallet));
        assertEquals(Map.of(Currency.HEAVY_CORE, 1, Currency.DIAMOND, 2), cost.missing(wallet));
        assertTrue(cost.isAffordable(currency -> 99));
    }

    // ---------------------------------------------------------------- Upgrade routes

    @Test
    void protectionTableMatchesRule91() {
        List<Step> steps = UpgradeRoutes.steps(Route.PROTECTION, null);
        assertEquals(7, steps.size());
        String[] costs = {"5I", "7I+10C", "10I+15C", "12I+20C+15W", "7NA+10I", "15I+25C+25W", "25I+35C+35W"};
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            assertEquals(i, step.from());
            assertEquals(i + 1, step.to());
            assertEquals(costs[i], step.materials().format());
            assertEquals(i + 1, step.enchants().get(0).level());
            assertEquals("protection", step.enchants().get(0).id());
        }
        assertEquals(MaterialRule.TO_NETHERITE, steps.get(4).material());
        assertEquals(MaterialRule.NONE, steps.get(0).material());
    }

    @Test
    void sharpnessTableJumpsTwoTiersAtATime() {
        List<Step> steps = UpgradeRoutes.steps(Route.SHARPNESS, null);
        assertEquals(List.of(1, 3, 5, 7), steps.stream().map(Step::to).toList());
        assertEquals("8I+15W", steps.get(1).materials().format());
        assertEquals(MaterialRule.OPTIONAL_NETHERITE, steps.get(2).material());
        assertEquals(Cost.of(Currency.NETHERITE, 1), steps.get(2).optionalMaterial());
        assertEquals("8NA", steps.get(3).materials().format());
    }

    @Test
    void bowKeepsInfinityAndGainsPower() {
        for (Step step : UpgradeRoutes.steps(Route.ARCHERY, null)) {
            assertTrue(step.enchants().stream().anyMatch(enchant -> enchant.id().equals("infinity")));
        }
        assertEquals(List.of(1, 3, 5, 7), UpgradeRoutes.steps(Route.ARCHERY, null).stream()
                .map(step -> step.enchants().get(1).level()).toList());

        Options weakened = new Options(true, Options.BOW_UNBREAKING, 7);
        Step first = UpgradeRoutes.steps(Route.ARCHERY, weakened).get(0);
        assertEquals("unbreaking", first.enchants().get(0).id());
        assertEquals(3, first.enchants().get(0).level());
    }

    @Test
    void efficiencyCapCanBeLoweredToFive() {
        assertEquals(7, UpgradeRoutes.maxTier(Route.EFFICIENCY, null));
        Options capped = new Options(true, Options.BOW_INFINITY, 5);
        assertEquals(5, UpgradeRoutes.maxTier(Route.EFFICIENCY, capped));
        assertNull(UpgradeRoutes.next(Route.EFFICIENCY, 5, capped));
        assertNotNull(UpgradeRoutes.next(Route.EFFICIENCY, 5, null));
    }

    @Test
    void netheriteCanBeDisabled() {
        Options noNetherite = new Options(false, Options.BOW_INFINITY, 7);
        Step armor = UpgradeRoutes.next(Route.PROTECTION, 4, noNetherite);
        assertEquals(Cost.parse("45I+35C+35W"), armor.materials(), "7NA 被替换为 35I+35C+35W，同类材料合并计数");
        assertEquals(MaterialRule.NONE, armor.material());
        Step sword = UpgradeRoutes.next(Route.SHARPNESS, 3, noNetherite);
        assertTrue(sword.optionalMaterial().isEmpty());
        assertEquals(MaterialRule.NONE, sword.material());
    }

    @Test
    void maceTreeMatchesRule95() {
        assertEquals(Cost.parse("10I+10C"), UpgradeRoutes.next(Route.MAUL_UNLOCK, 0, null).materials());
        assertEquals(Cost.parse("10W+10C"), UpgradeRoutes.next(Route.MAUL_WIND_UNLOCK, 0, null).materials());
        assertEquals(List.of("5I", "8I+10W", "12I+15W+10C", "15I+20W+20C"), UpgradeRoutes.steps(Route.MAUL_SHARPNESS, null).stream()
                .map(step -> step.materials().format()).toList());
        assertEquals(List.of("10C", "10C+5I", "15C+10I+10W"), UpgradeRoutes.steps(Route.MAUL_DENSITY, null).stream()
                .map(step -> step.materials().format()).toList());
        assertEquals(List.of("10W", "10W+5I", "15W+10I+10C"), UpgradeRoutes.steps(Route.MAUL_BREACH, null).stream()
                .map(step -> step.materials().format()).toList());
        assertEquals(List.of("10W+5C", "10W+5C+5I"), UpgradeRoutes.steps(Route.MAUL_WIND_BURST, null).stream()
                .map(step -> step.materials().format()).toList());
        assertEquals(4, UpgradeRoutes.next(Route.MAUL_BREACH, 2, null).enchants().get(0).level());
        assertTrue(UpgradeRoutes.requiresUnlock(Route.MAUL_WIND_BURST));
        assertFalse(UpgradeRoutes.requiresUnlock(Route.MAUL_DENSITY));
    }

    @Test
    void harnessTableMatchesRule101() {
        List<Step> steps = UpgradeRoutes.steps(Route.HARNESS, null);
        assertEquals(List.of("20W", "30W+10I", "30I+20C", "5NA+20C+20W"), steps.stream().map(step -> step.materials().format()).toList());
        assertEquals(1.25, UpgradeRoutes.harnessSpeedMultiplier(1));
        assertEquals(1.5, UpgradeRoutes.harnessSpeedMultiplier(2));
        assertEquals(2.0, UpgradeRoutes.harnessSpeedMultiplier(3));
        assertEquals(2.0, UpgradeRoutes.harnessSpeedMultiplier(4));
        assertEquals(1.0, UpgradeRoutes.harnessSpeedMultiplier(0));
        assertFalse(UpgradeRoutes.harnessRegen(3));
        assertTrue(UpgradeRoutes.harnessRegen(4));
    }

    @Test
    void everyStepIsAffordableByItsOwnDefinition() {
        for (Route route : Route.values()) {
            for (Step step : UpgradeRoutes.steps(route, null)) {
                assertTrue(step.materials().isAffordable(currency -> step.materials().get(currency)), route.id());
                assertTrue(step.to() > step.from(), route.id());
            }
        }
    }

    @Test
    void equipmentKindsAndTemplatesAreMatched() {
        assertEquals(ItemKind.SPEAR, ItemKind.ofMaterial("IRON_SPEAR"));
        assertEquals(ItemKind.MACE, ItemKind.ofMaterial("MACE"));
        assertEquals(ItemKind.CHESTPLATE, ItemKind.ofMaterial("NETHERITE_CHESTPLATE"));
        assertEquals(ItemKind.HELMET, ItemKind.ofMaterial("TURTLE_HELMET"));
        assertEquals(ItemKind.HARNESS, ItemKind.ofMaterial("RED_HARNESS"));
        assertEquals(ItemKind.OTHER, ItemKind.ofMaterial("SHIELD"));

        assertTrue(ItemKind.SPEAR.accepts(TemplateType.SHARPNESS));
        assertFalse(ItemKind.SPEAR.accepts(TemplateType.PROTECTION));
        assertTrue(ItemKind.BOOTS.accepts(TemplateType.PROTECTION), "护甲每件独立绑定保护模板");
        assertTrue(ItemKind.MACE.accepts(TemplateType.MAUL));
        assertTrue(ItemKind.MACE.accepts(TemplateType.WIND_BURST), "重锤可额外绑定风爆模板");
        assertFalse(ItemKind.BOW.accepts(TemplateType.SHARPNESS));
        assertTrue(ItemKind.HARNESS.accepts(TemplateType.HARNESS));

        assertEquals(Route.PROTECTION, UpgradeRoutes.primaryRoute(ItemKind.LEGGINGS));
        assertEquals(Route.MAUL_UNLOCK, UpgradeRoutes.primaryRoute(ItemKind.MACE));
        assertEquals("NETHERITE_SPEAR", UpgradeRoutes.upgradedMaterial("IRON_SPEAR"));
        assertEquals("NETHERITE_CHESTPLATE", UpgradeRoutes.upgradedMaterial("DIAMOND_CHESTPLATE"));
        assertNull(UpgradeRoutes.upgradedMaterial("LEATHER_CHESTPLATE"));
        assertEquals(Metal.DIAMOND, Metal.of("DIAMOND_SWORD"));
    }

    @Test
    void tierNamesUseRomanNumerals() {
        assertEquals("", UpgradeRoutes.roman(0));
        assertEquals("I", UpgradeRoutes.roman(1));
        assertEquals("VII", UpgradeRoutes.roman(7));
    }

    @Test
    void templateTypeAcceptsIdsAndChineseNames() {
        assertEquals(TemplateType.MAUL, TemplateType.byId("maul"));
        assertEquals(TemplateType.MAUL, TemplateType.byId("重锤模板"));
        assertEquals(TemplateType.WIND_BURST, TemplateType.byId("wind_burst"));
        assertEquals(TemplateType.HARNESS, TemplateType.byId("挽具"));
        assertNull(TemplateType.byId("unknown"));
        assertEquals(CrateLoot.shardPool(), List.of(TemplateType.PROTECTION, TemplateType.SHARPNESS,
                TemplateType.ARCHERY, TemplateType.EFFICIENCY), "重锤/风爆/挽具不能由碎片获得");
    }

    // ---------------------------------------------------------------- Shop

    @Test
    void shopPricesMatchRule71() {
        ShopCatalog shop = ShopCatalog.build(null, false);
        Map<String, String> expected = Map.ofEntries(
                Map.entry("iron_sword", "5I"), Map.entry("iron_axe", "5I"), Map.entry("iron_spear", "5I"),
                Map.entry("bow", "5W"), Map.entry("crossbow", "5I+5W"), Map.entry("iron_pickaxe", "5I"),
                Map.entry("iron_helmet", "3I"), Map.entry("iron_chestplate", "5I"), Map.entry("iron_leggings", "4I"),
                Map.entry("iron_boots", "3I"), Map.entry("mace", "10I+15C"),
                Map.entry("diamond", "8I+8C"), Map.entry("heavy_core", "15I+15C+10W"), Map.entry("wind_charge", "10W+10C"),
                Map.entry("netherite_ingot", "15I+15C+15W"), Map.entry("template_shard", "5W+5C+5I"),
                Map.entry("template_protection", "4E+10I"), Map.entry("template_sharpness", "4E+10I"),
                Map.entry("template_archery", "3E+10W"), Map.entry("template_efficiency", "3E+8I+10W"),
                Map.entry("template_maul", "6E+1D+14I"), Map.entry("template_wind_burst", "5E+1D+10W"),
                Map.entry("template_harness", "5E+1D+10W"), Map.entry("arrow", "1W"));
        expected.forEach((id, price) -> assertEquals(price, shop.find(id).orElseThrow().price().format(), id));
        assertEquals("5I+5W", shop.find("crossbow").orElseThrow().price().format(), "“弩”是装备商品");
        assertTrue(shop.templateItem(TemplateType.CROSSBOW).isEmpty(), "弩术模板默认不启用");
        assertTrue(shop.templateItem(TemplateType.MAUL).isPresent());
        assertEquals(ShopCatalog.Category.UNIQUE, shop.find("catapult").orElseThrow().category());
    }

    @Test
    void shopAppliesPriceOverridesAndOptionalCrossbowTemplate() {
        ShopCatalog shop = ShopCatalog.build(id -> id.equals("template_protection") ? Cost.parse("6E") : null, true);
        assertEquals("6E", shop.templateItem(TemplateType.PROTECTION).orElseThrow().price().format());
        assertEquals("4E+10I", shop.templateItem(TemplateType.SHARPNESS).orElseThrow().price().format());
        assertEquals("5I", shop.find("iron_sword").orElseThrow().price().format(), "未覆盖的商品沿用默认价");
        assertEquals(TemplateType.CROSSBOW,
                TemplateType.byId(shop.templateItem(TemplateType.CROSSBOW).orElseThrow().payload()));
    }

    // ---------------------------------------------------------------- Template limits

    @Test
    void templateLimitsMatchRule85() {
        TemplateLimits limits = TemplateLimits.defaults();
        assertEquals(4, limits.limit(TemplateType.PROTECTION));
        assertEquals(4, limits.limit(TemplateType.SHARPNESS));
        assertEquals(3, limits.limit(TemplateType.ARCHERY));
        assertEquals(3, limits.limit(TemplateType.EFFICIENCY));
        assertEquals(2, limits.limit(TemplateType.MAUL));
        assertEquals(2, limits.limit(TemplateType.WIND_BURST));
        assertEquals(2, limits.limit(TemplateType.HARNESS));

        TemplateLimits.Tracker tracker = new TemplateLimits.Tracker();
        assertTrue(tracker.canPurchase("RED", TemplateType.MAUL, limits));
        tracker.record("RED", TemplateType.MAUL);
        tracker.record("RED", TemplateType.MAUL);
        assertFalse(tracker.canPurchase("RED", TemplateType.MAUL, limits));
        assertTrue(tracker.canPurchase("BLUE", TemplateType.MAUL, limits), "上限按队伍分别计算");

        TemplateLimits unlimited = new TemplateLimits(Map.of(TemplateType.MAUL, 0));
        assertTrue(unlimited.canPurchase(99, TemplateType.MAUL), "0 表示不限制");
        assertEquals(TemplateLimits.defaultLimit(TemplateType.HARNESS),
                new TemplateLimits(Map.of(TemplateType.HARNESS, -5)).limit(TemplateType.HARNESS), "负数回退默认值");
    }

    // ---------------------------------------------------------------- Crates and shards

    @Test
    void crateLootIsFullAndUsesCoreResources() {
        Random random = new Random(20261220L);
        int runs = 2000;
        for (int i = 0; i < runs; i++) {
            List<Loot> loot = CrateLoot.roll(CrateTier.NORMAL, random, null);
            assertTrue(loot.size() >= 12, "普通箱应至少有 12 格不同物品");
            assertTrue(loot.stream().anyMatch(l -> l.kind() == LootKind.CURRENCY && l.id().equals("WOOD")));
            assertTrue(loot.stream().anyMatch(l -> l.kind() == LootKind.CURRENCY && l.id().equals("COAL")));
            assertTrue(loot.stream().anyMatch(l -> l.kind() == LootKind.CURRENCY && l.id().equals("IRON")));
            assertTrue(loot.stream().allMatch(l -> l.amount() > 0 && l.kind() != LootKind.TEMPLATE && l.kind() != LootKind.UNIQUE));
        }
    }

    @Test
    void rareAndCenterCratesAreRicher() {
        Random random = new Random(7L);
        int runs = 2000;
        int centerTemplates = 0, centerUniques = 0;
        for (int i = 0; i < runs; i++) {
            List<Loot> rare = CrateLoot.roll(CrateTier.RARE, random, null);
            assertTrue(rare.size() >= 13, "稀有箱应至少有 13 格不同物品");
            assertTrue(rare.stream().anyMatch(l -> l.kind() == LootKind.CURRENCY && l.id().equals("WOOD")));
            assertTrue(rare.stream().anyMatch(l -> l.kind() == LootKind.CURRENCY && l.id().equals("IRON")));

            CrateLoot.Settings settings = new CrateLoot.Settings(0.5, List.of(), List.of("catapult", "teleport_hook"));
            List<Loot> center = CrateLoot.roll(CrateTier.CENTER, random, settings);
            assertTrue(center.size() >= 12, "中心箱应至少有 12 格不同物品");
            assertEquals(2, amount(center, "DIAMOND"));
            assertEquals(1, amount(center, "HEAVY_CORE"));
            Loot template = center.stream().filter(l -> l.kind() == LootKind.TEMPLATE).findFirst().orElse(null);
            if (template != null) {
                centerTemplates++;
                assertTrue(TemplateType.byId(template.id()).isRuleTemplate(), "中心箱只掉规则 7 种模板");
            }
            if (center.stream().anyMatch(l -> l.kind() == LootKind.UNIQUE)) {
                centerUniques++;
            }
        }
        assertNear(0.20, centerTemplates / (double) runs, 0.03);
        assertNear(0.50, centerUniques / (double) runs, 0.05);
    }

    @Test
    void shardsCraftOnlyBasicTemplates() {
        Random random = new Random(42L);
        for (int i = 0; i < 500; i++) {
            assertTrue(CrateLoot.rollShardTemplate(random).isShardCraftable());
        }
        assertEquals(3, CrateLoot.SHARDS_PER_TEMPLATE);
        assertEquals(7, CrateLoot.ruleTemplates().size());
    }

    // ---------------------------------------------------------------- Death drops

    @Test
    void deathDropsHalfOfResourcesAndAllUniques() {
        List<Stack> inventory = List.of(
                new Stack("EMERALD", 9, Set.of(), Currency.EMERALD, false),
                new Stack("EMERALD", 3, Set.of(), Currency.EMERALD, false),
                new Stack("DIAMOND", 3, Set.of(), Currency.DIAMOND, false),
                new Stack("IRON_INGOT", 12, Set.of(), null, false),
                new Stack("AMETHYST_SHARD", 5, Set.of(), null, true),
                new Stack("PISTON", 1, EnumSet.of(Tag.UNIQUE), null, false),
                new Stack("IRON_SWORD", 1, EnumSet.of(Tag.BOUND, Tag.NORMAL_EQUIPMENT), null, false),
                new Stack("IRON_PICKAXE", 1, EnumSet.of(Tag.NORMAL_EQUIPMENT), null, false),
                new Stack("BOW", 1, EnumSet.of(Tag.NORMAL_EQUIPMENT), null, false)
        );
        DropRules.Outcome outcome = DropRules.resolve(inventory, new Random(1L), null);
        assertEquals(6, amountOf(outcome.dropped(), "EMERALD"), "12 颗绿宝石掉一半");
        assertEquals(6, amountOf(outcome.kept(), "EMERALD"));
        assertEquals(1, amountOf(outcome.dropped(), "DIAMOND"), "奇数向下取整：3 颗掉 1 颗");
        assertEquals(2, amountOf(outcome.kept(), "DIAMOND"));
        assertEquals(2, amountOf(outcome.dropped(), "AMETHYST_SHARD"), "模板碎片掉落 50%");
        assertEquals(1, amountOf(outcome.dropped(), "PISTON"), "独特道具全部掉落");
        assertEquals(0, amountOf(outcome.kept(), "PISTON"));
        assertEquals(1, amountOf(outcome.kept(), "IRON_SWORD"), "绑定装备保留");
        assertEquals(0, amountOf(outcome.dropped(), "IRON_SWORD"));
        assertEquals(1, outcome.dropped().stream()
                .filter(stack -> stack.material().equals("IRON_PICKAXE") || stack.material().equals("BOW")).count(),
                "普通装备随机掉 1 件");
        assertEquals(12, amountOf(outcome.kept(), "IRON_INGOT"), "其它物品保留");
        assertTrue(outcome.equipped() >= 0);
    }

    @Test
    void nothingIsDroppedWithZeroRates() {
        List<Stack> inventory = List.of(
                new Stack("EMERALD", 9, Set.of(), Currency.EMERALD, false),
                new Stack("IRON_SWORD", 1, EnumSet.of(Tag.NORMAL_EQUIPMENT), null, false));
        DropRules.Outcome outcome = DropRules.resolve(inventory, new Random(1L), new DropRules.Settings(0, 0, 0));
        assertTrue(outcome.dropped().isEmpty());
        assertEquals(-1, outcome.equipped());
        assertEquals(9, amountOf(outcome.kept(), "EMERALD"));
    }

    // ---------------------------------------------------------------- Building rules

    @Test
    void buildRulesProtectGhastSpawnsAndEnemySpawnAreas() {
        List<BuildRules.Zone> ghastSpawns = List.of(BuildRules.Zone.of(0, 64, 0, 3));
        List<BuildRules.TeamZone> teamSpawns = List.of(new BuildRules.TeamZone("RED", BuildRules.Zone.of(100, 64, 100, 5)));
        Set<String> banned = Set.of("PISTON", "REDSTONE", "OBSERVER", "HOPPER");

        assertEquals(BuildRules.Verdict.GHAST_SPAWN_PROTECTED,
                BuildRules.forPlacement(1, 64, 1, "RED", ghastSpawns, teamSpawns, "STONE", banned));
        assertEquals(BuildRules.Verdict.GHAST_SPAWN_PROTECTED,
                BuildRules.forBreaking(2, 64, 2, false, ghastSpawns, "STONE", Set.of("STONE")));
        assertEquals(BuildRules.Verdict.GHAST_SPAWN_PROTECTED,
                BuildRules.forBreaking(2, 64, 2, true, ghastSpawns, "STONE", Set.of("STONE")),
                "乐魂出生点保护方块即使是自己放的也不能破坏");
        assertEquals(BuildRules.Verdict.BANNED_BLOCK,
                BuildRules.forPlacement(50, 64, 50, "RED", ghastSpawns, teamSpawns, "piston", banned));
        assertEquals(BuildRules.Verdict.ENEMY_SPAWN_AREA,
                BuildRules.forPlacement(102, 64, 100, "BLUE", ghastSpawns, teamSpawns, "STONE", banned),
                "非该队成员不能在敌方出生点附近放置");
        assertEquals(BuildRules.Verdict.ALLOW,
                BuildRules.forPlacement(102, 64, 100, "RED", ghastSpawns, teamSpawns, "STONE", banned));
        assertEquals(BuildRules.Verdict.ENEMY_SPAWN_AREA,
                BuildRules.forPlacement(100, 64, 100, null, ghastSpawns, teamSpawns, "STONE", banned),
                "没有队伍的玩家一律视为敌方");
        assertEquals(BuildRules.Verdict.ALLOW,
                BuildRules.forPlacement(200, 64, 200, "BLUE", ghastSpawns, teamSpawns, "STONE", banned));
    }

    @Test
    void buildRulesAllowBreakingWhitelistedAndPlayerPlacedBlocks() {
        List<BuildRules.Zone> none = List.of();
        assertEquals(BuildRules.Verdict.ALLOW,
                BuildRules.forBreaking(10, 64, 10, true, none, "DIAMOND_BLOCK", Set.of()));
        assertEquals(BuildRules.Verdict.ALLOW,
                BuildRules.forBreaking(10, 64, 10, false, none, "white_wool", Set.of("WHITE_WOOL", "EMERALD_ORE")));
        assertEquals(BuildRules.Verdict.NOT_DESTRUCTIBLE,
                BuildRules.forBreaking(10, 64, 10, false, none, "FURNACE", Set.of("WHITE_WOOL")));
    }

    // ---------------------------------------------------------------- Resource respawn scheduling

    @Test
    void respawnQueueReturnsEntriesExactlyWhenDue() {
        RespawnQueue<String> queue = new RespawnQueue<>();
        queue.schedule("a", 3, 1);
        queue.schedule("b", 5, 2);
        queue.schedule("c", 0, 3);
        assertEquals(3, queue.size());
        assertEquals("c", queue.tick().get(0).key(), "延迟 0 被校正为 1 秒");
        assertTrue(queue.tick().isEmpty());
        List<RespawnQueue.EntryResult<String>> due = queue.tick();
        assertEquals(1, due.size(), "延迟 3 秒：第 3 秒到期");
        assertEquals("a", due.get(0).key());
        assertEquals(1, due.get(0).materialIndex());
        assertTrue(queue.tick().isEmpty());
        assertEquals("b", queue.tick().get(0).key(), "延迟 5 秒：第 5 秒到期");
        assertEquals(0, queue.size());
        assertTrue(queue.tick().isEmpty());
    }

    @Test
    void resourceTableRefreshSpeedsFollowRule62() {
        ResourceTable table = ResourceTable.defaults();
        assertTrue(table.ofBlock("EMERALD_ORE").respawnSeconds() < table.ofBlock("DIAMOND_ORE").respawnSeconds(),
                "绿宝石刷新快于钻石");
        assertTrue(table.ofBlock("DIAMOND_ORE").respawnSeconds() < table.ofBlock("ANCIENT_DEBRIS").respawnSeconds(),
                "沉重核心刷新最慢");
        assertEquals("HEAVY_CORE", table.ofBlock("ANCIENT_DEBRIS").drop());
        assertEquals(Currency.HEAVY_CORE, table.ofBlock("ANCIENT_DEBRIS").currency());
        assertEquals("WIND_CHARGE", table.ofBlock("AMETHYST_BLOCK").drop());
        assertEquals(2, table.ofBlock("AMETHYST_BLOCK").amount());
        assertNull(table.ofBlock("FURNACE"));
        assertNull(table.ofBlock(null));

        ResourceTable custom = ResourceTable.withOverrides(
                Map.of("GILDED_BLACKSTONE", "HEAVY_CORE:2:90", "COAL_ORE", ""), 30);
        assertEquals(2, custom.ofBlock("GILDED_BLACKSTONE").amount());
        assertEquals(90, custom.ofBlock("GILDED_BLACKSTONE").respawnSeconds());
        assertEquals(30, custom.ofBlock("IRON_ORE").respawnSeconds(), "未单独指定时沿用场地默认重生时间");
        assertFalse(custom.isResource("COAL_ORE"));
        assertTrue(custom.isResource("DEEPSLATE_COAL_ORE"), "只移除指定的方块");
    }

    // ---------------------------------------------------------------- Unique items

    @Test
    void uniqueItemsIncludeFourRuleItemsAndOneLegacy() {
        assertEquals(4, UniqueItem.ruleItems().size());
        assertTrue(UniqueItem.CANNON.isLegacy());
        assertEquals(UniqueItem.TELEPORT_HOOK, UniqueItem.byId("teleport_hook"));
        assertEquals("IRON_SPEAR", ShopCatalog.build(null, false).find("iron_spear").orElseThrow().payload());
    }

    private static int amount(List<Loot> loot, String id) {
        return loot.stream().filter(l -> l.id().equals(id)).mapToInt(Loot::amount).sum();
    }

    private static int amountOf(List<Stack> stacks, String material) {
        return stacks.stream().filter(stack -> stack.material().equals(material)).mapToInt(Stack::amount).sum();
    }

    private static void assertNear(double expected, double actual, double tolerance) {
        assertTrue(Math.abs(expected - actual) <= tolerance, "expected " + expected + " ± " + tolerance + " but was " + actual);
    }
}
