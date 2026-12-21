package top.sparkpixel.hgw.game.replay;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.replay.ReplayCodec.Replay;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * A single replay viewing session: replays a recorded match tick by tick in an idle arena world.
 * <p>
 * Viewers enter the arena in creative mode (with free flight) with control items in their hotbar; their original location, mode, and inventory are restored on exit.
 * Once the arena is used for a new match (or the world is closed), the replay ends automatically and does not interfere with matches.
 */
final class ReplaySession {

    /** Control items: hotbar slot → action */
    private static final Map<Integer, String> CONTROLS = Map.of(
            0, "back", 1, "toggle", 2, "speed", 3, "forward", 4, "stop", 8, "follow");
    private static final double[] SPEEDS = {0.5, 1, 2, 4};
    private static final long MAX_MILLIS = 60L * 60 * 1000;

    private final ReplayService service;
    private final HappyGhastWar plugin;
    private final Replay replay;
    private final Arena arena;
    private final World world;
    private final Map<Integer, Ghost> ghosts = new HashMap<>();
    private final Map<UUID, Viewer> viewers = new LinkedHashMap<>();
    private final long started = System.currentTimeMillis();
    private double tick;
    private int renderedTick = -1;
    private double speed = 1;
    private boolean paused;
    private int follow = -1;

    /** State of a viewer before entering, used to restore on exit */
    private static final class Viewer {
        final Location location;
        final GameMode mode;
        final boolean allowFlight;
        final ItemStack[] contents;
        final ItemStack[] armor;
        final ItemStack offhand;
        String lastBar = "";

        Viewer(Player player) {
            location = player.getLocation().clone();
            mode = player.getGameMode();
            allowFlight = player.getAllowFlight();
            contents = player.getInventory().getContents();
            armor = player.getInventory().getArmorContents();
            offhand = player.getInventory().getItemInOffHand();
        }
    }

    ReplaySession(ReplayService service, Replay replay, Arena arena) {
        this.service = service;
        this.plugin = service.plugin();
        this.replay = replay;
        this.arena = arena;
        this.world = arena.getWorld();
    }

    Replay replay() {
        return replay;
    }

    /** A single viewing session lasts at most 60 minutes, to avoid holding the arena indefinitely if the viewer forgets to exit */
    private boolean expired() {
        return System.currentTimeMillis() - started > MAX_MILLIS;
    }

    /** Whether the arena is still available for replay */
    boolean arenaAvailable() {
        return arena.isWorldOpen() && arena.getWorld() == world && !arena.isRunning() && arena.getPlayers().isEmpty();
    }

    void add(Player player) {
        Viewer viewer = new Viewer(player);
        viewers.put(player.getUniqueId(), viewer);
        player.getInventory().clear();
        player.setGameMode(GameMode.CREATIVE);
        player.setAllowFlight(true);
        player.setFlying(true);
        for (Map.Entry<Integer, String> control : CONTROLS.entrySet()) {
            player.getInventory().setItem(control.getKey(), service.control(control.getValue(), speed, player));
        }
        player.teleport(startingPoint());
        Language language = plugin.getLanguage(player);
        Text.send(player, RuleText.line(language, "replay.started", replay.gameId(), arena.getName()));
        Text.send(player, RuleText.line(language, "replay.controls"));
    }

    private Location startingPoint() {
        for (int index = 0; index < replay.entities().size(); index++) {
            ReplayCodec.Pose pose = replay.pose(0, index);
            if (pose != null) {
                return new Location(world, pose.x(), pose.y() + 4, pose.z());
            }
        }
        return world.getSpawnLocation();
    }

    boolean contains(Player player) {
        return viewers.containsKey(player.getUniqueId());
    }

    /** Viewer leaves (command ends, quits the server, or switches worlds); restores their original state */
    void remove(Player player) {
        Viewer viewer = viewers.remove(player.getUniqueId());
        if (viewer == null) {
            return;
        }
        player.getInventory().setContents(viewer.contents);
        player.getInventory().setArmorContents(viewer.armor);
        player.getInventory().setItemInOffHand(viewer.offhand);
        player.setAllowFlight(viewer.allowFlight);
        player.setGameMode(viewer.mode);
        if (viewer.location.getWorld() != null) {
            player.teleport(viewer.location);
        } else {
            plugin.sendToLobby(player);
        }
    }

    /** Ends the entire replay session: restores all viewers and removes ghosts */
    void close() {
        for (Player player : players()) {
            remove(player);
        }
        ghosts.values().forEach(Ghost::remove);
        ghosts.clear();
    }

