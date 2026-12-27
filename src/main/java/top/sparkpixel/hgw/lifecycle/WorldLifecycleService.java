package top.sparkpixel.hgw.lifecycle;

import com.infernalsuite.asp.api.AdvancedSlimePaperAPI;
import com.infernalsuite.asp.api.exceptions.WorldAlreadyExistsException;
import com.infernalsuite.asp.api.loaders.SlimeLoader;
import com.infernalsuite.asp.api.world.SlimeWorld;
import com.infernalsuite.asp.api.world.SlimeWorldInstance;
import com.infernalsuite.asp.api.world.properties.SlimePropertyMap;
import com.infernalsuite.asp.loaders.file.FileLoader;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.World;
import org.bukkit.entity.Player;
import top.sparkpixel.hgw.HappyGhastWar;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

/**
 * The single entry point for world lifecycle management (design in {@code docs/02-plan.md} §3).
 * <p>
 * Iron rules:
 * <ul>
 *   <li>Templates are read-only: templates are always read with readOnly=true, so ASP's autosave/shutdown save never writes back;
 *       the only write path is {@link #saveAsTemplate};</li>
 *   <li>Live worlds are never saved: closing = sweep entities + {@code unloadWorld(name, false)};</li>
 *   <li>Async only performs {@code readWorld}; loading, sweeping, teleporting, and callbacks all return to the main thread;</li>
 *   <li>epoch guards against late callbacks: if the world has been closed/reopened by the time the async read finishes, the result is discarded.</li>
 * </ul>
 * Except for {@link SlimeLoader} reads, all methods must be called on the main thread.
 */
public final class WorldLifecycleService {

    public enum Phase { CLOSED, OPENING, OPEN, CLOSING }

    /** The action of reading a SlimeWorld; executed on an async thread, I/O only */
    @FunctionalInterface
    private interface SlimeSource {
        SlimeWorld read() throws Exception;
    }

    private final HappyGhastWar plugin;
    private final File templateFolder;
    private final SlimeLoader templateLoader;
    private final EntityTags tags;
    private final AdvancedSlimePaperAPI api;

    /** The following three maps are read and written only on the main thread */
    private final Map<String, SlimeWorld> openWorlds = new HashMap<>();
    private final Map<String, Phase> phases = new HashMap<>();
    private final Map<String, Long> epochs = new HashMap<>();
    private long epochSource;

    /** Number of stale entities removed by the hygiene sweep on the last world open (by world name), for doctor output */
    private final Map<String, Integer> lastStaleSwept = new HashMap<>();

    /** Time (millis) of the last template file write through this service, for doctor / selftest to determine "whether a template was written at runtime" */
    private volatile long lastTemplateWriteMillis;

    public WorldLifecycleService(HappyGhastWar plugin, File templateFolder, EntityTags tags) {
        this.plugin = plugin;
        this.templateFolder = templateFolder;
        this.tags = tags;
        if (!templateFolder.exists() && !templateFolder.mkdirs() && !templateFolder.isDirectory()) {
            throw new IllegalStateException("Cannot create slime template folder: " + templateFolder);
        }
        this.templateLoader = new FileLoader(templateFolder);
        this.api = AdvancedSlimePaperAPI.instance();
        // Remove leftover runtime copies from an unclean shutdown
        File runtimeDir = new File(plugin.getDataFolder(), "runtime");
        File[] leftovers = runtimeDir.listFiles((dir, name) -> name.endsWith(".slime"));
        if (leftovers != null) {
            for (File leftover : leftovers) {
                try {
                    Files.deleteIfExists(leftover.toPath());
                } catch (IOException e) {
                    plugin.getLogger().warning("Failed to delete leftover runtime copy " + leftover.getName() + ": " + e.getMessage());
                }
            }
        }
    }

    public File getTemplateFolder() {
        return templateFolder;
    }

    public SlimeLoader getTemplateLoader() {
        return templateLoader;
    }

    public EntityTags tags() {
        return tags;
    }

