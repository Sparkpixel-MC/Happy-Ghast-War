package top.sparkpixel.hgw.game.forge;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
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
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.EconomyService;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.rule.Cost;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.game.rule.ItemKind;
import top.sparkpixel.hgw.game.rule.TemplateType;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes.Enchant;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes.MaterialRule;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes.Route;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes.Step;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Forge (Rules §8.3, §9). Interface: template slot, equipment slot, material slot, output slot.
 * <p>
 * The material slot is display-only: required materials are automatically deducted from the player's inventory, and the interface shows any shortfall in real time.
 * The upgrade result is written back to the equipment slot for the player to retrieve; when the interface closes, items in the template slot and equipment slot are returned to the player.
 * <p>
 * Conventions:
 * <ul>
 *   <li>First application consumes the template + base materials; subsequent upgrades consume only materials (rule 8.3-1/3);</li>
 *   <li>Each piece of equipment can bind to only one primary route (rule 8.5); the mace is a special case of "unlock + four lines";</li>
 *   <li>Upgrades are irreversible and never fail randomly (rule 8.3-4);</li>
 *   <li>Bound equipment carries an owner tag, cannot be dropped / placed in shared chests, and does not drop on death.</li>
 * </ul>
 */
public final class ForgeGUI implements Listener {

    /** Inventory holder identifying the forge interface */
    public static final class ForgeHolder implements InventoryHolder {
        final ForgeGUI gui;
        /** Whether the optional netherite material upgrade is included (the optional material upgrade in rule 9.2) */
        boolean netheriteOption;
        Inventory inventory;

