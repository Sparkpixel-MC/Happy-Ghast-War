package top.sparkpixel.hgw.game.shop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.EconomyService;
import top.sparkpixel.hgw.game.economy.RuleConfig;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.forge.HarnessManager;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.rule.Cost;
import top.sparkpixel.hgw.game.rule.CrateLoot;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.game.rule.ItemKind;
import top.sparkpixel.hgw.game.rule.ShopCatalog;
import top.sparkpixel.hgw.game.rule.TemplateLimits;
import top.sparkpixel.hgw.game.rule.TemplateType;
import top.sparkpixel.hgw.game.rule.UniqueItem;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.ghast.GameGhast;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Core shop (Rules §7.1). One instance per arena, with one interface per player rendered in that player's own language.
 * <p>
 * Fixed shelves: equipment / armor / materials / templates / unique items + team chest, shard crafting, and forge entry.
 * Legacy items outside the rules are on the "Extras" page, controlled by {@code shop.legacy-extras} (disabled by default).
 * <p>
 * Can be opened during waiting and countdown phases, but only for preview (Rules §3.1: the shop can be viewed as a preview during the countdown).
 * The interface is identified via {@link ShopHolder}, not by the title text.
 */
public final class ShopGUI implements Listener {

    private enum Page {
        MAIN,
        EXTRAS
    }

    /** Inventory holder identifying the shop interface */
    public static final class ShopHolder implements InventoryHolder {
        final ShopGUI gui;
        Page page;
        Inventory inventory;

