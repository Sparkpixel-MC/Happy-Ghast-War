package top.sparkpixel.hgw.hud;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.entity.Player;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * HUD service: one independent view per player (independent BossBar + action bar), driven by match state.
 * <p>
 * State flow: each refresh cycle, {@code Arena} builds a {@link HudModel} for each player present → {@link #update(Player, HudModel)}.
 * Rendering only sends packets when text changes. {@link #hide(UUID)} is called when a player leaves, the match ends, the world unloads, or the plugin is disabled.
 * <p>
 * Backends:
 * <ul>
 *   <li>Built-in: BossBar (border countdown / result text) + action bar (global timer), always available;</li>
 *   <li>Custom Nameplates: registers {@code %hgw_*%} placeholders; whether and where they are displayed is determined by CNP's own configuration.</li>
 * </ul>
 * All visible-side updates are performed on the main thread.
 */
public final class HudService {

    public enum Backend { AUTO, NAMEPLATES, BUKKIT }

    /** A single player's view; bar is null when the BossBar is disabled. Read and written only on the main thread. */
    private static final class View {
        final BossBar bar;
        /** Team status line; null when disabled */
        final BossBar teamBar;
        String lastBoss = "";
        String lastTeam = "";
        String lastAction = "";
        boolean teamBarVisible = false;

        View(BossBar bar, BossBar teamBar) {
            this.bar = bar;
            this.teamBar = teamBar;
        }
    }

    private final HappyGhastWar plugin;
    private final Map<UUID, View> views = new HashMap<>();
    /** Read-only for Custom Nameplates' threads */
    private final Map<UUID, HudModel> models = new ConcurrentHashMap<>();
    /** Text templates; on each enable() wholly replaced with an immutable snapshot for thread-safe reads by Custom Nameplates' refresh thread */
    private volatile Map<String, String> lines = Map.of();

    private NameplatesBridge nameplates;
    private boolean enabled;
    private Backend backend = Backend.AUTO;
    private boolean bossbarEnabled = true;
    private boolean actionbarEnabled = true;
    /** Second BossBar: team and Ghast status (displayed below the first one) */
    private boolean teamBarEnabled = true;
    private BarColor teamBarColor = BarColor.GREEN;
    private BarColor barColor = BarColor.YELLOW;
    private BarStyle barStyle = BarStyle.SOLID;
    private int refreshMillis = 500;

    public HudService(HappyGhastWar plugin) {
        this.plugin = plugin;
    }

    /** Read configuration and attempt to hook Custom Nameplates (CNP may become ready later than this plugin, so it is attempted again on show) */
    public void enable() {
        enabled = plugin.getConfig().getBoolean("hud.enabled", true);
        backend = parse(Backend.class, plugin.getConfig().getString("hud.backend", "AUTO"), Backend.AUTO);
        bossbarEnabled = plugin.getConfig().getBoolean("hud.bossbar.enabled", true);
        actionbarEnabled = plugin.getConfig().getBoolean("hud.actionbar.enabled", true);
        teamBarEnabled = bossbarEnabled && plugin.getConfig().getBoolean("hud.bossbar.team-line", true);
        teamBarColor = parse(BarColor.class, plugin.getConfig().getString("hud.bossbar.team-color", "GREEN"), BarColor.GREEN);
        barColor = parse(BarColor.class, plugin.getConfig().getString("hud.bossbar.color", "YELLOW"), BarColor.YELLOW);
        barStyle = parse(BarStyle.class, plugin.getConfig().getString("hud.bossbar.style", "SOLID"), BarStyle.SOLID);
        refreshMillis = Math.max(100, plugin.getConfig().getInt("hud.nameplates.refresh-ms", 500));
        Map<String, String> loaded = new HashMap<>();
        loaded.put("timer", plugin.getConfig().getString("hud.lines.timer",
                "<yellow>■ 对局时间 <white>{time}"));
        loaded.put("border", plugin.getConfig().getString("hud.lines.border",
                "<red>■ 边界将在 <yellow>{border_time} <red>后上升 <gray>请尽快回到安全区"));
        loaded.put("result", plugin.getConfig().getString("hud.lines.result",
                "<green>■ {winner_color}{winner}队乐魂存活获胜 <dark_gray>│ <gray>对局时长 <white>{end_time}"));
        loaded.put("draw", plugin.getConfig().getString("hud.lines.draw",
                "<gray>■ 对局结束 <white>{end_time} <dark_gray>│ <gray>没有队伍存活到最后，本局平局"));
        loaded.put("team", plugin.getConfig().getString("hud.lines.team",
                "{team_color}■ {team}队 <gray>乐魂 <green>✔{ghast_alive}<gray>/{ghast_total} <dark_gray>│ <gray>存活队友 <white>{team_players}"));
        this.lines = Map.copyOf(loaded);
        hookNameplates();
    }

    /** Reload configuration: remove all views first, then rebuild according to the new configuration (automatically re-shown on the next update) */
    public void reload() {
        hideAll();
        enable();
    }

    /** Plugin disable: remove all views and unregister placeholders */
    public void shutdown() {
        hideAll();
        if (nameplates != null) {
            nameplates.unregister();
            nameplates = null;
        }
        enabled = false;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Backend getBackend() {
        return backend;
    }

    public NameplatesBridge nameplates() {
        return nameplates;
    }

    /** Create a view for the player (reuse it if it already exists) */
    public void show(Player player) {
        if (!enabled || player == null || backend == Backend.NAMEPLATES) {
            return;
        }
        if (nameplates == null) {
            hookNameplates();
        }
        views.computeIfAbsent(player.getUniqueId(), id -> {
            BossBar bar = null;
            BossBar teamBar = null;
            if (bossbarEnabled) {
                // Adventure BossBar keeps MiniMessage components intact (Bukkit BossBar only supports legacy strings)
                bar = BossBar.bossBar(Component.empty(), 1.0f, toAdventureColor(barColor), toOverlay(barStyle));
                player.showBossBar(bar);
                if (teamBarEnabled) {
                    teamBar = BossBar.bossBar(Component.empty(), 1.0f, toAdventureColor(teamBarColor), BossBar.Overlay.NOTCHED_10);
                }
            }
            return new View(bar, teamBar);
        });
    }

    private static BossBar.Color toAdventureColor(BarColor color) {
        try {
            return BossBar.Color.valueOf(color.name());
        } catch (IllegalArgumentException e) {
            return BossBar.Color.YELLOW;
        }
    }

    private static BossBar.Overlay toOverlay(BarStyle style) {
        return switch (style) {
            case SEGMENTED_6 -> BossBar.Overlay.NOTCHED_6;
            case SEGMENTED_10 -> BossBar.Overlay.NOTCHED_10;
            case SEGMENTED_12 -> BossBar.Overlay.NOTCHED_12;
            case SEGMENTED_20 -> BossBar.Overlay.NOTCHED_20;
            default -> BossBar.Overlay.PROGRESS;
        };
    }

    /** Remove all HUD for the player (BossBar, placeholder data); recreated when entering a match again */
    public void hide(UUID id) {
        View view = views.remove(id);
        Player player = Bukkit.getPlayer(id);
        if (player != null) {
            if (view != null && view.bar != null) {
                player.hideBossBar(view.bar);
            }
            if (view != null && view.teamBar != null) {
                player.hideBossBar(view.teamBar);
            }
        }
        models.remove(id);
        if (nameplates != null) {
            nameplates.remove(id);
        }
    }

    public boolean isShowing(UUID id) {
        return views.containsKey(id);
    }

    /** Number of players currently holding a view (for doctor) */
    public int viewCount() {
        return views.size();
    }

    public void hideAll() {
        for (UUID id : new ArrayList<>(views.keySet())) {
            hide(id);
        }
        // The NAMEPLATES backend does not create views, but update() still writes models;
        // iterating only over views would leave placeholder snapshots behind, so models must also be cleared.
        for (UUID id : new ArrayList<>(models.keySet())) {
            hide(id);
        }
    }

    /** Write a player's latest snapshot and render */
    public void update(Player player, HudModel model) {
        if (!enabled || player == null || !player.isOnline()) {
            return;
        }
        models.put(player.getUniqueId(), model);
        if (nameplates != null) {
            nameplates.put(player.getUniqueId(), model);
        }
        if (backend == Backend.NAMEPLATES) {
            return;
        }
        show(player);
        View view = views.get(player.getUniqueId());
        if (view == null) {
            return;
        }
        if (view.bar != null) {
            String title = bossTitle(model);
            if (!title.equals(view.lastBoss)) {
                view.bar.name(Text.mm(title));
                view.bar.progress((float) bossProgress(model));
                view.lastBoss = title;
            }
            // Team status line: hidden when there is no team (e.g. spectators)
            if (view.teamBar != null) {
                boolean hasTeam = model.teamDisplay() != null && !model.teamDisplay().isEmpty();
                if (hasTeam != view.teamBarVisible) {
                    if (hasTeam) {
                        player.showBossBar(view.teamBar);
                    } else {
                        player.hideBossBar(view.teamBar);
                    }
                    view.teamBarVisible = hasTeam;
                }
                String team = hasTeam ? HudLine.render(lines.get("team"), model) : "";
                if (!team.equals(view.lastTeam)) {
                    view.teamBar.name(Text.mm(team));
                    int total = Math.max(0, model.ghastTotal());
                    view.teamBar.progress(total == 0 ? 0.0f
                            : (float) Math.max(0.0, Math.min(1.0, model.ghastAlive() / (double) total)));
                    view.lastTeam = team;
                }
            }
        }
        if (actionbarEnabled) {
            String action = HudLine.render(lines.get("timer"), model);
            if (!action.equals(view.lastAction)) {
                player.sendActionBar(Text.mm(action));
                view.lastAction = action;
            }
        }
    }

    /** BossBar title selection: result text &gt; border countdown &gt; global timer */
    public String bossTitle(HudModel model) {
        String template;
        if (model.hasResult()) {
            template = model.winnerDisplay() == null ? lines.get("draw") : lines.get("result");
        } else if (model.hasBorderCountdown()) {
            template = lines.get("border");
        } else {
            template = lines.get("timer");
        }
        return HudLine.render(template, model);
    }

    /** For selftest assertions: the plain text of a player's current BossBar title */
    public String bossTitleOf(UUID id) {
        View view = views.get(id);
        return view == null || view.bar == null ? null
                : PlainTextComponentSerializer.plainText().serialize(view.bar.name());
    }

    /** For selftest assertions: a player's current snapshot */
    public HudModel modelOf(UUID id) {
        return models.get(id);
    }

    /** For selftest: directly drive an online player's view with the given snapshot */
    public void renderForTest(Player player, HudModel model) {
        show(player);
        update(player, model);
    }

    /** Diagnostics: number of view holders no longer online (greater than 0 indicates a view leak) */
    public int orphanViewCount() {
        int n = 0;
        for (UUID id : views.keySet()) {
            if (Bukkit.getPlayer(id) == null) {
                n++;
            }
        }
        return n;
    }

    /** Whether a BossBar is configured (doctor uses this to verify the BossBar count) */
    public boolean isBossbarEnabled() {
        return bossbarEnabled;
    }

    /** For diagnostics/selftest: render the given snapshot by line key (timer / border / result / draw / team), returning uncolored MiniMessage source */
    public String renderLine(String key, HudModel model) {
        String template = lines.get(key);
        return template == null ? null : HudLine.render(template, model);
    }

    private double bossProgress(HudModel model) {
        if (model.hasResult()) {
            return 0.0;
        }
        if (model.shrinkTotalSeconds() <= 0) {
            return 1.0;
        }
        double p = (double) model.shrinkRemainingSeconds() / model.shrinkTotalSeconds();
        return Math.max(0.0, Math.min(1.0, p));
    }

    private void hookNameplates() {
        if (nameplates != null || backend == Backend.BUKKIT) {
            return;
        }
        if (Bukkit.getPluginManager().getPlugin("CustomNameplates") == null) {
            if (backend == Backend.NAMEPLATES) {
                plugin.getLogger().warning("hud.backend=NAMEPLATES but CustomNameplates is not installed; no HUD will be rendered.");
            }
            return;
        }
        try {
            NameplatesBridge.TextFormat format = parse(NameplatesBridge.TextFormat.class,
                    plugin.getConfig().getString("hud.nameplates.text-format", "MINIMESSAGE"),
                    NameplatesBridge.TextFormat.MINIMESSAGE);
            nameplates = NameplatesHook.create(key -> lines.getOrDefault(key, ""), format);
            if (nameplates.register(refreshMillis)) {
                plugin.getLogger().info("Hooked Custom Nameplates: placeholders %hgw_timer% %hgw_border% %hgw_team% %hgw_result% registered.");
            } else {
                plugin.getLogger().warning("Custom Nameplates is installed but placeholders could not be registered; built-in HUD remains active.");
                nameplates = null;
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Custom Nameplates hook failed (" + t.getClass().getSimpleName()
                    + ": " + t.getMessage() + "); built-in HUD remains active.");
            nameplates = null;
        }
    }

    /** Isolate direct references to CNP classes in this nested class; this class is not loaded when CNP is not installed */
    private static final class NameplatesHook {
        static NameplatesBridge create(Function<String, String> templates, NameplatesBridge.TextFormat format) {
            net.momirealms.customnameplates.api.CustomNameplates cnp =
                    net.momirealms.customnameplates.api.CustomNameplatesAPI.getInstance().plugin();
            Object manager = cnp.getPlaceholderManager();
            return new NameplatesBridge(templates, format, manager);
        }
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, E fallback) {
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            return fallback;
        }
    }
}