        ForgeHolder(ForgeGUI gui) {
            this.gui = gui;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    /** A single executable upgrade */
    private record Offer(Route route, Step step, boolean consumesTemplate, Cost cost, String resultMaterial) {
    }

    private static final int LABEL_TEMPLATE = 1;
    private static final int LABEL_EQUIPMENT = 4;
    private static final int LABEL_MATERIAL = 7;
    private static final int SLOT_TEMPLATE = 10;
    private static final int SLOT_EQUIPMENT = 13;
    private static final int SLOT_MATERIAL = 16;
    private static final int SLOT_OUTPUT = 22;
    private static final int[] INPUT_SLOTS = {SLOT_TEMPLATE, SLOT_EQUIPMENT};
    /** Buttons for the mace's four lines (Rules §9.5.1–9.5.4) */
    private static final Route[] LINE_ROUTES = {Route.MAUL_SHARPNESS, Route.MAUL_DENSITY, Route.MAUL_BREACH,
            Route.MAUL_WIND_BURST};
    private static final int[] LINE_SLOTS = {29, 30, 31, 32};
    private static final int SLOT_NETHERITE_OPTION = 33;
    private static final int SLOT_INFO = 45;

    private final HappyGhastWar plugin;
    private final Arena arena;

    public ForgeGUI(HappyGhastWar plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
    }

    /** Close all open forge interfaces (closing automatically returns items in the input slots to the player) */
    public void closeAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof ForgeHolder holder
                    && holder.gui == this) {
                player.closeInventory();
            }
        }
    }

    public void open(Player player) {
        if (!arena.isEnable() || arena.getStatus() != Arena.GameStatus.PLAYING || !arena.isInGame(player)) {
            return;
        }
        ForgeHolder holder = new ForgeHolder(this);
        holder.inventory = Bukkit.createInventory(holder, 54, RuleText.line(plugin.getLanguage(player), "forge.title"));
        render(player, holder);
        player.openInventory(holder.inventory);
    }

    // ---------------------------------------------------------------- Calculation

    /**
     * Computes the currently executable upgrade for the output slot from the items in the template slot and equipment slot; returns null if none is executable, writing the reason key into {@code cause[0]}.
     * An unlocked mace is not handled here (it is advanced via the four line buttons); only the "unlock Wind Burst line" step goes through the output slot.
     */
    private Offer evaluate(Player player, ForgeHolder holder, String[] cause) {
        ItemStack equipment = holder.inventory.getItem(SLOT_EQUIPMENT);
        if (equipment == null || equipment.getType().isAir()) {
            cause[0] = "forge.put-equipment";
            return null;
        }
        if (HgwItems.isBound(equipment)) {
            return evaluateBound(player, holder, equipment, cause);
        }
        TemplateType template = HgwItems.templateType(holder.inventory.getItem(SLOT_TEMPLATE));
        if (template == null) {
            cause[0] = "forge.put-template";
            return null;
        }
        ItemKind kind = ItemKind.ofMaterial(equipment.getType().name());
        if (!kind.accepts(template)) {
            cause[0] = "forge.wrong-item";
            return null;
        }
        if (template == TemplateType.WIND_BURST) {
            // The Wind Burst template can only be applied to an unlocked mace
            cause[0] = "forge.need-mace-unlock";
            return null;
        }
        Route route = template == TemplateType.MAUL ? Route.MAUL_UNLOCK : UpgradeRoutes.primaryRoute(kind);
        Step step = UpgradeRoutes.next(route, 0, plugin.ruleConfig().forgeOptions());
        if (step == null) {
            cause[0] = "forge.max";
            return null;
        }
        return build(player, route, step, true, holder, equipment);
    }

    private Offer evaluateBound(Player player, ForgeHolder holder, ItemStack equipment, String[] cause) {
        Route bound = HgwItems.routeEnum(equipment);
        if (bound.isMace()) {
            if (!HgwItems.isMaceUnlocked(equipment)) {
                cause[0] = "forge.need-mace-unlock";
                return null;
            }
            TemplateType template = HgwItems.templateType(holder.inventory.getItem(SLOT_TEMPLATE));
            if (template == TemplateType.WIND_BURST) {
                if (HgwItems.isWindBurstUnlocked(equipment)) {
                    cause[0] = "forge.max";
                    return null;
                }
                Step step = UpgradeRoutes.next(Route.MAUL_WIND_UNLOCK, 0, plugin.ruleConfig().forgeOptions());
                return build(player, Route.MAUL_WIND_UNLOCK, step, true, holder, equipment);
            }
            if (template != null) {
                cause[0] = template == TemplateType.MAUL ? "forge.already-bound" : "forge.wrong-item";
                return null;
            }
            cause[0] = "forge.pick-line";
            return null;
        }
        Step step = UpgradeRoutes.next(bound, HgwItems.tier(equipment), plugin.ruleConfig().forgeOptions());
        if (step == null) {
            cause[0] = "forge.max";
            return null;
        }
        return build(player, bound, step, false, holder, equipment);
    }

    /** Turn a row of the rules table into actual cost and result material (handling the optional / replacement / not-applicable cases for netherite) */
    private Offer build(Player player, Route route, Step step, boolean consumesTemplate, ForgeHolder holder,
                        ItemStack equipment) {
        Cost cost = step.materials();
        String material = equipment.getType().name();
        String upgraded = UpgradeRoutes.upgradedMaterial(material);
        if (step.material() == MaterialRule.TO_NETHERITE) {
            if (upgraded == null) {
                // This equipment has no netherite version (leather / chainmail / gold): do not charge netherite ingots, and keep the material unchanged
                cost = cost.without(Currency.NETHERITE);
            } else {
                material = upgraded;
            }
        } else if (step.material() == MaterialRule.OPTIONAL_NETHERITE && holder.netheriteOption && upgraded != null) {
            cost = cost.plus(step.optionalMaterial());
            material = upgraded;
        }
        return new Offer(route, step, consumesTemplate, cost, material);
    }

    /** Lines the mace can currently advance */
    private List<Route> maceLines(ItemStack equipment) {
        List<Route> lines = new ArrayList<>();
        if (!HgwItems.isMaceUnlocked(equipment)) {
            return lines;
        }
        boolean windUnlocked = HgwItems.isWindBurstUnlocked(equipment);
        for (Route line : LINE_ROUTES) {
            if (line == Route.MAUL_WIND_BURST && !windUnlocked) {
                continue;
            }
            if (UpgradeRoutes.next(line, HgwItems.lineTier(equipment, line), plugin.ruleConfig().forgeOptions()) != null) {
                lines.add(line);
            }
        }
        return lines;
    }

    // ---------------------------------------------------------------- Rendering

    private void render(Player player, ForgeHolder holder) {
        Language language = plugin.getLanguage(player);
        Inventory inventory = holder.inventory;
        ItemStack equipment = holder.inventory.getItem(SLOT_EQUIPMENT);
        for (int i = 0; i < inventory.getSize(); i++) {
            if (i != SLOT_TEMPLATE && i != SLOT_EQUIPMENT) {
                inventory.setItem(i, null);
            }
        }
        inventory.setItem(LABEL_TEMPLATE, icon(Material.CHISELED_STONE_BRICKS, RuleText.line(language, "forge.slot-template"), List.of()));
        inventory.setItem(LABEL_EQUIPMENT, icon(Material.STONE_BRICKS, RuleText.line(language, "forge.slot-equipment"), List.of()));
        inventory.setItem(LABEL_MATERIAL, icon(Material.ITEM_FRAME, RuleText.line(language, "forge.slot-material"), List.of()));
        inventory.setItem(SLOT_INFO, icon(Material.ANVIL, RuleText.line(language, "forge.info"),
                RuleText.lines(language, "forge.info-lore")));

        String[] cause = {null};
        Offer offer = evaluate(player, holder, cause);
        EconomyService economy = plugin.economy();

        // Mace: one button for each of the four lines
        boolean unlockedMace = equipment != null && ItemKind.ofMaterial(equipment.getType().name()) == ItemKind.MACE
                && HgwItems.isMaceUnlocked(equipment);
        if (unlockedMace) {
            List<Route> lines = maceLines(equipment);
            for (int i = 0; i < LINE_ROUTES.length; i++) {
                Route line = LINE_ROUTES[i];
                if (line == Route.MAUL_WIND_BURST && !HgwItems.isWindBurstUnlocked(equipment)) {
                    inventory.setItem(LINE_SLOTS[i], icon(Material.GRAY_DYE, RuleText.line(language, "forge.line." + line.id()),
                            List.of(RuleText.line(language, "forge.need-wind-unlock"))));
                    continue;
                }
                if (!lines.contains(line)) {
                    inventory.setItem(LINE_SLOTS[i], icon(Material.GRAY_DYE, RuleText.line(language, "forge.line." + line.id()),
                            List.of(RuleText.line(language, "forge.max"))));
                    continue;
                }
                Step step = UpgradeRoutes.next(line, HgwItems.lineTier(equipment, line), plugin.ruleConfig().forgeOptions());
                boolean affordable = economy.canAfford(player, step.materials());
                List<Component> lore = stepLore(language, step, step.materials(), false);
                lore.add(RuleText.line(language, affordable ? "forge.click-upgrade" : "shop.not-enough",
                        plain(economy.missing(player, step.materials()))));
                inventory.setItem(LINE_SLOTS[i], icon(affordable ? Material.LIME_DYE : Material.RED_DYE,
                        RuleText.line(language, "forge.line." + line.id()), lore));
            }
        }

        if (offer == null) {
            String key = cause[0] == null ? "forge.put-equipment" : cause[0];
            inventory.setItem(SLOT_OUTPUT, icon(Material.BARRIER, RuleText.line(language, key), List.of()));
            inventory.setItem(SLOT_MATERIAL, icon(Material.ITEM_FRAME, RuleText.line(language, "forge.slot-material"), List.of()));
            return;
        }
        boolean affordable = economy.canAfford(player, offer.cost());
        List<Component> lore = stepLore(language, offer.step(), offer.cost(), offer.consumesTemplate());
        lore.add(RuleText.line(language, affordable ? "forge.click-upgrade" : "shop.not-enough",
                plain(economy.missing(player, offer.cost()))));
        ItemStack preview = equipment.clone();
        if (!offer.resultMaterial().equals(equipment.getType().name())) {
            Material material = Material.matchMaterial(offer.resultMaterial());
            if (material != null) {
                preview = retype(preview, material);
            }
        }
        preview.editMeta(meta -> meta.lore(lore));
        inventory.setItem(SLOT_OUTPUT, preview);
        inventory.setItem(SLOT_MATERIAL, icon(offer.step().enchants().isEmpty() ? Material.AMETHYST_SHARD : Material.DIAMOND,
                RuleText.line(language, "forge.slot-material"),
                List.of(RuleText.cost(language, offer.cost()), RuleText.line(language, "forge.material-from-inventory"))));
        if (offer.step().material() == MaterialRule.OPTIONAL_NETHERITE
                && UpgradeRoutes.upgradedMaterial(equipment.getType().name()) != null) {
            List<Component> optionLore = new ArrayList<>(RuleText.lines(language, "forge.netherite-option-lore"));
            optionLore.add(RuleText.cost(language, offer.step().optionalMaterial()));
            inventory.setItem(SLOT_NETHERITE_OPTION, icon(holder.netheriteOption ? Material.NETHERITE_INGOT : Material.COAL,
                    RuleText.line(language, holder.netheriteOption ? "forge.netherite-on" : "forge.netherite-off"), optionLore));
        }
    }

    private List<Component> stepLore(Language language, Step step, Cost cost, boolean consumesTemplate) {
        List<Component> lore = new ArrayList<>();
        lore.add(RuleText.line(language, "forge.result", String.valueOf(step.to()), describeEnchants(language, step)));
        if (consumesTemplate) {
            lore.add(RuleText.line(language, "forge.consumes-template"));
        }
        lore.add(RuleText.cost(language, cost).colorIfAbsent(NamedTextColor.GOLD));
        return lore;
    }

    private static String describeEnchants(Language language, Step step) {
        List<String> parts = new ArrayList<>();
        for (Enchant enchant : step.enchants()) {
            parts.add(RuleText.raw(language, "enchant." + enchant.id()) + " " + UpgradeRoutes.roman(enchant.level()));
        }
        return String.join(" + ", parts);
    }

    private static ItemStack icon(Material material, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(name);
            meta.lore(lore);
        });
        return item;
    }

    /** Change material while preserving existing item data (enchants, durability, tags) */
    private static ItemStack retype(ItemStack source, Material material) {
        ItemStack result = new ItemStack(material);
        if (source.hasItemMeta()) {
            result.setItemMeta(Bukkit.getItemFactory().asMetaFor(source.getItemMeta(), material));
        }
        return result;
    }

    private static String plain(Component component) {
        return component == null ? "" : PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static ItemKind kindOf(ItemStack item) {
        return item == null ? ItemKind.OTHER : ItemKind.ofMaterial(item.getType().name());
    }

    private static boolean isUpgradable(ItemStack item) {
        ItemKind kind = kindOf(item);
        return kind != ItemKind.HARNESS && UpgradeRoutes.primaryRoute(kind) != null;
    }

    // ---------------------------------------------------------------- Events

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder(false) instanceof ForgeHolder holder) || holder.gui != this) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }
        // Player's own inventory: normal clicks are allowed (taking items onto the cursor), but shift-clicks that insert items into the forge are forbidden
        if (event.getClickedInventory() != holder.inventory) {
            if (event.isShiftClick()) {
                event.setCancelled(true);
            }
            return;
        }
        event.setCancelled(true);
        int slot = event.getSlot();
        ItemStack cursor = event.getCursor();
        if (slot == SLOT_TEMPLATE || slot == SLOT_EQUIPMENT) {
            handleInput(player, holder, slot, event);
        } else if (slot == SLOT_OUTPUT) {
            if (upgrade(player, holder)) {
                render(player, holder);
            }
        } else if (slot == SLOT_NETHERITE_OPTION) {
            holder.netheriteOption = !holder.netheriteOption;
            render(player, holder);
        } else {
            for (int i = 0; i < LINE_SLOTS.length; i++) {
                if (slot == LINE_SLOTS[i] && upgradeMaceLine(player, holder, LINE_ROUTES[i])) {
                    render(player, holder);
                    break;
                }
            }
        }
    }

    /** Input slots: click with an empty cursor to retrieve the item; with a valid item on the cursor and an empty slot, place one item */
    private void handleInput(Player player, ForgeHolder holder, int slot, InventoryClickEvent event) {
        ItemStack cursor = event.getCursor();
        ItemStack current = holder.inventory.getItem(slot);
        boolean cursorEmpty = cursor == null || cursor.getType().isAir();
        boolean slotEmpty = current == null || current.getType().isAir();
        if (cursorEmpty && !slotEmpty) {
            event.getView().setCursor(current);
            holder.inventory.setItem(slot, null);
        } else if (!cursorEmpty && slotEmpty) {
            boolean valid = slot == SLOT_TEMPLATE ? HgwItems.templateType(cursor) != null : isUpgradable(cursor);
            if (!valid) {
                Text.send(player, RuleText.raw(plugin.getLanguage(player),
                        slot == SLOT_TEMPLATE ? "forge.not-a-template" : "forge.not-upgradable"));
                return;
            }
            ItemStack placed = cursor.clone();
            placed.setAmount(1);
            holder.inventory.setItem(slot, placed);
            cursor.setAmount(cursor.getAmount() - 1);
            event.getView().setCursor(cursor.getAmount() > 0 ? cursor : null);
        }
        render(player, holder);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder(false) instanceof ForgeHolder holder && holder.gui == this) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder(false) instanceof ForgeHolder holder) || holder.gui != this
                || !(event.getPlayer() instanceof Player player)) {
            return;
        }
        for (int slot : INPUT_SLOTS) {
            ItemStack item = holder.inventory.getItem(slot);
            if (item != null && !item.getType().isAir()) {
                holder.inventory.setItem(slot, null);
                Map<Integer, ItemStack> leftover = player.getInventory().addItem(item);
                for (ItemStack stack : leftover.values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), stack);
                }
            }
        }
    }

    // ---------------------------------------------------------------- Execution

    /** Execute the upgrade shown in the output slot (first application / subsequent upgrade / Wind Burst unlock) */
    private boolean upgrade(Player player, ForgeHolder holder) {
        String[] cause = {null};
        Offer offer = evaluate(player, holder, cause);
        Language language = plugin.getLanguage(player);
        if (offer == null) {
            if (cause[0] != null) {
                Text.send(player, RuleText.raw(language, cause[0]));
            }
            return false;
        }
        EconomyService economy = plugin.economy();
        if (!economy.take(player, offer.cost())) {
            Text.send(player, RuleText.raw(language, "shop.not-enough", plain(economy.missing(player, offer.cost()))));
            return false;
        }
        ItemStack equipment = holder.inventory.getItem(SLOT_EQUIPMENT);
        if (offer.consumesTemplate()) {
            consumeOne(holder, SLOT_TEMPLATE);
            arena.getStatistics().recordTemplateUsed(player);
        }
        boolean firstBind = !HgwItems.isBound(equipment);
        ItemStack result = equipment;
        if (!offer.resultMaterial().equals(equipment.getType().name())) {
            Material material = Material.matchMaterial(offer.resultMaterial());
            if (material != null) {
                result = retype(equipment, material);
            }
        }
        if (offer.route() == Route.MAUL_WIND_UNLOCK) {
            HgwItems.markWindBurstUnlocked(result);
        } else {
            HgwItems.bind(result, offer.route(), offer.step().to(), null, -1, firstBind ? player.getUniqueId() : null);
        }
        HgwItems.applyEnchants(result, offer.step().enchants());
        decorate(result, language);
        holder.inventory.setItem(SLOT_EQUIPMENT, result);
        arena.getStatistics().recordUpgradePerformed(player);
        SoundUtil.play(player, "alloy-done", Sound.BLOCK_ANVIL_USE, 1, 1.2f);
        Text.send(player, RuleText.line(language, "forge.done",
                String.valueOf(offer.step().to()), describeEnchants(language, offer.step())));
        return true;
    }

    /** Advance one of the mace's lines (Rules §9.5: the three lines can advance simultaneously; the Wind Burst line requires binding the Wind Burst template first) */
    private boolean upgradeMaceLine(Player player, ForgeHolder holder, Route line) {
        ItemStack equipment = holder.inventory.getItem(SLOT_EQUIPMENT);
        Language language = plugin.getLanguage(player);
        if (kindOf(equipment) != ItemKind.MACE || !HgwItems.isMaceUnlocked(equipment)) {
            return false;
        }
        if (line == Route.MAUL_WIND_BURST && !HgwItems.isWindBurstUnlocked(equipment)) {
            Text.send(player, RuleText.raw(language, "forge.need-wind-unlock"));
            return false;
        }
        Step step = UpgradeRoutes.next(line, HgwItems.lineTier(equipment, line), plugin.ruleConfig().forgeOptions());
        if (step == null) {
            Text.send(player, RuleText.raw(language, "forge.max"));
            return false;
        }
        EconomyService economy = plugin.economy();
        if (!economy.take(player, step.materials())) {
            Text.send(player, RuleText.raw(language, "shop.not-enough", plain(economy.missing(player, step.materials()))));
            return false;
        }
        HgwItems.bind(equipment, null, -1, line, step.to(), null);
        HgwItems.applyEnchants(equipment, step.enchants());
        decorate(equipment, language);
        arena.getStatistics().recordUpgradePerformed(player);
        SoundUtil.play(player, "alloy-done", Sound.BLOCK_ANVIL_USE, 1, 1.2f);
        Text.send(player, RuleText.line(language, "forge.done",
                String.valueOf(step.to()), describeEnchants(language, step)));
        return true;
    }

    private static void consumeOne(ForgeHolder holder, int slot) {
        ItemStack item = holder.inventory.getItem(slot);
        if (item == null) {
            return;
        }
        item.setAmount(item.getAmount() - 1);
        holder.inventory.setItem(slot, item.getAmount() > 0 ? item : null);
    }

    /** Bound equipment description: tier name, progress on each line, non-tradable notice, bound player */
    private static void decorate(ItemStack item, Language language) {
        List<Component> lore = new ArrayList<>();
        lore.add(RuleText.tier(language, HgwItems.tier(item)));
        for (Route line : LINE_ROUTES) {
            int tier = HgwItems.lineTier(item, line);
            if (tier > 0) {
                lore.add(Text.mm("<gray>" + RuleText.raw(language, "forge.line." + line.id())
                        + " <dark_gray>T" + tier + " <dark_gray>" + UpgradeRoutes.roman(tier)));
            }
        }
        lore.addAll(RuleText.lines(language, "forge.bound-lore"));
        String owner = HgwItems.owner(item);
        if (owner != null) {
            lore.add(RuleText.line(language, "forge.owner", ownerName(owner)));
        }
        item.editMeta(meta -> meta.lore(lore));
    }

    private static String ownerName(String uuid) {
        try {
            Player player = Bukkit.getPlayer(UUID.fromString(uuid));
            return player == null ? "—" : player.getName();
        } catch (IllegalArgumentException e) {
            return "—";
        }
    }
}
