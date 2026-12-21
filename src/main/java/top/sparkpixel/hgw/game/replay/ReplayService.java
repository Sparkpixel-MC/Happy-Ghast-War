package top.sparkpixel.hgw.game.replay;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.replay.ReplayCodec.Replay;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.Text;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Match replay (rule 14-8 "admins can replay matches").
 * <p>
 * <b>Recording</b>: after each match starts, {@link ReplayRecorder} samples at a fixed interval on the main thread; when the match ends, it is encoded to bytes on the main thread,
 * then handed to a dedicated IO thread to write the file ({@code plugins/HappyGhastWar/replays/<match ID>.hgwreplay}).
 * <b>Viewing</b>: {@code /gw admin replay <match ID>} replays it in the idle arena corresponding to that match; viewers can pause, change speed, seek, and follow players.
 * <p>
 * Threading convention: file reads/writes happen only on the IO thread; the IO thread only handles byte arrays and does not touch any Bukkit objects;
 * after reading completes, the {@link Replay} (immutable pure data) is handed back to the main thread to start playback.
 */
public final class ReplayService implements Listener {

    private static final Pattern SAFE_ID = Pattern.compile("[^A-Za-z0-9._-]");
    private static final String SUFFIX = ".hgwreplay";

    private final HappyGhastWar plugin;
    private final Map<String, ReplayRecorder> recorders = new HashMap<>();
    private final Map<String, ReplaySession> sessions = new HashMap<>();
    private final Map<String, BukkitTask> samplerTasks = new HashMap<>();
    private final Map<String, Long> startedAt = new HashMap<>();
    private volatile List<String> ids = List.of();
    private ExecutorService io;
    private BukkitTask playbackTask;
    private Path folder;
    private boolean enabled;
    private int sampleIntervalTicks = 2;
    private int keepDays = 30;

    public ReplayService(HappyGhastWar plugin) {
        this.plugin = plugin;
    }

    HappyGhastWar plugin() {
        return plugin;
    }