    public Phase phase(String worldName) {
        return phases.getOrDefault(worldName, Phase.CLOSED);
    }

    /** The world if in the OPEN phase; otherwise returns null */
    public World getOpenWorld(String worldName) {
        return phase(worldName) == Phase.OPEN ? Bukkit.getWorld(worldName) : null;
    }

    public SlimeWorld getOpenSlimeWorld(String worldName) {
        return openWorlds.get(worldName);
    }

    public Set<String> openWorldNames() {
        return new LinkedHashSet<>(openWorlds.keySet());
    }

    /** All world names in the template directory */
    public List<String> listTemplates() {
        try {
            return new ArrayList<>(templateLoader.listWorlds());
        } catch (Exception e) {
            plugin.getLogger().severe("Failed to list slime templates in " + templateFolder + ": " + e.getMessage());
            return List.of();
        }
    }

    public boolean templateExists(String worldName) {
        try {
            return templateLoader.worldExists(worldName);
        } catch (Exception e) {
            return false;
        }
    }

    /** Number of stale entities removed by the hygiene sweep on the last open of this world */
    public int lastStaleSwept(String worldName) {
        return lastStaleSwept.getOrDefault(worldName, 0);
    }

    /** Time (millis timestamp) of the last template file write by this service; 0 if none during this run */
    public long getLastTemplateWriteMillis() {
        return lastTemplateWriteMillis;
    }

    /** Open from a fresh runtime copy of the template of the same name */
    public CompletableFuture<World> open(String worldName) {
        return load(worldName, () -> readRuntimeCopy(worldName), worldName);
    }

    /**
     * Open a world named {@code targetName} as an in-memory clone of template {@code templateName} (waiting world).
     * {@code clone(name)} (with a null loader) clones only in memory and does not write to the template directory (per ASP source).
     */
    public CompletableFuture<World> openClone(String templateName, String targetName) {
        return load(targetName, () -> readTemplate(templateName).clone(targetName), templateName);
    }