        ShopHolder(ShopGUI gui, Page page) {
            this.gui = gui;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private record Context(Team team, GameGhast ghast, boolean preview) {
    }

    private static final int[] EQUIPMENT_SLOTS = {10, 11, 12, 13, 14, 15, 16};
    /** In the equipment catalog, the four armor pieces come after the seven weapons/tools */
    private static final int ARMOR_OFFSET = 7;
    private static final int[] ARMOR_SLOTS = {19, 20, 21, 22};
    private static final int[] MATERIAL_SLOTS = {23, 25, 26, 27, 28, 29};
    /** Number of arrows given per shop purchase */
    private static final int ARROW_BUNDLE = 16;
    private static final int[] TEMPLATE_SLOTS = {30, 31, 32, 33, 34, 35, 36, 37};
    private static final int[] UNIQUE_SLOTS = {40, 41, 42, 43};
    private static final int SLOT_TEAM_CHEST = 45;
    private static final int SLOT_SHARD_CRAFT = 46;
    private static final int SLOT_ARROW_MAKER = 47;
    private static final int SLOT_INFO = 49;
    private static final int SLOT_EXTRAS = 50;
    private static final int SLOT_FORGE = 51;
    /** Harness upgrade: only shown when the shop is opened via a Ghast */
    private static final int SLOT_HARNESS = 48;
    /** Nitro Boost purchase: only shown when the shop is opened via a Ghast */
    private static final int SLOT_NITRO = 44;
    private static final int SLOT_SNOW = 53;
    /** Slots of the Extras page (one-to-one with {@link #EXTRA_IDS}) */
    private static final int[] EXTRA_SLOTS = {10, 11, 12, 13, 19, 20, 21, 22};
    private static final String[] EXTRA_IDS = {"shield", "shovel", "arrow_maker", "cannon",
            "chest_enchant_special", "chest_enchant_specialized", "soul_health", "soul_armor"};

    /** Tag key and values for legacy extra items (the two shield tiers) */
    public static final String EXTRA_FLAG = "extra";
    public static final String EXTRA_HARD_SHIELD = "hard_shield";
    public static final String EXTRA_ALLOY_SHIELD = "alloy_shield";

    private final HappyGhastWar plugin;
    private final Arena arena;
    /** Purchase counts per team per template type: one set per match */
    private final TemplateLimits.Tracker tracker = new TemplateLimits.Tracker();
    private final Map<UUID, Context> contexts = new HashMap<>();
    /** Last error-notice timestamp per player (throttles repeated failure messages while supplies are tapped) */
    private final Map<UUID, Long> lastNotify = new HashMap<>();

    public ShopGUI(HappyGhastWar plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
        closeAll();
    }

    /** New match starting: clear purchase counts and close interfaces left over from the previous match */
    public void reset() {
        tracker.clear();
        lastNotify.clear();
        closeAll();
    }

    /** Send an error/notice message at most once per 800 ms per player to prevent chat spam on rapid clicks */
    private void notifyThrottled(Player player, String message) {
        long now = System.currentTimeMillis();
        Long last = lastNotify.get(player.getUniqueId());
        if (last != null && now - last < 800L) {
            return;
        }
        lastNotify.put(player.getUniqueId(), now);
        Text.send(player, message);
    }

    public TemplateLimits.Tracker tracker() {
        return tracker;
    }

    private void closeAll() {
        for (UUID id : new ArrayList<>(contexts.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.getOpenInventory().getTopInventory().getHolder(false) instanceof ShopHolder holder
                    && holder.gui == this) {
                player.closeInventory();
            }
            contexts.remove(id);
        }
    }

    // ---------------------------------------------------------------- Opening

    public void open(Player player) {
        open(player, null);
    }

    /** @param ghast Passed in when opened via a Ghast, used for Ghast enhancements and snow block storage in legacy extras */
    public void open(Player player, GameGhast ghast) {
        if (!arena.isEnable() || !arena.isInGame(player)) {
            return;
        }
        Arena.GameStatus status = arena.getStatus();
        if (status != Arena.GameStatus.PLAYING && status != Arena.GameStatus.COUNTING && status != Arena.GameStatus.WAIT) {
            return;
        }
        Team team = arena.getPlayerTeam(player);
        if (ghast != null && (team == null || !team.getGhasts().contains(ghast))) {
            ghast = null;
        }
        contexts.put(player.getUniqueId(), new Context(team, ghast, status != Arena.GameStatus.PLAYING));
        ShopHolder holder = new ShopHolder(this, Page.MAIN);
        holder.inventory = Bukkit.createInventory(holder, 54, RuleText.line(plugin.getLanguage(player), "shop.title"));
        render(player, holder);
        player.openInventory(holder.inventory);
    }

    private void render(Player player, ShopHolder holder) {
        Context context = contexts.get(player.getUniqueId());
        if (context == null) {
            return;
        }
        Language language = plugin.getLanguage(player);
        RuleConfig rules = plugin.ruleConfig();
        ShopCatalog catalog = rules.shop();
        Map<Currency, Integer> wallet = plugin.economy().wallet(player);
        Inventory inventory = holder.inventory;
        ItemStack background = background(context.team);
        for (int i = 0; i < inventory.getSize(); i++) {
            inventory.setItem(i, background);
        }

        if (holder.page == Page.MAIN) {
            List<ShopCatalog.ShopItem> equipment = catalog.byCategory(ShopCatalog.Category.EQUIPMENT);
            for (int i = 0; i < EQUIPMENT_SLOTS.length && i < equipment.size(); i++) {
                inventory.setItem(EQUIPMENT_SLOTS[i], offer(player, context, language, wallet, equipment.get(i)));
            }
            for (int i = 0; i < ARMOR_SLOTS.length && ARMOR_OFFSET + i < equipment.size(); i++) {
                inventory.setItem(ARMOR_SLOTS[i], offer(player, context, language, wallet, equipment.get(ARMOR_OFFSET + i)));
            }
            List<ShopCatalog.ShopItem> materials = catalog.byCategory(ShopCatalog.Category.MATERIAL);
            for (int i = 0; i < MATERIAL_SLOTS.length && i < materials.size(); i++) {
                inventory.setItem(MATERIAL_SLOTS[i], offer(player, context, language, wallet, materials.get(i)));
            }
            List<ShopCatalog.ShopItem> templates = catalog.byCategory(ShopCatalog.Category.TEMPLATE);
            for (int i = 0; i < TEMPLATE_SLOTS.length && i < templates.size(); i++) {
                inventory.setItem(TEMPLATE_SLOTS[i], offer(player, context, language, wallet, templates.get(i)));
            }
            List<ShopCatalog.ShopItem> uniques = uniqueOffers(rules, catalog);
            for (int i = 0; i < UNIQUE_SLOTS.length && i < uniques.size(); i++) {
                inventory.setItem(UNIQUE_SLOTS[i], offer(player, context, language, wallet, uniques.get(i)));
            }

            inventory.setItem(SLOT_TEAM_CHEST, button(Material.CHEST, RuleText.line(language, "shop.team-chest"),
                    RuleText.lines(language, "shop.team-chest-lore")));
            if (context.team() != null) {
                inventory.setItem(SLOT_SHARD_CRAFT, button(Material.AMETHYST_SHARD,
                        RuleText.line(language, "shop.shard-craft"),
                        List.of(RuleText.line(language, "shop.shard-craft-lore",
                                String.valueOf(CrateLoot.SHARDS_PER_TEMPLATE),
                                String.valueOf(wallet.getOrDefault(Currency.TEMPLATE_SHARD, 0))))));
            }
            inventory.setItem(SLOT_FORGE, button(Material.SMITHING_TABLE, RuleText.line(language, "forge.title"),
                    RuleText.lines(language, "shop.forge-lore")));
            if (context.ghast() != null) {
                inventory.setItem(SLOT_HARNESS, harnessOffer(player, context, language, wallet));
                inventory.setItem(SLOT_NITRO, nitroOffer(context, language, wallet));
            }
            if (rules.isLegacyExtras()) {
                inventory.setItem(SLOT_ARROW_MAKER, button(Material.FLETCHING_TABLE,
                        RuleText.line(language, "extra.arrow_maker.name"), RuleText.lines(language, "extra.arrow_maker.lore")));
                inventory.setItem(SLOT_EXTRAS, button(Material.BOOK, RuleText.line(language, "shop.extras"),
                        RuleText.lines(language, "shop.extras-lore")));
                if (context.ghast() != null) {
                    int snow = context.ghast().getSnowAmount();
                    inventory.setItem(SLOT_SNOW, snow > 0 ? new ItemStack(Material.SNOW_BLOCK, Math.min(64, snow))
                            : background(Material.SNOW_BLOCK));
                }
            }
        } else {
            for (int i = 0; i < EXTRA_IDS.length; i++) {
                inventory.setItem(EXTRA_SLOTS[i], extraOffer(player, context, language, wallet, EXTRA_IDS[i]));
            }
            inventory.setItem(SLOT_EXTRAS, button(Material.BOOK, RuleText.line(language, "shop.back"),
                    RuleText.lines(language, "shop.back-lore")));
        }

        List<Component> info = new ArrayList<>(RuleText.lines(language, "shop.info-lore"));
        for (Currency currency : Currency.values()) {
            int amount = wallet.getOrDefault(currency, 0);
            if (amount > 0) {
                info.add(Text.mm("<gray>- <yellow>" + amount + "<gray> " + RuleText.currencyRaw(language, currency)));
            }
        }
        inventory.setItem(SLOT_INFO, button(Material.PAPER, RuleText.line(language, "shop.info"), info));
    }

    private static List<ShopCatalog.ShopItem> uniqueOffers(RuleConfig rules, ShopCatalog catalog) {
        List<ShopCatalog.ShopItem> items = new ArrayList<>();
        for (UniqueItem unique : UniqueItem.values()) {
            // Rule items are on the main shelf; the legacy core cannon appears on the Extras page only when the Extras page is enabled
            if (unique.isRuleItem() && rules.isUniqueEnabled(unique)) {
                catalog.find(unique.id()).ifPresent(items::add);
            }
        }
        return items;
    }

    private ItemStack background(Team team) {
        if (team == null) {
            return background(Material.GRAY_STAINED_GLASS_PANE);
        }
        Material material = switch (team.getTeams()) {
            case RED -> Material.RED_STAINED_GLASS_PANE;
            case BLUE -> Material.BLUE_STAINED_GLASS_PANE;
            case GREEN -> Material.GREEN_STAINED_GLASS_PANE;
            case YELLOW -> Material.YELLOW_STAINED_GLASS_PANE;
            case AQUA -> Material.CYAN_STAINED_GLASS_PANE;
            case WHITE -> Material.WHITE_STAINED_GLASS_PANE;
            case GOLD -> Material.ORANGE_STAINED_GLASS_PANE;
            case PURPLE -> Material.PURPLE_STAINED_GLASS_PANE;
        };
        return background(material);
    }

    private static ItemStack background(Material material) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> meta.displayName(Component.text(" ")));
        return item;
    }

