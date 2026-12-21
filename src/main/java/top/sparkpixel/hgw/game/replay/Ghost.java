package top.sparkpixel.hgw.game.replay;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.util.EulerAngle;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * A "ghost" in a replay: represents a player or a ghast at recording time.
 * <p>
 * A player is shown as an invisible armor stand: it wears the player's head (to show their skin), holds the item they held at recording time, and has a name above it;
 * a ghast is shown as a white block with a name. All entities have no gravity and no collision, exist only during playback, and are removed when playback ends.
 */
final class Ghost {

    private static final float GHAST_SIZE = 1.4f;

    private final Entity body;
    private final TextDisplay label;
    private final boolean player;
    private final float size;
    private String item;
    private boolean visible = true;
    private int swingTicks;

    private Ghost(Entity body, TextDisplay label, boolean player, float size) {
        this.body = body;
        this.label = label;
        this.player = player;
        this.size = size;
    }

    static Ghost spawn(World world, Location location, ReplayCodec.Entity entity) {
        boolean player = ReplayCodec.PLAYER.equals(entity.kind());
        TextDisplay label = world.spawn(location, TextDisplay.class, display -> {
            display.text(top.sparkpixel.hgw.util.Text.mm("<" + color(entity.team()) + ">" + entity.name()));
            display.setBillboard(Display.Billboard.CENTER);
            display.setShadowed(true);
            display.setSeeThrough(true);
            display.setViewRange(0.6f);
            display.setPersistent(false);
        });
        Entity body;
        float size;
        if (player) {
            body = world.spawn(location, ArmorStand.class, stand -> {
                stand.setInvisible(true);
                stand.setGravity(false);
                stand.setCollidable(false);
                stand.setBasePlate(false);
                stand.setPersistent(false);
                if (entity.uuid() != null) {
                    ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                    head.editMeta(SkullMeta.class, meta -> meta.setOwningPlayer(
                            org.bukkit.Bukkit.getOfflinePlayer(entity.uuid())));
                    stand.getEquipment().setItem(EquipmentSlot.HEAD, head);
                }
            });
            size = 1f;
        } else {
            body = world.spawn(location, BlockDisplay.class, display -> {
                display.setBlock(Material.WHITE_CONCRETE.createBlockData());
                display.setPersistent(false);
            });
            size = GHAST_SIZE;
            transform((BlockDisplay) body, size);
        }
        body.addPassenger(label);
        return new Ghost(body, label, player, size);
    }

    private static void transform(BlockDisplay display, float scale) {
        display.setTransformation(new org.bukkit.util.Transformation(
                new Vector3f(0f, -0.7f, 0f), new AxisAngle4f(0f, 0f, 0f, 1f),
                new Vector3f(scale, scale, scale), new AxisAngle4f(0f, 0f, 0f, 1f)));
    }

    /** Text visibility distance: normally 0.6; when hidden a tiny value is used (0 means "use default" and cannot be used to hide) */
    private static void labelVisible(TextDisplay label, boolean visible) {
        label.setViewRange(visible ? 0.6f : 1.0e-4f);
    }

    private static String color(String team) {
        if (team == null) {
            return "gray";
        }
        return switch (team) {
            case "红队", "红", "RED", "Red" -> "red";
            case "蓝队", "蓝", "BLUE", "Blue" -> "blue";
            case "黄队", "黄", "YELLOW", "Yellow" -> "yellow";
            case "绿队", "绿", "GREEN", "Green" -> "green";
            default -> "gray";
        };
    }

    /** Place the ghost at a position between two sampled frames (alpha is 0~1); itemName is the item held at recording time */
    void place(ReplayCodec.Pose from, ReplayCodec.Pose to, double alpha) {
        ReplayCodec.Pose target = to == null ? from : to;
        double x = from.x() + (target.x() - from.x()) * alpha;
        double y = from.y() + (target.y() - from.y()) * alpha;
        double z = from.z() + (target.z() - from.z()) * alpha;
        float yaw = lerpAngle(from.yaw(), target.yaw(), (float) alpha);
        float pitch = from.pitch() + (target.pitch() - from.pitch()) * (float) alpha;
        body.teleport(new Location(body.getWorld(), x, y, z, yaw, 0f));
        if (body instanceof ArmorStand stand) {
            stand.setHeadPose(new EulerAngle(Math.toRadians(-pitch), 0, 0));
            String held = from.item();
            if (!java.util.Objects.equals(item, held)) {
                item = held;
                Material material = held == null ? null : Material.matchMaterial(held);
                stand.getEquipment().setItem(EquipmentSlot.HAND,
                        material == null || material.isAir() ? null : new ItemStack(material));
            }
        }
    }

    private static float lerpAngle(float from, float to, float alpha) {
        float delta = ((to - from) % 360f + 540f) % 360f - 180f;
        return from + delta * alpha;
    }

    /** The object is absent in this frame (offline, dead): hide it */
    void hide() {
        if (!visible) {
            return;
        }
        visible = false;
        labelVisible(label, false);
        if (body instanceof ArmorStand stand) {
            stand.setVisible(false);
        } else if (body instanceof BlockDisplay display) {
            transform(display, 0f);
        }
    }

    void show() {
        if (visible) {
            return;
        }
        visible = true;
        labelVisible(label, true);
        if (body instanceof ArmorStand stand) {
            stand.setVisible(true);
        } else if (body instanceof BlockDisplay display) {
            transform(display, size);
        }
    }

    boolean visible() {
        return visible;
    }

    Location location() {
        return body.getLocation();
    }

    boolean isPlayer() {
        return player;
    }

    /** Play a single swing animation */
    void swing() {
        if (body instanceof ArmorStand && swingTicks <= 0) {
            swingTicks = 8;
            ((ArmorStand) body).setRightArmPose(new EulerAngle(-Math.PI * 0.9, 0, 0));
        }
    }

    void tick() {
        if (swingTicks > 0 && body instanceof ArmorStand stand) {
            swingTicks--;
            if (swingTicks == 0) {
                stand.setRightArmPose(EulerAngle.ZERO);
            }
        }
    }

    void remove() {
        body.removePassenger(label);
        label.remove();
        body.remove();
    }
}