    /** Runtime copies created for live arena worlds (worldName -> copy file); deleted when the world closes */
    private final Map<String, File> runtimeCopies = new java.util.concurrent.ConcurrentHashMap<>();
    /** Template fingerprint (mtime + size) seen at the previous open, to detect unexpected modifications while running */
    private final Map<String, String> templateFingerprints = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Copy the template file to a disposable runtime file and load the world from that copy.
     * Every match therefore starts from an untouched copy of the template, and all in-game changes (blocks, chests,
     * entities, even if ASP were to save the live world) only ever touch the runtime copy, which is deleted on close.
     */
    private SlimeWorld readRuntimeCopy(String worldName) throws Exception {
        File template = new File(templateFolder, worldName + ".slime");
        if (!template.isFile()) {
            throw new java.io.FileNotFoundException("Slime template not found: " + template.getAbsolutePath());
        }
        String fingerprint = template.length() + ":" + template.lastModified();
        String previousFingerprint = templateFingerprints.put(worldName, fingerprint);
        if (previousFingerprint != null && !previousFingerprint.equals(fingerprint)) {
            plugin.getLogger().severe("[HGW] Template " + template.getName() + " was modified while the plugin was running ("
                    + previousFingerprint + " -> " + fingerprint + "); only an explicit backup/endedit should write templates!");
        }
        File runtimeDir = new File(plugin.getDataFolder(), "runtime");
        if (!runtimeDir.isDirectory() && !runtimeDir.mkdirs()) {
            throw new IOException("Cannot create runtime world folder: " + runtimeDir.getAbsolutePath());
        }
        File copy = new File(runtimeDir, worldName + "_running_" + System.currentTimeMillis()
                + "_" + Long.toHexString(System.nanoTime()) + ".slime");
        Files.copy(template.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
        File previous = runtimeCopies.put(worldName, copy);
        if (previous != null && !previous.equals(copy)) {
            Files.deleteIfExists(previous.toPath());
        }
        plugin.getLogger().info("[HGW] Loading fresh runtime copy " + copy.getName() + " from template "
                + template.getName() + " (size=" + template.length() + ", modified=" + template.lastModified() + ")");
        return api.readWorld(new RuntimeCopyLoader(copy, worldName), worldName, false, new SlimePropertyMap());
    }

    /** Delete the disposable runtime copy of a world (after unload or on load failure) */
    private void cleanupRuntimeCopy(String worldName) {
        File copy = runtimeCopies.remove(worldName);
        if (copy == null) {
            return;
        }
        try {
            boolean deleted = Files.deleteIfExists(copy.toPath());
            plugin.getLogger().info("[HGW] Deleted runtime copy " + copy.getName() + (deleted ? "" : " (already gone)"));
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to delete runtime world copy " + copy.getAbsolutePath() + ": " + e.getMessage());
        }
    }

    /** Slime loader backed by a single disposable copy file; never touches the template directory */
    private static final class RuntimeCopyLoader implements SlimeLoader {
        private final File file;
        private final String worldName;

        RuntimeCopyLoader(File file, String worldName) {
            this.file = file;
            this.worldName = worldName;
        }

        @Override
        public byte[] readWorld(String name) throws com.infernalsuite.asp.api.exceptions.UnknownWorldException, IOException {
            if (!file.isFile()) {
                throw new com.infernalsuite.asp.api.exceptions.UnknownWorldException(name);
            }
            return Files.readAllBytes(file.toPath());
        }

        @Override
        public boolean worldExists(String name) {
            return file.isFile();
        }

        @Override
        public List<String> listWorlds() {
            return file.isFile() ? List.of(worldName) : List.of();
        }

        @Override
        public void saveWorld(String name, byte[] serializedWorld) throws IOException {
            Files.write(file.toPath(), serializedWorld);
        }

        @Override
        public void deleteWorld(String name) throws com.infernalsuite.asp.api.exceptions.UnknownWorldException, IOException {
            if (!Files.deleteIfExists(file.toPath())) {
                throw new com.infernalsuite.asp.api.exceptions.UnknownWorldException(name);
            }
        }
    }

    /**
     * Read a template in <b>read-only</b> mode. readOnly must be true (per ASP dev/1.21.11 source):
     * <ol>
     *   <li>{@code SlimeLevelInstance.save()}—reached by both autosave (saveIncrementally) and shutdown save—
     *       only saves non-read-only worlds; an arena world opened with readOnly=false gets written back to the template file on every autosave,
     *       which is another write path for cross-match residue (besides the plugin calling saveWorld itself);</li>
     *   <li>{@code readWorld(readOnly=false)} immediately writes the upgraded world back to the template file when the template needs a data upgrade.</li>
     * </ol>
     * Read-only only affects "whether it is written back to the loader", not normal world operation. The cost is that data upgrades are redone in memory on every load.
     */
    private SlimeWorld readTemplate(String worldName) throws Exception {
        return api.readWorld(templateLoader, worldName, true, new SlimePropertyMap());
    }

    /**
     * Close a world: caller cleanup → entity sweep → unload (without saving).
     *
     * @param beforeUnload callback before unloading (cancel tasks, remove HUD, send players away), may be null
     * @return whether unloading succeeded
     */
    public boolean close(String worldName, Runnable beforeUnload) {
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            forget(worldName);
            return true;
        }
        phases.put(worldName, Phase.CLOSING);
        try {
            if (beforeUnload != null) {
                beforeUnload.run();
            }
            // Fallback: there should be no players left in the world, otherwise unloading is guaranteed to fail
            for (Player leftover : new ArrayList<>(world.getPlayers())) {
                plugin.getLogger().warning("World " + worldName + " still had player " + leftover.getName()
                        + " at close; sending to lobby.");
                leftover.teleport(plugin.getLobby());
            }
            tags.sweep(world, true);
            boolean unloaded = Bukkit.unloadWorld(worldName, false);
            if (!unloaded) {
                plugin.getLogger().severe("Failed to unload world " + worldName
                        + " (another plugin may hold a reference); world left loaded and marked OPEN.");
                phases.put(worldName, Phase.OPEN);
                return false;
            }
            forget(worldName);
            return true;
        } catch (RuntimeException e) {
            plugin.getLogger().severe("Error while closing world " + worldName + ": " + e.getMessage());
            e.printStackTrace();
            phases.put(worldName, Bukkit.getWorld(worldName) == null ? Phase.CLOSED : Phase.OPEN);
            return Bukkit.getWorld(worldName) == null;
        }
    }