    private static ItemStack button(Material material, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(name);
            meta.lore(lore);
        });
        return item;
    }

    /** Shelf display for a rule item (the name uses the client's localized name, plus price and description) */
    private ItemStack offer(Player player, Context context, Language language, Map<Currency, Integer> wallet,
                            ShopCatalog.ShopItem item) {
        ItemStack icon;
        List<Component> lore = new ArrayList<>();
        switch (item.category()) {
            case EQUIPMENT -> icon = new ItemStack(Material.matchMaterial(item.payload()));
            case MATERIAL -> {
                Currency currency = EconomyService.payloadCurrency(item.payload());
                icon = currency == Currency.TEMPLATE_SHARD
                        ? HgwItems.shard(1, RuleText.currencyName(language, currency), List.of())
                        : new ItemStack(Material.matchMaterial(item.payload()));
                int limit = plugin.ruleConfig().carryLimit(currency);
                if (limit > 0) {
                    lore.add(RuleText.line(language, "shop.carry", String.valueOf(limit)));
                }
                if ("ARROW".equalsIgnoreCase(item.payload())) {
                    lore.add(Text.mm("<gray>x" + ARROW_BUNDLE));
                }
            }
            case TEMPLATE -> {
                TemplateType template = TemplateType.byId(item.payload());
                icon = HgwItems.template(template, RuleText.templateName(language, template), List.of());
                lore.addAll(RuleText.lines(language, "template." + template.id() + ".desc"));
                int purchased = context.team() == null ? 0 : tracker.purchased(context.team().getTeams().name(), template);
                int limit = plugin.ruleConfig().templateLimits().limit(template);
                lore.add(limit > 0
                        ? RuleText.line(language, "shop.limit", String.valueOf(purchased), String.valueOf(limit))
                        : RuleText.line(language, "shop.unlimited", String.valueOf(purchased)));
            }
            case UNIQUE -> {
                UniqueItem unique = UniqueItem.byId(item.payload());
                icon = HgwItems.unique(unique, RuleText.uniqueName(language, unique), List.of());
                lore.addAll(RuleText.lines(language, "unique." + unique.id() + ".lore"));
                lore.add(RuleText.line(language, "shop.unique-limit",
                        String.valueOf(plugin.uniques().carried(player)), String.valueOf(plugin.ruleConfig().uniqueCarryLimit())));
            }
            default -> icon = new ItemStack(Material.PAPER);
        }
        boolean affordable = item.price().isAffordable(wallet::get);
        lore.add(RuleText.cost(language, item.price()).colorIfAbsent(affordable
                ? net.kyori.adventure.text.format.NamedTextColor.GOLD : net.kyori.adventure.text.format.NamedTextColor.RED));
        lore.add(RuleText.line(language, context.preview() ? "shop.preview-only" : "shop.click-buy"));
        ItemStack shown = icon.clone();
        shown.editMeta(meta -> meta.lore(lore));
        return shown;
    }

    /** Harness upgrade button (Rules §10): shows the current tier, next tier cost, and team-wide binding count */
    private ItemStack harnessOffer(Player player, Context context, Language language, Map<Currency, Integer> wallet) {
        HarnessManager harness = arena.systems().harness();
        GameGhast ghast = context.ghast();
        int tier = harness.tier(ghast);
        UpgradeRoutes.Step next = harness.next(ghast);
        List<Component> lore = new ArrayList<>();
        lore.add(RuleText.line(language, "harness.tier", String.valueOf(tier),
                RuleText.raw(language, "harness.effect.t" + tier)));
        lore.add(RuleText.line(language, "harness.bindings", String.valueOf(harness.bindings(context.team())),
                String.valueOf(HarnessManager.MAX_BINDINGS_PER_TEAM)));
        if (next == null) {
            lore.add(RuleText.line(language, "shop.maxed"));
        } else {
            lore.add(RuleText.line(language, "harness.next", RuleText.raw(language, "harness.effect.t" + next.to())));
            if (tier == 0) {
                lore.add(RuleText.line(language, "harness.need-template"));
            }
            lore.add(RuleText.cost(language, next.materials()).colorIfAbsent(next.materials().isAffordable(wallet::get)
                    ? net.kyori.adventure.text.format.NamedTextColor.GOLD : net.kyori.adventure.text.format.NamedTextColor.RED));
            lore.add(RuleText.line(language, context.preview() ? "shop.preview-only" : "shop.click-upgrade"));
        }
        return button(context.team() == null ? Material.LEAD : arena.getHarness(context.team().getTeams()),
                RuleText.line(language, "harness.name"), lore);
    }

    /** Nitro Boost button (purchasable timed Ghast speed boost) */
    private ItemStack nitroOffer(Context context, Language language, Map<Currency, Integer> wallet) {
        RuleConfig rules = plugin.ruleConfig();
        top.sparkpixel.hgw.ghast.skill.GhastSkillManager skills = arena.getSkillManager();
        List<Component> lore = new ArrayList<>();
        lore.add(RuleText.line(language, "shop.nitro-lore", String.valueOf(rules.nitroBoostDurationSeconds())));
        if (skills.isNitroActive(context.ghast())) {
            lore.add(RuleText.line(language, "shop.nitro-active"));
        } else {
            long cooldown = skills.nitroCooldownRemaining(context.ghast());
            if (cooldown > 0) {
                lore.add(RuleText.line(language, "shop.nitro-cooldown", String.valueOf(cooldown)));
            }
        }
        boolean affordable = rules.nitroBoostPrice().isAffordable(wallet::get);
        lore.add(RuleText.cost(language, rules.nitroBoostPrice()).colorIfAbsent(affordable
                ? net.kyori.adventure.text.format.NamedTextColor.GOLD : net.kyori.adventure.text.format.NamedTextColor.RED));
        lore.add(RuleText.line(language, context.preview() ? "shop.preview-only" : "shop.click-buy"));
        return button(Material.SUGAR, RuleText.line(language, "shop.nitro-name"), lore);
    }

    /** Shelf display for a legacy extra item */
    private ItemStack extraOffer(Player player, Context context, Language language, Map<Currency, Integer> wallet, String id) {
        Material material = switch (id) {
            case "shield" -> Material.SHIELD;
            case "shovel" -> Material.IRON_SHOVEL;
            case "arrow_maker" -> Material.FLETCHING_TABLE;
            case "cannon" -> Material.DISPENSER;
            case "chest_enchant_special", "chest_enchant_specialized" -> Material.ENCHANTED_BOOK;
            case "soul_health" -> Material.SNOW_BLOCK;
            default -> Material.IRON_HORSE_ARMOR;
        };
        List<Component> lore = new ArrayList<>(RuleText.lines(language, "extra." + id + ".lore"));
        Cost price = extraPrice(id, player);
        boolean maxed = id.equals("shield") && HgwItems.hasFlag(shieldOf(player), EXTRA_FLAG, EXTRA_ALLOY_SHIELD);
        boolean needsGhast = (id.equals("soul_health") || id.equals("soul_armor")) && context.ghast() == null;
        if (maxed) {
            lore.add(RuleText.line(language, "shop.maxed"));
        } else if (needsGhast) {
            lore.add(RuleText.line(language, "extra.need-ghast"));
        } else if (price != null) {
            boolean affordable = price.isAffordable(wallet::get);
            lore.add(RuleText.cost(language, price).colorIfAbsent(affordable
                    ? net.kyori.adventure.text.format.NamedTextColor.GOLD : net.kyori.adventure.text.format.NamedTextColor.RED));
        }
        lore.add(RuleText.line(language, context.preview() ? "shop.preview-only" : "shop.click-buy"));
        return button(material, RuleText.line(language, "extra." + id + ".name"), lore);
    }

    /** Extra item price: config shop.extra-prices.<id> takes priority; otherwise use the default */
    private Cost extraPrice(String id, Player player) {
        Cost configured = plugin.ruleConfig().extraPrices().get(id);
        if (configured != null) {
            return configured;
        }
        return switch (id) {
            case "shield" -> HgwItems.hasFlag(shieldOf(player), EXTRA_FLAG, EXTRA_HARD_SHIELD)
                    ? Cost.parse("6E+1D") : Cost.parse("4E");
            case "shovel" -> Cost.parse("2E");
            case "cannon" -> Cost.parse("10E+2D");
            case "chest_enchant_special", "chest_enchant_specialized" -> Cost.parse("6E");
            case "soul_health" -> Cost.parse("2HC+2D");
            // Arrow crafting trades logs; Ghast armor is charged netherite scrap by GhastArmorManager itself
            default -> null;
        };
    }

    // ---------------------------------------------------------------- Clicking

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder(false) instanceof ShopHolder holder) || holder.gui != this) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() != holder.inventory) {
            return;
        }
        Context context = contexts.get(player.getUniqueId());
        if (context == null) {
            return;
        }
        int slot = event.getSlot();
        RuleConfig rules = plugin.ruleConfig();

        if (holder.page == Page.EXTRAS) {
            if (slot == SLOT_EXTRAS) {
                SoundUtil.play(player, "upgrade-click", Sound.BLOCK_NOTE_BLOCK_PLING, 1, 1);
                holder.page = Page.MAIN;
                render(player, holder);
                return;
            }
            int index = indexOf(EXTRA_SLOTS, slot);
            if (index >= 0) {
                SoundUtil.play(player, "upgrade-click", Sound.BLOCK_NOTE_BLOCK_PLING, 1, 1);
                buyExtra(player, context, holder, EXTRA_IDS[index]);
            }
            // Background glass / empty slots: no sound, no action
            return;
        }

        // Clicking background glass or empty slots must stay silent and do nothing
        boolean actionable = switch (slot) {
            case SLOT_HARNESS, SLOT_NITRO -> context.ghast() != null;
            case SLOT_TEAM_CHEST, SLOT_SHARD_CRAFT, SLOT_FORGE -> true;
            case SLOT_EXTRAS, SLOT_ARROW_MAKER -> rules.isLegacyExtras();
            case SLOT_SNOW -> rules.isLegacyExtras() && context.ghast() != null;
            default -> shelfItem(rules.shop(), slot) != null;
        };
        if (!actionable) {
            return;
        }
        SoundUtil.play(player, "upgrade-click", Sound.BLOCK_NOTE_BLOCK_PLING, 1, 1);

        if (slot == SLOT_HARNESS) {
            // Harness upgrade (Rules §10)
            if (context.ghast() != null) {
                if (context.preview()) {
                    notifyThrottled(player, RuleText.raw(plugin.getLanguage(player), "shop.preview-only"));
                } else if (arena.systems().harness().upgrade(player, context.ghast())) {
                    render(player, holder);
                }
            }
            return;
        }
        if (slot == SLOT_NITRO) {
            if (context.ghast() != null) {
                if (context.preview()) {
                    notifyThrottled(player, RuleText.raw(plugin.getLanguage(player), "shop.preview-only"));
                } else if (arena.getSkillManager().activateNitro(context.ghast(), player)) {
                    render(player, holder);
                }
            }
            return;
        }
        switch (slot) {
            case SLOT_TEAM_CHEST -> {
                if (context.team() != null && context.team().getPlayers().contains(player)) {
                    player.closeInventory();
                    arena.teamChest.openTeamChest(player, context.team());
                } else {
                    notifyThrottled(player, RuleText.raw(plugin.getLanguage(player), "shop.need-team"));
                }
                return;
            }
            case SLOT_SHARD_CRAFT -> {
                craftShards(player, context);
                render(player, holder);
                return;
            }
            case SLOT_FORGE -> {
                player.closeInventory();
                arena.systems().forge().open(player);
                return;
            }
            case SLOT_EXTRAS -> {
                if (rules.isLegacyExtras()) {
                    holder.page = Page.EXTRAS;
                    render(player, holder);
                }
                return;
            }
            case SLOT_ARROW_MAKER -> {
                if (rules.isLegacyExtras()) {
                    buyExtra(player, context, holder, "arrow_maker");
                }
                return;
            }
            case SLOT_SNOW -> {
                if (rules.isLegacyExtras() && context.ghast() != null) {
                    depositSnow(player, context.ghast(), event.getView(), event.getCursor());
                    render(player, holder);
                }
                return;
            }
            default -> {
                ShopCatalog.ShopItem target = shelfItem(rules.shop(), slot);
                if (target != null) {
                    buy(player, context, target);
                    render(player, holder);
                }
            }
        }
    }

    /** Item corresponding to a slot on the main shelf */
    private ShopCatalog.ShopItem shelfItem(ShopCatalog catalog, int slot) {
        List<ShopCatalog.ShopItem> equipment = catalog.byCategory(ShopCatalog.Category.EQUIPMENT);
        int index = indexOf(EQUIPMENT_SLOTS, slot);
        if (index >= 0) {
            return index < equipment.size() ? equipment.get(index) : null;
        }
        index = indexOf(ARMOR_SLOTS, slot);
        if (index >= 0) {
            return ARMOR_OFFSET + index < equipment.size() ? equipment.get(ARMOR_OFFSET + index) : null;
        }
        List<ShopCatalog.ShopItem> materials = catalog.byCategory(ShopCatalog.Category.MATERIAL);
        index = indexOf(MATERIAL_SLOTS, slot);
        if (index >= 0) {
            return index < materials.size() ? materials.get(index) : null;
        }
        List<ShopCatalog.ShopItem> templates = catalog.byCategory(ShopCatalog.Category.TEMPLATE);
        index = indexOf(TEMPLATE_SLOTS, slot);
        if (index >= 0) {
            return index < templates.size() ? templates.get(index) : null;
        }
        List<ShopCatalog.ShopItem> uniques = uniqueOffers(plugin.ruleConfig(), catalog);
        index = indexOf(UNIQUE_SLOTS, slot);
        return index >= 0 && index < uniques.size() ? uniques.get(index) : null;
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder(false) instanceof ShopHolder holder && holder.gui == this) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder(false) instanceof ShopHolder holder && holder.gui == this) {
            contexts.remove(event.getPlayer().getUniqueId());
            lastNotify.remove(event.getPlayer().getUniqueId());
        }
    }

    private static int indexOf(int[] slots, int slot) {
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] == slot) {
                return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- Purchasing (Rules §7.1, §8.5, §11.2)

    private void buy(Player player, Context context, ShopCatalog.ShopItem item) {
        Language language = plugin.getLanguage(player);
        RuleConfig rules = plugin.ruleConfig();
        EconomyService economy = plugin.economy();
        if (context.preview()) {
            notifyThrottled(player, RuleText.raw(language, "shop.preview-only"));
            return;
        }

        TemplateType template = item.category() == ShopCatalog.Category.TEMPLATE
                ? TemplateType.byId(item.payload()) : null;
        if (template != null) {
            if (context.team() == null) {
                notifyThrottled(player, RuleText.raw(language, "shop.need-team"));
                return;
            }
            if (!tracker.canPurchase(context.team().getTeams().name(), template, rules.templateLimits())) {
                notifyThrottled(player, RuleText.raw(language, "shop.limit-reached",
                        RuleText.raw(language, "template." + template.id() + ".name"),
                        String.valueOf(rules.templateLimits().limit(template))));
                return;
            }
        }
        UniqueItem unique = item.category() == ShopCatalog.Category.UNIQUE ? UniqueItem.byId(item.payload()) : null;
        if (unique != null && !plugin.uniques().canCarry(player, unique)) {
            notifyThrottled(player, RuleText.raw(language, "unique.carry", String.valueOf(rules.uniqueCarryLimit())));
            return;
        }
        Currency currency = item.category() == ShopCatalog.Category.MATERIAL
                ? EconomyService.payloadCurrency(item.payload()) : null;
        if (currency != null && !economy.withinCarryLimit(player, currency, 1)) {
            notifyThrottled(player, RuleText.raw(language, "shop.carry-reached",
                    RuleText.currencyRaw(language, currency), String.valueOf(rules.carryLimit(currency))));
            return;
        }
        if (!economy.take(player, item.price())) {
            notifyThrottled(player, RuleText.raw(language, "shop.not-enough",
                    plain(economy.missing(player, item.price()))));
            return;
        }

        Component bought;
        switch (item.category()) {
            case EQUIPMENT -> {
                player.getInventory().addItem(new ItemStack(Material.matchMaterial(item.payload())));
                bought = Component.translatable("item.minecraft." + item.payload().toLowerCase(Locale.ROOT));
            }
            case MATERIAL -> {
                if ("ARROW".equalsIgnoreCase(item.payload())) {
                    player.getInventory().addItem(new ItemStack(Material.ARROW, ARROW_BUNDLE));
                    bought = Component.translatable("item.minecraft.arrow");
                } else if (currency == null) {
                    player.getInventory().addItem(new ItemStack(Material.matchMaterial(item.payload())));
                    bought = Component.translatable("item.minecraft." + item.payload().toLowerCase(Locale.ROOT));
                } else {
                    economy.give(player, currency, 1);
                    bought = RuleText.currencyName(language, currency);
                }
            }
            case TEMPLATE -> {
                tracker.record(context.team().getTeams().name(), template);
                player.getInventory().addItem(HgwItems.template(template, RuleText.templateName(language, template),
                        RuleText.lines(language, "template." + template.id() + ".lore")));
                arena.getStatistics().recordUpgradePerformed(player);
                bought = RuleText.templateName(language, template);
            }
            case UNIQUE -> {
                player.getInventory().addItem(plugin.uniques().create(unique, language));
                bought = RuleText.uniqueName(language, unique);
            }
            default -> bought = Component.text(item.id());
        }
        SoundUtil.play(player, "arena-join", Sound.ENTITY_PLAYER_LEVELUP, 1, 1.2f);
        Text.send(player, RuleText.line(language, "shop.bought", "{item}").replaceText(config ->
                config.matchLiteral("{item}").replacement(bought)));
    }

    /** Rules §7.3: 3 template shards → 1 random basic template */
    private void craftShards(Player player, Context context) {
        Language language = plugin.getLanguage(player);
        if (context.preview()) {
            notifyThrottled(player, RuleText.raw(language, "shop.preview-only"));
            return;
        }
        EconomyService economy = plugin.economy();
        int needed = CrateLoot.SHARDS_PER_TEMPLATE;
        int have = economy.wallet(player).getOrDefault(Currency.TEMPLATE_SHARD, 0);
        if (have < needed) {
            notifyThrottled(player, RuleText.raw(language, "shop.craft-need", String.valueOf(needed), String.valueOf(have)));
            return;
        }
        economy.take(player, Cost.of(Currency.TEMPLATE_SHARD, needed));
        TemplateType result = CrateLoot.rollShardTemplate(ThreadLocalRandom.current());
        if (context.team() != null) {
            // Templates obtained by crafting also count toward the "template uses" in the match summary
            tracker.record(context.team().getTeams().name(), result);
        }
        player.getInventory().addItem(HgwItems.template(result, RuleText.templateName(language, result),
                RuleText.lines(language, "template." + result.id() + ".lore")));
        arena.getStatistics().recordUpgradePerformed(player);
        SoundUtil.play(player, "arena-join", Sound.ENTITY_PLAYER_LEVELUP, 1, 1.4f);
        Text.send(player, RuleText.line(language, "shop.craft-done", "{item}").replaceText(config ->
                config.matchLiteral("{item}").replacement(RuleText.templateName(language, result))));
    }

    // ---------------------------------------------------------------- Legacy extras (outside the rules, disabled by default)

    private void buyExtra(Player player, Context context, ShopHolder holder, String id) {
        Language language = plugin.getLanguage(player);
        if (context.preview()) {
            notifyThrottled(player, RuleText.raw(language, "shop.preview-only"));
            return;
        }
        EconomyService economy = plugin.economy();
        if (id.equals("arrow_maker")) {
            ItemStack log = firstLog(player);
            if (log == null) {
                notifyThrottled(player, RuleText.raw(language, "extra.arrow_maker.need-log"));
                return;
            }
            consumeOne(log);
            player.getInventory().addItem(new ItemStack(Material.ARROW, 5));
            SoundUtil.play(player, "crossbow-load", Sound.ITEM_CROSSBOW_LOADING_END, 0.6f, 1.4f);
            render(player, holder);
            return;
        }
        if ((id.equals("soul_health") || id.equals("soul_armor")) && context.ghast() == null) {
            notifyThrottled(player, RuleText.raw(language, "extra.need-ghast"));
            return;
        }
        if (id.equals("shield") && HgwItems.hasFlag(shieldOf(player), EXTRA_FLAG, EXTRA_ALLOY_SHIELD)) {
            notifyThrottled(player, RuleText.raw(language, "shop.maxed"));
            return;
        }
        if (id.equals("cannon") && !plugin.uniques().canCarry(player, UniqueItem.CANNON)) {
            notifyThrottled(player, RuleText.raw(language, "unique.carry", String.valueOf(plugin.ruleConfig().uniqueCarryLimit())));
            return;
        }
        if (id.startsWith("chest_enchant") && chestplateOf(player) == null) {
            notifyThrottled(player, RuleText.raw(language, "extra.chest_enchant.need-chestplate"));
            return;
        }
        if (id.equals("soul_armor")) {
            // Ghast armor upgrades are validated by GhastArmorManager itself, which charges 1 netherite scrap
            context.ghast().upgradeArmor(player);
            render(player, holder);
            return;
        }
        Cost price = extraPrice(id, player);
        if (price != null && !economy.take(player, price)) {
            notifyThrottled(player, RuleText.raw(language, "shop.not-enough", plain(economy.missing(player, price))));
            return;
        }
        switch (id) {
            case "shield" -> {
                ItemStack current = shieldOf(player);
                boolean alloy = HgwItems.hasFlag(current, EXTRA_FLAG, EXTRA_HARD_SHIELD);
                if (alloy) {
                    player.getInventory().remove(current);
                }
                ItemStack next = new ItemStack(Material.SHIELD);
                String flag = alloy ? EXTRA_ALLOY_SHIELD : EXTRA_HARD_SHIELD;
                String key = alloy ? "extra.alloy_shield" : "extra.hard_shield";
                next.editMeta(meta -> {
                    meta.displayName(RuleText.line(language, key + ".name"));
                    meta.lore(RuleText.lines(language, key + ".lore"));
                    meta.getPersistentDataContainer().set(HgwItems.key(EXTRA_FLAG), PersistentDataType.STRING, flag);
                });
                player.getInventory().addItem(next);
            }
            case "shovel" -> {
                for (ItemStack stack : player.getInventory().getContents()) {
                    if (stack != null && stack.getType().name().endsWith("_SHOVEL")) {
                        player.getInventory().remove(stack);
                        break;
                    }
                }
                ItemStack shovel = new ItemStack(Material.IRON_SHOVEL);
                shovel.editMeta(meta -> meta.addEnchant(Enchantment.SILK_TOUCH, 1, true));
                player.getInventory().addItem(shovel);
            }
            case "cannon" -> player.getInventory().addItem(plugin.uniques().create(UniqueItem.CANNON, language));
            case "chest_enchant_special", "chest_enchant_specialized" -> {
                boolean specialized = id.endsWith("specialized");
                chestplateOf(player).editMeta(meta -> {
                    if (specialized) {
                        meta.addEnchant(Enchantment.PROTECTION, 4, true);
                    } else {
                        meta.addEnchant(Enchantment.PROJECTILE_PROTECTION, 3, true);
                        meta.addEnchant(Enchantment.BLAST_PROTECTION, 3, true);
                    }
                });
            }
            case "soul_health" -> {
                if (context.team() != null) {
                    for (GameGhast ghast : context.team().getGhasts()) {
                        ghast.addMaxHealth(20);
                        ghast.addHealth(20);
                    }
                }
            }
            default -> {
                notifyThrottled(player, RuleText.raw(language, "shop.maxed"));
                return;
            }
        }
        arena.getStatistics().recordUpgradePerformed(player);
        SoundUtil.play(player, "arena-join", Sound.ENTITY_PLAYER_LEVELUP, 1, 1.2f);
        Text.send(player, RuleText.line(language, "extra.bought", "{item}").replaceText(config ->
                config.matchLiteral("{item}").replacement(RuleText.line(language, "extra." + id + ".name"))));
        render(player, holder);
    }

    /** Legacy: deposit / retrieve snow blocks in a Ghast (if the cursor holds snow blocks, deposit them; with an empty cursor, retrieve all) */
    private void depositSnow(Player player, GameGhast ghast, org.bukkit.inventory.InventoryView view, ItemStack cursor) {
        if (cursor != null && cursor.getType() == Material.SNOW_BLOCK) {
            int amount = Math.min(64 - ghast.getSnowAmount(), cursor.getAmount());
            if (amount > 0) {
                ghast.setSnowAmount(ghast.getSnowAmount() + amount);
                cursor.setAmount(cursor.getAmount() - amount);
                view.setCursor(cursor.getAmount() > 0 ? cursor : null);
            }
            return;
        }
        if ((cursor == null || cursor.getType().isAir()) && ghast.getSnowAmount() > 0) {
            int amount = ghast.getSnowAmount();
            ghast.setSnowAmount(0);
            Map<Integer, ItemStack> leftover = player.getInventory().addItem(new ItemStack(Material.SNOW_BLOCK, amount));
            for (ItemStack stack : leftover.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), stack);
            }
        }
    }

    private static ItemStack shieldOf(Player player) {
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (HgwItems.hasFlag(offhand, EXTRA_FLAG, EXTRA_HARD_SHIELD)
                || HgwItems.hasFlag(offhand, EXTRA_FLAG, EXTRA_ALLOY_SHIELD)) {
            return offhand;
        }
        for (ItemStack stack : player.getInventory().getContents()) {
            if (HgwItems.hasFlag(stack, EXTRA_FLAG, EXTRA_HARD_SHIELD)
                    || HgwItems.hasFlag(stack, EXTRA_FLAG, EXTRA_ALLOY_SHIELD)) {
                return stack;
            }
        }
        return null;
    }

    private static ItemStack chestplateOf(Player player) {
        for (ItemStack stack : player.getInventory().getContents()) {
            if (stack != null && ItemKind.ofMaterial(stack.getType().name()) == ItemKind.CHESTPLATE) {
                return stack;
            }
        }
        return null;
    }

    private static ItemStack firstLog(Player player) {
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack != null && stack.getType().name().endsWith("_LOG")) {
                return stack;
            }
        }
        return null;
    }

    private static void consumeOne(ItemStack stack) {
        stack.setAmount(stack.getAmount() - 1);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }
}
