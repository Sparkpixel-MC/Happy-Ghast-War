package top.sparkpixel.hgw.game.rule;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Unique items (Rules §11). Four rule items, plus the legacy "Cannon" (not in the rules, disabled by default).
 * <p>
 * Items are identified by the plugin's item tag rather than by display name (audit H-39).
 */
public enum UniqueItem {
    /** Catapult: right-click to launch yourself, 20 second cooldown */
    CATAPULT("catapult", "PISTON", false),
    /** Rapid crossbow: automatic reload */
    RAPID_CROSSBOW("rapid_crossbow", "CROSSBOW", false),
    /** Teleport hook: cast to record a position, reel in to teleport, 15 second cooldown */
    TELEPORT_HOOK("teleport_hook", "FISHING_ROD", false),
    /** Heavy crossbow: high damage, no drop-off, slow fire rate */
    HEAVY_CROSSBOW("heavy_crossbow", "CROSSBOW", false),
    /** Legacy cannon (outside the rules, disabled by default) */
    CANNON("cannon", "DISPENSER", true);

    private final String id;
    private final String material;
    private final boolean legacy;

    UniqueItem(String id, String material, boolean legacy) {
        this.id = id;
        this.material = material;
        this.legacy = legacy;
    }

    public String id() {
        return id;
    }

    /** Vanilla material name used for the item's appearance */
    public String material() {
        return material;
    }

    /** Whether this is a legacy item outside the rules */
    public boolean isLegacy() {
        return legacy;
    }

    /** Whether this is one of the four items defined by Rules §11 */
    public boolean isRuleItem() {
        return !legacy;
    }

    public static UniqueItem byId(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        for (UniqueItem item : values()) {
            if (item.id.equals(value)) {
                return item;
            }
        }
        return null;
    }

    /** The four items defined by the rules */
    public static List<UniqueItem> ruleItems() {
        List<UniqueItem> items = new ArrayList<>();
        for (UniqueItem item : values()) {
            if (item.isRuleItem()) {
                items.add(item);
            }
        }
        return items;
    }
}
