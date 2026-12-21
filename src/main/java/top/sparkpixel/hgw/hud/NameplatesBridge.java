package top.sparkpixel.hgw.hud;

import net.momirealms.customnameplates.api.CNPlayer;
import top.sparkpixel.hgw.util.Text;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Custom Nameplates bridge.
 * <p>
 * The CNP 3.0.33 API does not provide a "send text to a specific player immediately" interface: its action bar / BossBar modules are driven by CNP's own configuration
 * and pull values through placeholders. Therefore this bridge does one thing only — register player placeholders for server admins to reference in CNP module configs:
 * <pre>
 *   %hgw_timer%   Global timer        06:17
 *   %hgw_border%  Border-shrink countdown   Next border shrink in: 0:21   (empty when no shrink is pending)
 *   %hgw_team%    Team name / alive status
 *   %hgw_result%  Victory / result text                         (empty until resolved)
 * </pre>
 * Text templates come from {@code hud.lines} in this plugin's {@code config.yml}; placeholders only resolve values per player.
 * <p>
 * This class is only loaded after Custom Nameplates is detected; when not installed, no CNP class resolution is triggered.
 */
public final class NameplatesBridge {

    public static final String TIMER = "%hgw_timer%";
    public static final String BORDER = "%hgw_border%";
    public static final String TEAM = "%hgw_team%";
    public static final String RESULT = "%hgw_result%";
    public static final String ACTIVE = "%hgw_active%";

    public enum TextFormat { MINIMESSAGE, LEGACY, PLAIN }

    private final Map<UUID, HudModel> models = new ConcurrentHashMap<>();
    private final Function<String, String> templates;
    private final TextFormat format;
    private final Object placeholderManager;
    private boolean registered;

    /**
     * @param templates Returns the {@code hud.lines.<key>} text template
     * @param format    Text format of placeholder return values (the format expected by CNP needs runtime confirmation, see doc Q-8)
     * @param manager   The CNP PlaceholderManager instance (passed as Object to avoid binding this class's signature directly to CNP types)
     */
    public NameplatesBridge(Function<String, String> templates, TextFormat format, Object manager) {
        this.templates = templates;
        this.format = format == null ? TextFormat.MINIMESSAGE : format;
        this.placeholderManager = manager;
    }

    void put(UUID id, HudModel model) {
        if (model == null) {
            models.remove(id);
        } else {
            models.put(id, model);
        }
    }

    void remove(UUID id) {
        models.remove(id);
    }

    int size() {
        return models.size();
    }

    /** Registers the four placeholders; returns whether all succeeded */
    @SuppressWarnings("unchecked")
    public boolean register(int refreshMillis) {
        if (registered || placeholderManager == null) {
            return registered;
        }
        try {
            net.momirealms.customnameplates.api.placeholder.PlaceholderManager pm =
                    (net.momirealms.customnameplates.api.placeholder.PlaceholderManager) placeholderManager;
            int interval = Math.max(100, refreshMillis);
            pm.registerPlayerPlaceholder(TIMER, interval, (Function<CNPlayer, String>) this::timerOf);
            pm.registerPlayerPlaceholder(BORDER, interval, (Function<CNPlayer, String>) this::borderOf);
            pm.registerPlayerPlaceholder(TEAM, interval, (Function<CNPlayer, String>) this::teamOf);
            pm.registerPlayerPlaceholder(RESULT, interval, (Function<CNPlayer, String>) this::resultOf);
            pm.registerPlayerPlaceholder(ACTIVE, interval, (Function<CNPlayer, String>) p -> String.valueOf(models.containsKey(p.uuid())));
            registered = true;
        } catch (Throwable t) {
            registered = false;
        }
        return registered;
    }

    /** Unregisters all placeholders (on plugin disable) */
    public void unregister() {
        if (!registered || placeholderManager == null) {
            registered = false;
            return;
        }
        try {
            net.momirealms.customnameplates.api.placeholder.PlaceholderManager pm =
                    (net.momirealms.customnameplates.api.placeholder.PlaceholderManager) placeholderManager;
            for (String id : new String[]{TIMER, BORDER, TEAM, RESULT, ACTIVE}) {
                pm.unregisterPlaceholder(id);
            }
        } catch (Throwable ignored) {
            // CNP is unloaded or the API is incompatible
        }
        registered = false;
        models.clear();
    }

    public boolean isRegistered() {
        return registered;
    }

    /** Confirms at runtime whether a placeholder was actually registered successfully (used by selftest hud) */
    public boolean isPlaceholderRegistered(String id) {
        if (placeholderManager == null) {
            return false;
        }
        try {
            net.momirealms.customnameplates.api.placeholder.PlaceholderManager pm =
                    (net.momirealms.customnameplates.api.placeholder.PlaceholderManager) placeholderManager;
            return pm.getRegisteredPlaceholder(id) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- The following methods may be called by CNP's refresh threads: only read the ConcurrentHashMap and immutable HudModel ----

    public String timerOf(CNPlayer player) {
        HudModel model = models.get(player.uuid());
        return model == null ? "" : render(templates.apply("timer"), model, "timer");
    }

    public String borderOf(CNPlayer player) {
        HudModel model = models.get(player.uuid());
        if (model == null || !model.hasBorderCountdown()) {
            return "";
        }
        return render(templates.apply("border"), model, "border");
    }

    public String teamOf(CNPlayer player) {
        HudModel model = models.get(player.uuid());
        if (model == null || !model.hasTeam() || model.ended()) {
            return "";
        }
        return render(templates.apply("team"), model, "team");
    }

    public String resultOf(CNPlayer player) {
        HudModel model = models.get(player.uuid());
        if (model == null || !model.hasResult()) {
            return "";
        }
        return render(model.winnerDisplay() == null ? templates.apply("draw") : templates.apply("result"), model, "result");
    }

    private String render(String template, HudModel model, String key) {
        String mini = HudLine.render(template, model);
        return switch (format) {
            case LEGACY -> Text.legacy(mini);
            case PLAIN -> net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(Text.mm(mini));
            case MINIMESSAGE -> mini;
        };
    }
}