    /**
     * Publish the currently open world as a template (the only template write path, called only by admin commands).
     * The caller must ensure the arena is disabled and has no match running.
     * <p>
     * Runtime worlds are always read-only and {@code api.saveWorld} skips read-only worlds outright, so here we instead use
     * "clone to a temporary name + rename over": {@code clone(name, loader)} immediately writes a serializable copy of the world
     * (including the latest chunks, entities, and block entities) to the loader (per ASP dev/1.21.11 source), then the temporary file is atomically renamed to the official template.
     */
    public void saveAsTemplate(String worldName) throws IOException {
        SlimeWorldInstance instance = api.getLoadedWorld(worldName);
        if (instance == null) {
            throw new IllegalStateException("World " + worldName + " is not open");
        }
        SlimeWorld live = instance.getSerializableCopy();
        String tempName = worldName + "__hgw_publish";
        Path temp = new File(templateFolder, tempName + ".slime").toPath();
        Path target = new File(templateFolder, worldName + ".slime").toPath();
        Files.deleteIfExists(temp);
        try {
            live.clone(tempName, templateLoader);
            if (!Files.isRegularFile(temp)) {
                throw new IOException("ASP did not write " + temp.toAbsolutePath());
            }
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (WorldAlreadyExistsException e) {
            throw new IOException("Temporary template already exists: " + temp.toAbsolutePath(), e);
        } finally {
            Files.deleteIfExists(temp);
        }
        lastTemplateWriteMillis = System.currentTimeMillis();
        plugin.getLogger().info("Published world " + worldName + " as template ("
                + new File(templateFolder, worldName + ".slime").getAbsolutePath() + ")");
    }

    /** Plugin disable: close all worlds opened by this service (without saving) */
    public void closeAll() {
        for (String name : new ArrayList<>(openWorlds.keySet())) {
            close(name, null);
        }
    }

    /** Game rules and basic settings for match worlds. Since vanilla 1.21.11 the rule constants live in {@link GameRules}. */
    public void applyGameRules(World world, boolean pvp) {
        // World#setPVP is deprecated in Paper 1.21.11; the PVP switch is the PVP game rule
        world.setGameRule(GameRules.PVP, pvp);
        world.setGameRule(GameRules.KEEP_INVENTORY, true);
        world.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        world.setGameRule(GameRules.SPAWN_MOBS, false);
        world.setGameRule(GameRules.ADVANCE_TIME, false);
        world.setGameRule(GameRules.ADVANCE_WEATHER, false);
        world.setGameRule(GameRules.SPAWN_PATROLS, false);
        world.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, false);
        world.setGameRule(GameRules.SPAWN_WARDENS, false);
        // The old DO_FIRE_TICK has been removed; radius 0 forbids fire spreading
        world.setGameRule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
    }

    // ------------------------------------------------------------------

