package top.sparkpixel.hgw.game.systems;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.chest.CrateService;
import top.sparkpixel.hgw.game.economy.RuleConfig.TeamStarter;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.forge.ForgeGUI;
import top.sparkpixel.hgw.game.forge.HarnessManager;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.result.ResultGUI;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.game.shop.ShopGUI;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.util.Language;

/**
 * All rule gameplay modules for an arena: shop, forge, harness, crates, build rules, resource respawn, and the result GUI.
 * Lifecycle follows the arena: listeners are registered on construction, state is reset at match start / end, and listeners are unregistered when the arena is disabled.
 * <p>
 * With these modules gathered here, {@code Arena} only needs to call the corresponding hooks on match start, per-second tick, stage transitions, elimination, and match end.
 */
public final class ArenaSystems {

    private final HappyGhastWar plugin;
    private final Arena arena;
    private final ShopGUI shop;
    private final ForgeGUI forge;
    private final HarnessManager harness;
    private final CrateService crates;
    private final BuildRulesService build;
    private final ResourceRegen resources;
    private final ResultGUI results;

    public ArenaSystems(HappyGhastWar plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
        this.shop = new ShopGUI(plugin, arena);
        this.forge = new ForgeGUI(plugin, arena);
        this.harness = new HarnessManager(plugin, arena);
        this.crates = new CrateService(plugin, arena);
        this.build = new BuildRulesService(plugin, arena);
        this.resources = new ResourceRegen(plugin, arena);
        this.results = new ResultGUI(plugin, arena);
    }

    public ShopGUI shop() {
        return shop;
    }

    public ForgeGUI forge() {
        return forge;
    }

    public HarnessManager harness() {
        return harness;
    }

    public CrateService crates() {
        return crates;
    }

    public BuildRulesService build() {
        return build;
    }

    public ResourceRegen resources() {
        return resources;
    }

    public ResultGUI results() {
        return results;
    }

    /** Match start: reset per-match state, fill crates, enable build rules, and grant each team its starting supplies (rule §6.3) */
    public void startGame() {
        shop.reset();
        forge.closeAll();
        harness.reset();
        resources.start();
        build.start();
        crates.start();
        giveTeamStarters();
    }

    /** Match end: close all GUIs, stop refreshing and judging */
    public void stopGame() {
        shop.reset();
        forge.closeAll();
        crates.stop();
        build.stop();
        resources.stop();
    }

    /** Arena disabled: unregister listeners */
    public void unregister() {
        shop.unregister();
        forge.unregister();
        harness.unregister();
        crates.unregister();
        build.stop();
    }

    /** Driven every second by the arena clock (not called while the match is paused) */
    public void tick() {
        harness.tick();
        resources.tick();
    }

    /** Rule §6.3: each team starts with either 1 shared crate key or 1 random basic template shard (placed in the team chest) */
    private void giveTeamStarters() {
        TeamStarter starter = plugin.ruleConfig().teamStarter();
        if (starter == TeamStarter.NONE) {
            return;
        }
        Language language = plugin.getLanguage(null);
        for (Team team : arena.getTeams()) {
            var chest = arena.teamChest.getTeamChest(team);
            if (chest == null) {
                continue;
            }
            if (starter == TeamStarter.KEY) {
                chest.addItem(HgwItems.crateKey(RuleText.line(language, "key.name"), RuleText.lines(language, "key.lore")));
            } else {
                chest.addItem(HgwItems.shard(1, RuleText.currencyName(language, Currency.TEMPLATE_SHARD),
                        RuleText.lines(language, "shard.lore")));
            }
        }
    }
}
