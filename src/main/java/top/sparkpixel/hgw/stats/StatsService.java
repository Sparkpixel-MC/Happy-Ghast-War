package top.sparkpixel.hgw.stats;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.stats.redis.RedisStatsSink;
import top.sparkpixel.hgw.stats.redis.RespClient;
import org.bukkit.Bukkit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * Statistics write service: single-threaded asynchronous writes, retries on failure, fallback to a compensation file when retries are exhausted, and replay on startup.
 * <p>
 * Flow: {@link #submit(GameResult)} synchronously creates a snapshot and enqueues it → the async thread first writes jsonl (the must-succeed path, equivalent to a write-ahead log)
 * → if JDBC is enabled, also writes to the database; failures are retried with exponential backoff (1s initial by default, 5-minute cap, up to 6 attempts)
 * → if still failing, append to {@code stats/pending-jdbc.jsonl}, replay on next startup, and delete after replay succeeds.
 * <p>
 * Consistency between the match-end marker and statistics: {@code endGame()} calls {@link #submit} before clearing in-memory statistics, so "match ended but no record" cannot occur.
 */
public final class StatsService {

    /** Dry-run report */
    public record DryRunReport(List<String> missingFields, String json, int jsonLines,
                               boolean jdbcConfigured, Integer jdbcRolledBackRows, String error) {
        public boolean passed() {
            return missingFields.isEmpty() && error == null && (!jdbcConfigured || jdbcRolledBackRows != null);
        }
    }

    private final HappyGhastWar plugin;
    private final Logger logger;
    private final Object lock = new Object();
    private ExecutorService executor;
    private JsonlStatsSink jsonl;
    private JdbcStatsSink jdbc;
    /** Cross-server statistics sync (Redis); null when disabled or when the connection failed */
    private RedisStatsSink redis;
    private Path redisPendingFile;
    private final AtomicInteger redisWritten = new AtomicInteger();
    private final AtomicInteger redisFailed = new AtomicInteger();
    private Path pendingFile;
    private int maxAttempts = 6;
    /** Retry count for JSONL writes (short backoff) */
    private static final int JSONL_ATTEMPTS = 3;
    private long baseBackoffMillis = 1000L;
    private long maxBackoffMillis = 300_000L;

    private final AtomicInteger submitted = new AtomicInteger();
    private final AtomicInteger jsonlWritten = new AtomicInteger();
    private final AtomicInteger jdbcWritten = new AtomicInteger();
    private final AtomicInteger jdbcFailed = new AtomicInteger();
    private final AtomicLong lastErrorTs = new AtomicLong();
    private volatile String lastError;

    public StatsService(HappyGhastWar plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    public void enable() {
        Path statsDir = plugin.getDataFolder().toPath().resolve("stats");
        jsonl = new JsonlStatsSink(statsDir);
        pendingFile = statsDir.resolve("pending-jdbc.jsonl");
        maxAttempts = Math.max(1, plugin.getConfig().getInt("stats.jdbc.max-attempts", 6));
        baseBackoffMillis = Math.max(100L, plugin.getConfig().getLong("stats.jdbc.base-backoff-millis", 1000L));
        maxBackoffMillis = Math.max(baseBackoffMillis, plugin.getConfig().getLong("stats.jdbc.max-backoff-millis", 300_000L));
        executor = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "HGW-Stats");
            thread.setDaemon(true);
            return thread;
        });
        try {
            jsonl.open();
        } catch (IOException e) {
            logger.severe("Statistics jsonl folder cannot be used (" + statsDir + "): " + e.getMessage());
        }
        if (plugin.getConfig().getBoolean("stats.jdbc.enabled", false)) {
            try {
                jdbc = new JdbcStatsSink(
                        plugin.getConfig().getString("stats.jdbc.url", ""),
                        plugin.getConfig().getString("stats.jdbc.user", ""),
                        plugin.getConfig().getString("stats.jdbc.password", ""),
                        plugin.getConfig().getString("stats.jdbc.driver", ""),
                        plugin.getConfig().getString("stats.jdbc.table", JdbcStatsSink.DEFAULT_TABLE),
                        plugin.getConfig().getBoolean("stats.jdbc.auto-create-table", true),
                        logger);
                jdbc.open();
                logger.info("Statistics JDBC sink enabled: table " + jdbc.getTable());
            } catch (Exception e) {
                logger.severe("Statistics JDBC sink disabled (" + e.getClass().getSimpleName() + ": " + e.getMessage()
                        + "). Records stay in stats/*.jsonl and will be retried on next start.");
                jdbc = null;
            }
        }
        redisPendingFile = statsDir.resolve("pending-redis.jsonl");
        if (plugin.getConfig().getBoolean("stats.redis.enabled", false)) {
            RespClient client = new RespClient(
                    plugin.getConfig().getString("stats.redis.host", "127.0.0.1"),
                    plugin.getConfig().getInt("stats.redis.port", 6379),
                    plugin.getConfig().getString("stats.redis.password", ""),
                    plugin.getConfig().getInt("stats.redis.database", 0),
                    3000, 5000);
            try {
                redis = new RedisStatsSink(client,
                        plugin.getConfig().getString("stats.redis.key-prefix", "hgw:stats:"),
                        plugin.getConfig().getString("stats.redis.channel", "hgw:stats:results"), logger);
                redis.open();
                logger.info("Statistics Redis sync enabled: " + client.describe());
            } catch (Exception e) {
                // Exception messages come from the network / Redis replies and do not contain the password
                logger.severe("Statistics Redis sync disabled (" + e.getClass().getSimpleName() + ": "
                        + e.getMessage() + "). Results stay in stats/*.jsonl; other servers will not see this"
                        + " server's statistics until Redis is reachable again.");
                redis = null;
            }
        }
        if (jdbc != null || redis != null) {
            executor.execute(this::replayPending);
        }
    }

    /** Plugin disable: give the async thread up to 5 seconds to finish */
    public void shutdown() {
        ExecutorService service;
        synchronized (lock) {
            service = executor;
            executor = null;
        }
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
        if (jdbc != null) {
            jdbc.close();
        }
        if (redis != null) {
            redis.close();
        }
    }

    /** Submit a match record (non-blocking, thread-safe) */
    public void submit(GameResult result) {
        if (result == null) {
            return;
        }
        submitted.incrementAndGet();
        List<String> missing = result.missingFields();
        if (!missing.isEmpty()) {
            logger.warning("Game result " + result.getGameId() + " is missing fields: " + missing);
        }
        ExecutorService service;
        synchronized (lock) {
            service = executor;
        }
        if (service == null) {
            logger.severe("Stats service is not running; result " + result.getGameId() + " dropped before write.");
            return;
        }
        try {
            service.execute(() -> write(result));
        } catch (java.util.concurrent.RejectedExecutionException e) {
            logger.severe("Stats service rejected result " + result.getGameId() + ": " + e.getMessage());
        }
    }

    private void write(GameResult result) {
        writeJsonl(result);
        JdbcStatsSink sink = jdbc;
        if (sink == null) {
            syncRedis(result);
            return;
        }
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                sink.write(result);
                jdbcWritten.incrementAndGet();
                syncRedis(result);
                return;
            } catch (Exception e) {
                recordError("jdbc write failed for " + result.getGameId() + " (attempt " + attempt + "/" + maxAttempts
                        + "): " + e.getClass().getSimpleName() + ": " + e.getMessage());
                if (attempt < maxAttempts) {
                    sleep(backoff(attempt));
                }
            }
        }
        jdbcFailed.incrementAndGet();
        try {
            jsonl.append(pendingFile, result);
            logger.severe("Game result " + result.getGameId() + " could not be written to the database after "
                    + maxAttempts + " attempts; stored in " + pendingFile + " for replay on next start.");
        } catch (IOException e) {
            logger.severe("Game result " + result.getGameId() + " LOST: database write failed and pending file "
                    + pendingFile + " is not writable: " + e.getMessage());
        }
        syncRedis(result);
    }

    /**
     * Cross-server statistics sync. Redis failures do not affect the database: it also retries; if still failing, append to {@code stats/pending-redis.jsonl},
     * replay on next startup. Deduplicated by match ID, so replay will not double-count.
     */
    private void syncRedis(GameResult result) {
        RedisStatsSink sink = redis;
        if (sink == null) {
            return;
        }
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                sink.write(result);
                redisWritten.incrementAndGet();
                return;
            } catch (Exception e) {
                recordError("redis sync failed for " + result.getGameId() + " (attempt " + attempt + "/" + maxAttempts
                        + "): " + e.getClass().getSimpleName() + ": " + e.getMessage());
                if (attempt < maxAttempts) {
                    sleep(backoff(attempt));
                }
            }
        }
        redisFailed.incrementAndGet();
        try {
            jsonl.append(redisPendingFile, result);
            logger.severe("Game result " + result.getGameId() + " could not be synced to Redis after "
                    + maxAttempts + " attempts; stored in " + redisPendingFile + " for replay on next start.");
        } catch (IOException e) {
            logger.severe("Game result " + result.getGameId() + " was NOT synced to Redis and " + redisPendingFile
                    + " is not writable: " + e.getMessage());
        }
    }

    /** JSONL is the always-written fallback store: it also retries; if retries still fail, there is nowhere else to write, so explicitly log it as "lost" */
    private boolean writeJsonl(GameResult result) {
        for (int attempt = 1; attempt <= JSONL_ATTEMPTS; attempt++) {
            try {
                jsonl.write(result);
                jsonlWritten.incrementAndGet();
                return true;
            } catch (IOException e) {
                recordError("jsonl write failed for " + result.getGameId() + " (attempt " + attempt + "/" + JSONL_ATTEMPTS
                        + "): " + e.getMessage());
                if (attempt < JSONL_ATTEMPTS) {
                    sleep(backoff(attempt));
                }
            }
        }
        logger.severe("Game result " + result.getGameId() + " LOST: the JSONL stats file could not be written after "
                + JSONL_ATTEMPTS + " attempts (check disk space / permissions).");
        return false;
    }

    /** Replay records that previously failed to write to the database / sync to Redis on startup */
    private void replayPending() {
        if (jdbc != null) {
            replay(jdbc, pendingFile, "database");
        }
        if (redis != null) {
            replay(redis, redisPendingFile, "Redis");
        }
    }

    private void replay(StatsSink sink, Path file, String target) {
        if (!Files.exists(file)) {
            return;
        }
        List<GameResult> pending;
        try {
            pending = jsonl.readAll(file);
        } catch (IOException e) {
            recordError("cannot read pending stats file " + file + ": " + e.getMessage());
            return;
        }
        int ok = 0;
        for (GameResult result : pending) {
            try {
                sink.write(result);
                ok++;
            } catch (Exception e) {
                recordError("replay failed for " + result.getGameId() + ": " + e.getMessage());
            }
        }
        if (ok == pending.size()) {
            jsonl.delete(file);
            logger.info("Replayed " + ok + " pending game result(s) to " + target + ".");
        } else {
            logger.warning("Replayed " + ok + "/" + pending.size() + " pending game result(s) to " + target
                    + "; the rest stay in " + file + " and will be retried on next start."
                    + " Duplicate database rows are possible for replayed games if a previous attempt partially"
                    + " succeeded; Redis totals are not duplicated because they are deduplicated by game id.");
        }
    }

    /**
     * Dry run: validate fields → write a temporary jsonl and delete it → if JDBC is enabled, write within a transaction and then roll back.
     * Executed synchronously on the calling thread (used only by the self-test command).
     */
    public DryRunReport dryRun(GameResult result) {
        List<String> missing = result.missingFields();
        String json = result.toJson();
        int lines = 0;
        String error = null;
        Integer rows = null;
        try {
            Path temp = Files.createTempFile("hgw-stats-dryrun", ".jsonl");
            jsonl.append(temp, result);
            lines = (int) jsonl.countLines(temp);
            jsonl.delete(temp);
        } catch (IOException e) {
            error = "jsonl dry-run failed: " + e.getMessage();
        }
        JdbcStatsSink sink = jdbc;
        if (sink != null) {
            try {
                rows = sink.dryRun(result);
            } catch (Exception e) {
                error = "jdbc dry-run failed: " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
        }
        DryRunReport report = new DryRunReport(missing, json, lines, sink != null, rows, error);
        if (error != null) {
            recordError(error);
        }
        return report;
    }

    /** Diagnostics: number of JDBC records waiting to be replayed on next startup (0 when the file does not exist; -1 when reading fails) */
    public int pendingJdbcCount() {
        if (pendingFile == null || !Files.exists(pendingFile)) {
            return 0;
        }
        try {
            return (int) jsonl.countLines(pendingFile);
        } catch (IOException e) {
            return -1;
        }
    }

    public int getSubmitted() {
        return submitted.get();
    }

    public int getJsonlWritten() {
        return jsonlWritten.get();
    }

    public int getJdbcWritten() {
        return jdbcWritten.get();
    }

    public int getJdbcFailed() {
        return jdbcFailed.get();
    }

    public boolean isJdbcEnabled() {
        return jdbc != null;
    }

    /** Whether cross-server statistics sync is enabled and connected successfully */
    public boolean isRedisEnabled() {
        return redis != null;
    }

    public int getRedisWritten() {
        return redisWritten.get();
    }

    public int getRedisFailed() {
        return redisFailed.get();
    }

    /** Diagnostics: number of records waiting to be replayed to Redis on next startup */
    public int pendingRedisCount() {
        if (redisPendingFile == null || !Files.exists(redisPendingFile)) {
            return 0;
        }
        try {
            return (int) jsonl.countLines(redisPendingFile);
        } catch (IOException e) {
            return -1;
        }
    }

    /** Look up UUID by player name (the name in cross-server cumulative records); callback receives {@code null} if not found or Redis is disabled */
    public void resolveName(String name, Consumer<UUID> callback) {
        RedisStatsSink sink = redis;
        ExecutorService service;
        synchronized (lock) {
            service = executor;
        }
        if (name == null || name.isBlank() || sink == null || service == null) {
            callback.accept(null);
            return;
        }
        try {
            service.execute(() -> {
                UUID found;
                try {
                    found = sink.uuidByName(name.trim());
                } catch (Exception e) {
                    recordError("redis name lookup failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                    found = null;
                }
                UUID result = found;
                Bukkit.getScheduler().runTask(plugin, () -> callback.accept(result));
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            callback.accept(null);
        }
    }

    /**
     * Read a player's cumulative record across all servers (Redis). The result is delivered to the callback on the main thread;
     * callback receives {@code null} when Redis is disabled, the service is not running, or reading fails.
     */
    public void loadLifetime(UUID player, Consumer<Map<String, String>> callback) {
        RedisStatsSink sink = redis;
        ExecutorService service;
        synchronized (lock) {
            service = executor;
        }
        if (player == null || sink == null || service == null) {
            callback.accept(null);
            return;
        }
        try {
            service.execute(() -> {
                Map<String, String> totals;
                try {
                    totals = sink.totals(player);
                } catch (Exception e) {
                    recordError("redis totals read failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                    totals = null;
                }
                // Hand only pure data back to the main thread; Bukkit objects may only be touched inside the callback
                Map<String, String> result = totals;
                Bukkit.getScheduler().runTask(plugin, () -> callback.accept(result));
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            callback.accept(null);
        }
    }

    /** Most recent write error (for doctor); null means none */
    public String getLastError() {
        long ts = lastErrorTs.get();
        return ts == 0 ? null : lastError;
    }

    private void recordError(String message) {
        lastError = message;
        lastErrorTs.set(System.currentTimeMillis());
        logger.severe("[stats] " + message);
    }

    private long backoff(int attempt) {
        long backoff = baseBackoffMillis << (attempt - 1);
        return Math.min(backoff, maxBackoffMillis);
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