    private CompletableFuture<World> load(String targetName, SlimeSource source, String templateName) {
        Objects.requireNonNull(targetName, "worldName");
        CompletableFuture<World> future = new CompletableFuture<>();
        Phase current = phase(targetName);
        if (current == Phase.OPEN) {
            future.complete(Bukkit.getWorld(targetName));
            return future;
        }
        if (current == Phase.OPENING || current == Phase.CLOSING) {
            future.completeExceptionally(new IllegalStateException("World " + targetName + " is " + current));
            return future;
        }

        final long epoch = ++epochSource;
        epochs.put(targetName, epoch);
        phases.put(targetName, Phase.OPENING);

        // A world of the same name is already loaded elsewhere (another plugin / not unloaded last time):
        // never reuse it (it may carry old blocks/chests) — force-unload it and load a fresh template copy instead
        World existing = Bukkit.getWorld(targetName);
        if (existing != null) {
            plugin.getLogger().warning("World " + targetName + " is already loaded outside this plugin; forcing unload before loading a fresh template copy.");
            Bukkit.unloadWorld(existing, false);
            if (Bukkit.getWorld(targetName) != null) {
                fail(targetName, future, "World " + targetName + " is already loaded and could not be unloaded", null);
                return future;
            }
        }

        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                final SlimeWorld world;
                try {
                    world = source.read();
                } catch (Exception e) {
                    Bukkit.getScheduler().runTask(plugin, () -> fail(targetName, future,
                            "Failed to read template " + templateName + ": " + e.getMessage(), e));
                    return;
                }
                Bukkit.getScheduler().runTask(plugin, () -> finish(targetName, epoch, world, future));
            });
        } catch (RuntimeException e) {
            // The scheduler rejects tasks while the plugin is disabling
            fail(targetName, future, "Scheduler rejected world load: " + e.getMessage(), e);
        }
        return future;
    }

    private void finish(String targetName, long epoch, SlimeWorld world, CompletableFuture<World> future) {
        if (!Objects.equals(epochs.get(targetName), epoch)) {
            // The world was closed or reopened during the read: discard the result
            future.completeExceptionally(new CancellationException("Load of world " + targetName + " was superseded"));
            return;
        }
        World bukkit = Bukkit.getWorld(targetName);
        try {
            if (bukkit == null) {
                SlimeWorldInstance instance = api.loadWorld(world, true);
                bukkit = instance.getBukkitWorld();
                if (bukkit == null) {
                    throw new IllegalStateException("loadWorld returned no Bukkit world");
                }
            }
            adopt(targetName, world, bukkit);
            future.complete(bukkit);
        } catch (RuntimeException e) {
            fail(targetName, future, "Failed to load world " + targetName + ": " + e.getMessage(), e);
        }
    }

    private void adopt(String targetName, SlimeWorld world, World bukkit) {
        if (world != null) {
            openWorlds.put(targetName, world);
        } else {
            openWorlds.remove(targetName);
        }
        applyGameRules(bukkit, true);
        EntityTags.SweepResult sweep = tags.sweep(bukkit, true);
        lastStaleSwept.put(targetName, sweep.stale());
        if (sweep.stale() > 0) {
            plugin.getLogger().warning("World " + targetName + " contained " + sweep.stale()
                    + " stale plugin entit" + (sweep.stale() == 1 ? "y" : "ies") + " from a polluted template"
                    + " (removed). Samples: " + sweep.samples()
                    + ". Re-import a clean map to fix block/container residue.");
        }
        phases.put(targetName, Phase.OPEN);
    }

    private void fail(String targetName, CompletableFuture<World> future, String message, Throwable cause) {
        plugin.getLogger().severe(message);
        if (cause != null && !(cause instanceof com.infernalsuite.asp.api.exceptions.UnknownWorldException)) {
            cause.printStackTrace();
        }
        phases.put(targetName, Phase.CLOSED);
        openWorlds.remove(targetName);
        cleanupRuntimeCopy(targetName);
        future.completeExceptionally(cause == null ? new IllegalStateException(message) : cause);
    }

    private void forget(String worldName) {
        openWorlds.remove(worldName);
        phases.put(worldName, Phase.CLOSED);
        // Invalidate loads still reading asynchronously: when the read finishes, finish() sees the epoch mismatch and cancels,
        // preventing the world from being reopened by a late callback after close()/forceReset.
        epochs.remove(worldName);
        cleanupRuntimeCopy(worldName);
    }
}