    List<Player> players() {
        List<Player> online = new ArrayList<>();
        for (UUID id : viewers.keySet()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                online.add(player);
            }
        }
        return online;
    }

    int viewerCount() {
        return viewers.size();
    }

    /** A viewer clicked a control item */
    void control(Player player, String action) {
        Language language = plugin.getLanguage(player);
        switch (action) {
            case "back" -> seek(-10);
            case "forward" -> seek(10);
            case "toggle" -> {
                paused = !paused;
                if (!paused && tick >= replay.durationTicks()) {
                    tick = 0;
                }
                Text.send(player, RuleText.line(language, paused ? "replay.paused" : "replay.resumed"));
            }
            case "speed" -> {
                int next = 0;
                for (int i = 0; i < SPEEDS.length; i++) {
                    if (SPEEDS[i] == speed) {
                        next = (i + 1) % SPEEDS.length;
                    }
                }
                speed = SPEEDS[next];
                for (Player viewer : players()) {
                    viewer.getInventory().setItem(2, service.control("speed", speed, viewer));
                }
                Text.send(player, RuleText.line(language, "replay.speed-changed", speedText()));
            }
            case "stop" -> service.stop(player);
            case "follow" -> {
                int target = nextPlayerGhost();
                if (target < 0) {
                    Text.send(player, RuleText.line(language, "replay.nothing-to-follow"));
                } else if (target == follow) {
                    follow = -1;
                    Text.send(player, RuleText.line(language, "replay.follow-off"));
                } else {
                    follow = target;
                    Text.send(player, RuleText.line(language, "replay.follow-on",
                            replay.entities().get(target).name()));
                }
            }
            default -> {
                // Unknown action: the item may come from elsewhere, ignore
            }
        }
    }

    private String speedText() {
        return speed == Math.rint(speed) ? String.valueOf((long) speed) : String.valueOf(speed);
    }

    /** Cycles through the player ghosts currently present */
    private int nextPlayerGhost() {
        List<Integer> candidates = new ArrayList<>();
        for (Map.Entry<Integer, Ghost> entry : ghosts.entrySet()) {
            if (entry.getValue().isPlayer() && replay.pose(frame(), entry.getKey()) != null) {
                candidates.add(entry.getKey());
            }
        }
        if (candidates.isEmpty()) {
            return -1;
        }
        int at = candidates.indexOf(follow);
        return candidates.get((at + 1) % candidates.size());
    }

    private void seek(int seconds) {
        tick = Math.max(0, Math.min(replay.durationTicks(), tick + seconds * 20L));
        renderedTick = (int) tick;
        render();
    }

    private int frame() {
        return Math.min(Math.max(0, replay.frameCount() - 1), (int) (tick / replay.sampleIntervalTicks()));
    }

    /** Called every server tick (main thread) */
    void tick() {
        if (!arenaAvailable() || expired()) {
            service.end(this, "replay.ended-arena-busy");
            return;
        }
        if (!paused) {
            tick = Math.min(replay.durationTicks(), tick + speed);
            if (tick >= replay.durationTicks()) {
                paused = true;
                for (Player player : players()) {
                    Text.send(player, RuleText.line(plugin.getLanguage(player), "replay.finished"));
                }
            }
        }
        render();
        if (follow >= 0) {
            Ghost target = ghosts.get(follow);
            if (target == null || !target.visible()) {
                follow = -1;
            } else {
                follow(target);
            }
        }
        for (Player player : players()) {
            Viewer viewer = viewers.get(player.getUniqueId());
            if (viewer == null) {
                continue;
            }
            String bar = bar(player);
            if (!bar.equals(viewer.lastBar)) {
                viewer.lastBar = bar;
                player.sendActionBar(Text.mm(bar));
            }
        }
    }

    /** Places the camera behind the target */
    private void follow(Ghost target) {
        Location at = target.location();
        Location eye = at.clone().add(at.getDirection().multiply(-6)).add(0, 3, 0);
        for (Player player : players()) {
            player.teleport(eye);
            player.lookAt(at.getX(), at.getY(), at.getZ(), io.papermc.paper.entity.LookAnchor.EYES);
        }
    }

    private String bar(Player player) {
        Language language = plugin.getLanguage(player);
        return RuleText.raw(language, "replay.bar", clock((long) tick), clock(replay.durationTicks()), speedText(),
                paused ? RuleText.raw(language, "replay.paused-word") : "");
    }

    static String clock(long ticks) {
        long seconds = Math.max(0, ticks) / 20;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    /** Writes the current tick's state onto the ghosts and triggers the events for this interval */
    void render() {
        if (ghosts.isEmpty()) {
            for (ReplayCodec.Entity entity : replay.entities()) {
                ghosts.put(ghosts.size(), Ghost.spawn(world, world.getSpawnLocation(), entity));
            }
        }
        int frame = frame();
        double interval = replay.sampleIntervalTicks();
        double alpha = interval <= 0 ? 0 : (tick - frame * interval) / interval;
        for (Map.Entry<Integer, Ghost> entry : ghosts.entrySet()) {
            int index = entry.getKey();
            Ghost ghost = entry.getValue();
            ReplayCodec.Pose now = replay.pose(frame, index);
            if (now == null) {
                ghost.hide();
            } else {
                ghost.show();
                ghost.place(now, frame + 1 < replay.frameCount() ? replay.pose(frame + 1, index) : null, alpha);
            }
            ghost.tick();
        }
        // Events: do not replay when going backwards (seeking), to avoid duplicate playback
        int from = renderedTick;
        int to = (int) tick;
        if (to >= from) {
            for (int[] event : replay.eventsBetween(from, to)) {
                if (event[1] == ReplayCodec.SWING) {
                    Ghost ghost = ghosts.get(event[2]);
                    if (ghost != null) {
                        ghost.swing();
                    }
                }
            }
        }
        renderedTick = to;
    }
}