    public void enable() {
        enabled = plugin.getConfig().getBoolean("replay.enabled", true);
        sampleIntervalTicks = Math.max(1, plugin.getConfig().getInt("replay.sample-interval-ticks", 2));
        keepDays = Math.max(1, plugin.getConfig().getInt("replay.keep-days", 30));
        folder = plugin.getDataFolder().toPath().resolve("replays");
        io = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "HGW-Replay");
            thread.setDaemon(true);
            return thread;
        });
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            plugin.getLogger().severe("Replay folder cannot be created (" + folder + "): " + e.getMessage()
                    + "; replays of this session will not be saved.");
            enabled = false;
        }
        playbackTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSessions, 2L, 1L);
        io.execute(() -> {
            purgeOld();
            refreshIds();
        });
    }

    public void shutdown() {
        if (playbackTask != null) {
            playbackTask.cancel();
            playbackTask = null;
        }
        for (ReplaySession session : new ArrayList<>(sessions.values())) {
            session.close();
        }
        sessions.clear();
        for (String world : new ArrayList<>(recorders.keySet())) {
            Arena arena = plugin.arena(world);
            if (arena != null) {
                finish(arena);
            } else {
                recorders.remove(world);
            }
        }
        samplerTasks.values().forEach(BukkitTask::cancel);
        samplerTasks.clear();
        ExecutorService service = io;
        io = null;
        if (service != null) {
            service.shutdown();
            try {
                if (!service.awaitTermination(5, TimeUnit.SECONDS)) {
                    service.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                service.shutdownNow();
            }
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** Saved replay match IDs (newest to oldest); refreshed in the background and may lag slightly behind a just-finished match */
    public List<String> ids() {
        return ids;
    }

    /** Diagnostics: number of arenas currently recording */
    public int recorderCount() {
        return recorders.size();
    }

    /** Diagnostics: number of players currently watching replays */
    public int viewerCount() {
        int count = 0;
        for (ReplaySession session : sessions.values()) {
            count += session.viewerCount();
        }
        return count;
    }

    // ------------------------------------------------------------------
    // Recording
    // ------------------------------------------------------------------

    /** Match start: begin recording */
    public void start(Arena arena) {
        if (!enabled) {
            return;
        }
        String world = arena.getWorldName();
        finish(arena);
        ReplayRecorder recorder = new ReplayRecorder(sampleIntervalTicks);
        for (top.sparkpixel.hgw.game.team.Team team : arena.getTeams()) {
            String teamName = team.getTeams().getDisplayName();
            for (Player player : team.getPlayers()) {
                recorder.player(player, teamName);
            }
            for (top.sparkpixel.hgw.ghast.GameGhast ghast : team.getGhasts()) {
                if (ghast.getHappyGhast() != null) {
                    recorder.ghast(ghast.getHappyGhast(), "ghast", teamName);
                }
            }
        }
        recorders.put(world, recorder);
        startedAt.put(world, System.currentTimeMillis());
        samplerTasks.put(world, arena.getTasks().runTaskTimer(recorder::tick, 1L, 1L));
    }

    /** Finish (normal end, admin reset, server shutdown): stop recording and write to disk asynchronously */
    public void finish(Arena arena) {
        String world = arena.getWorldName();
        ReplayRecorder recorder = recorders.remove(world);
        BukkitTask task = samplerTasks.remove(world);
        if (task != null) {
            arena.getTasks().cancel(task);
        }
        Long start = startedAt.remove(world);
        if (recorder == null || io == null) {
            return;
        }
        // Encoding is a pure data computation (does not touch any Bukkit object); the recorder has been removed from the map and its task cancelled,
        // so it is handed to the single-threaded IO executor to complete before writing to disk, avoiding compressing the replay on the main thread at match end.
        final String gameId = arena.getGameId();
        final String arenaName = arena.getName();
        final String server = plugin.getServerId();
        final long startTs = start == null ? System.currentTimeMillis() : start;
        String name = SAFE_ID.matcher(recorderId(arena)).replaceAll("_") + SUFFIX;
        ExecutorService writer = io;
        writer.execute(() -> {
            final byte[] bytes;
            try {
                bytes = recorder.finish(gameId, arenaName, world, server, startTs);
            } catch (RuntimeException e) {
                plugin.getLogger().severe("Replay " + name + " could not be encoded: " + e.getMessage());
                return;
            }
            if (bytes == null) {
                return;
            }
            try {
                Path target = folder.resolve(name);
                Path temp = Files.createTempFile(folder, "replay-", ".part");
                Files.write(temp, bytes);
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                refreshIds();
            } catch (IOException e) {
                // Do not use anything other than the plugin logger on the async thread; only log the failure reason here
                plugin.getLogger().severe("Replay " + name + " could not be saved: " + e.getMessage());
            }
        });
    }

    private static String recorderId(Arena arena) {
        return arena.getGameId().isBlank() ? arena.getWorldName() + "-" + System.currentTimeMillis() : arena.getGameId();
    }

    private ReplayRecorder recorder(Entity entity) {
        if (entity == null || !enabled) {
            return null;
        }
        return recorders.get(entity.getWorld().getName());
    }

    private ReplayRecorder recorder(Player player) {
        if (player == null || !enabled) {
            return null;
        }
        return recorders.get(player.getWorld().getName());
    }

    @EventHandler
    public void onSwing(PlayerAnimationEvent event) {
        ReplayRecorder recorder = recorder(event.getPlayer());
        if (recorder != null) {
            recorder.swing(event.getPlayer());
        }
    }

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent event) {
        ReplayRecorder recorder = recorder(event.getEntity());
        if (recorder != null) {
            recorder.damage(event.getDamager(), event.getEntity(), event.getFinalDamage());
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        ReplayRecorder recorder = recorder(event.getEntity());
        if (recorder != null) {
            recorder.death(event.getEntity());
        }
    }

    // ------------------------------------------------------------------
    // Viewing
    // ------------------------------------------------------------------

    private void tickSessions() {
        for (ReplaySession session : new ArrayList<>(sessions.values())) {
            session.tick();
        }
    }

    /** Open a replay: the file is read on the IO thread; after validation passes, playback starts on the main thread */
    public void open(Player player, String id) {
        Language language = plugin.getLanguage(player);
        if (!enabled || io == null) {
            Text.send(player, RuleText.line(language, "replay.disabled"));
            return;
        }
        String safe = SAFE_ID.matcher(id == null ? "" : id.trim()).replaceAll("_");
        Path file = folder.resolve(safe + SUFFIX);
        if (!Files.exists(file)) {
            Text.send(player, RuleText.line(language, "replay.not-found", id));
            return;
        }
        Text.send(player, RuleText.line(language, "replay.loading", id));
        io.execute(() -> {
            Replay replay;
            try {
                replay = ReplayCodec.decode(Files.readAllBytes(file));
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().warning("Replay file could not be read: " + e.getMessage());
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) {
                        Text.send(player, RuleText.line(language, "replay.corrupt", id));
                    }
                });
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> begin(player, replay));
        });
    }

    private void begin(Player player, Replay replay) {
        Language language = plugin.getLanguage(player);
        if (!player.isOnline()) {
            return;
        }
        Arena arena = plugin.arena(replay.world());
        if (arena == null || !arena.isEnable() || arena.getWorld() == null || arena.isRunning()
                || !arena.getPlayers().isEmpty() || !arena.isWorldOpen()) {
            Text.send(player, RuleText.line(language, "replay.arena-busy", replay.world()));
            return;
        }
        stop(player);
        ReplaySession session = sessions.get(replay.world());
        if (session != null && !session.arenaAvailable()) {
            session.close();
            sessions.remove(replay.world());
            session = null;
        }
        if (session == null || session.replay() != replay) {
            if (session != null) {
                session.close();
            }
            session = new ReplaySession(this, replay, arena);
            sessions.put(replay.world(), session);
            session.render();
        }
        session.add(player);
    }

    /** List replayable matches */
    public void list(Player player) {
        Language language = plugin.getLanguage(player);
        List<String> known = ids;
        if (known.isEmpty()) {
            Text.send(player, RuleText.line(language, "replay.list-empty"));
            return;
        }
        Text.send(player, RuleText.line(language, "replay.list-header", String.valueOf(known.size())));
        int shown = 0;
        for (String id : known) {
            if (shown++ >= 10) {
                Text.send(player, RuleText.line(language, "replay.list-more", String.valueOf(known.size() - 10)));
                break;
            }
            Text.send(player, RuleText.line(language, "replay.list-line", id));
        }
    }

    /** End replay for a viewer */
    public void stop(Player player) {
        for (Map.Entry<String, ReplaySession> entry : sessions.entrySet()) {
            ReplaySession session = entry.getValue();
            if (session.contains(player)) {
                session.remove(player);
                Text.send(player, RuleText.line(plugin.getLanguage(player), "replay.stopped"));
                if (session.viewerCount() == 0) {
                    session.close();
                    sessions.remove(entry.getKey());
                }
                return;
            }
        }
    }

    /** Force-end the entire replay (arena occupied) */
    void end(ReplaySession session, String reason) {
        for (Player player : session.players()) {
            Text.send(player, RuleText.line(plugin.getLanguage(player), reason));
        }
        session.close();
        sessions.values().removeIf(other -> other == session);
    }

    private ReplaySession sessionOf(Player player) {
        for (ReplaySession session : sessions.values()) {
            if (session.contains(player)) {
                return session;
            }
        }
        return null;
    }

    /** Control items */
    ItemStack control(String action, double speed, Player player) {
        Material material = switch (action) {
            case "back" -> Material.ARROW;
            case "toggle" -> Material.CLOCK;
            case "speed" -> Material.SUGAR;
            case "forward" -> Material.SPECTRAL_ARROW;
            case "stop" -> Material.BARRIER;
            default -> Material.COMPASS;
        };
        String key = "replay.item-" + action;
        ItemStack item = new ItemStack(material);
        String name = action.equals("speed")
                ? RuleText.raw(plugin.getLanguage(player), key, String.valueOf(speed))
                : RuleText.raw(plugin.getLanguage(player), key);
        item.editMeta(meta -> {
            meta.displayName(Text.mm(name));
            meta.getPersistentDataContainer().set(HgwItems.key("menu"), PersistentDataType.STRING, "replay:" + action);
        });
        return item;
    }

    ItemStack control(String action, Player player) {
        return control(action, 1, player);
    }

    // ---- Viewer events

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        ReplaySession session = sessionOf(event.getPlayer());
        if (session == null) {
            return;
        }
        ItemStack item = event.getItem();
        String tag = item == null || !item.hasItemMeta() ? null
                : item.getItemMeta().getPersistentDataContainer().get(HgwItems.key("menu"), PersistentDataType.STRING);
        if (tag != null && tag.startsWith("replay:")) {
            event.setCancelled(true);
            session.control(event.getPlayer(), tag.substring("replay:".length()));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        ReplaySession session = sessionOf(event.getPlayer());
        if (session != null) {
            // Leaving the server: simply take away the control items; no need to teleport or restore game mode
            event.getPlayer().getInventory().clear();
            session.remove(event.getPlayer());
            if (session.viewerCount() == 0) {
                session.close();
                sessions.values().removeIf(other -> other == session);
            }
        }
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        ReplaySession session = sessionOf(event.getPlayer());
        if (session != null) {
            session.remove(event.getPlayer());
            if (session.viewerCount() == 0) {
                session.close();
                sessions.values().removeIf(other -> other == session);
            }
        }
    }

    @EventHandler
    public void onBreak(BlockBreakEvent event) {
        if (sessionOf(event.getPlayer()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent event) {
        if (sessionOf(event.getPlayer()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (sessionOf(event.getPlayer()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (sessionOf(event.getWhoClicked() instanceof Player player ? player : null) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onViewerDamage(EntityDamageEvent event) {
        if (sessionOf(event.getEntity() instanceof Player player ? player : null) != null) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------
    // File maintenance (IO thread)
    // ------------------------------------------------------------------

    private void refreshIds() {
        if (folder == null || !Files.isDirectory(folder)) {
            ids = List.of();
            return;
        }
        try (Stream<Path> files = Files.list(folder)) {
            List<String> found = files
                    .filter(path -> path.getFileName().toString().endsWith(SUFFIX))
                    .sorted(Comparator.comparingLong((Path path) -> lastModified(path)).reversed())
                    .map(path -> {
                        String name = path.getFileName().toString();
                        return name.substring(0, name.length() - SUFFIX.length());
                    })
                    .toList();
            ids = found;
        } catch (IOException e) {
            ids = List.of();
        }
    }

    private static long lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    /** Delete replays past the retention period */
    private void purgeOld() {
        if (folder == null || !Files.isDirectory(folder)) {
            return;
        }
        long cutoff = System.currentTimeMillis() - keepDays * 24L * 60 * 60 * 1000;
        int removed = 0;
        try (Stream<Path> files = Files.list(folder)) {
            for (Path path : files.filter(path -> path.getFileName().toString().endsWith(SUFFIX)).toList()) {
                if (lastModified(path) < cutoff) {
                    try {
                        Files.deleteIfExists(path);
                        removed++;
                    } catch (IOException e) {
                        // Failure to delete one file does not affect other files; retry on next startup
                    }
                }
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not scan the replay folder " + folder + ": " + e.getMessage());
            return;
        }
        if (removed > 0) {
            plugin.getLogger().info("Removed " + removed + " replay file(s) older than " + keepDays + " days.");
        }
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
    }

    /** Diagnostics: whether playback is currently active in an arena */
    public boolean isPlaying(String world) {
        return sessions.containsKey(world);
    }
}
