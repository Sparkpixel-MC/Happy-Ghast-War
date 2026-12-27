package top.sparkpixel.hgw.diagnostics;

import com.infernalsuite.asp.api.world.SlimeWorld;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.arena.ArenaConfig;
import top.sparkpixel.hgw.hud.HudModel;
import top.sparkpixel.hgw.hud.HudService;
import top.sparkpixel.hgw.hud.NameplatesBridge;
import top.sparkpixel.hgw.lifecycle.EntityTags;
import top.sparkpixel.hgw.lifecycle.WorldLifecycleService;
import top.sparkpixel.hgw.game.economy.RuleConfig;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.rule.Cost;
import top.sparkpixel.hgw.game.rule.CrateLoot;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.game.rule.DropRules;
import top.sparkpixel.hgw.game.rule.ResourceTable;
import top.sparkpixel.hgw.game.rule.ShopCatalog;
import top.sparkpixel.hgw.game.rule.TemplateType;
import top.sparkpixel.hgw.game.rule.UniqueItem;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes;
import top.sparkpixel.hgw.schedule.WaitingRoomAllocator;
import top.sparkpixel.hgw.stats.GameResult;
import top.sparkpixel.hgw.stats.StatsService;
import top.sparkpixel.hgw.util.Language;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.Random;
import java.util.Set;
import java.util.logging.Level;

/**
 * In-plugin self-tests (V2). The five self-test groups correspond to the task specification's commands:
 * <ul>
 *   <li>{@code /hgw selftest world}: open an in-memory clone of a template → verify read-only and game rules → tag entities → sweep → close → confirm nothing hits disk and the source template is unchanged;</li>
 *   <li>{@code /hgw selftest schedule --simulate}: run "fill existing rooms first / open a new room only when full / no overbooking / parties are not split" scenarios with the real allocator;</li>
 *   <li>{@code /hgw selftest stats --dry-run}: construct a sample match record and run the real serialization plus (if configured) JDBC trial write and rollback;</li>
 *   <li>{@code /hgw selftest hud <player>}: drive a player's HUD with fixed snapshots and assert the rendered text.</li>
 *   <li>{@code /hgw selftest rules}: verify static consistency of the rule system—shop prices and items, forge routes, resource table, crate loot, death drops, build rules, unique items, language pack keys, arena configs; read-only, modifies no data.</li>
 * </ul>
 * Output lines are uniformly {@code [HGW-SELFTEST] PASS|FAIL|INFO  <case>  <detail>}, making it easy to compare one by one against the expected assertions in {@code docs/05-verification.md}.
 * Self-tests read only production data; the only writes occur on a temporary cloned world, and any temporary files are cleaned up at the end.
 */
public final class SelfTests {

    /** The result of one self-test group */
    public record Result(String suite, boolean passed, List<String> lines) {}

    private static final String PREFIX = "[HGW-SELFTEST] ";
    /** World name prefix dedicated to self-tests; files starting with it are only produced by this self-test */
    private static final String SELFTEST_WORLD_PREFIX = "hgw_selftest_";

    private final HappyGhastWar plugin;
    /** Plugin start time, used to determine whether template files were modified at runtime */
    private final long startedAt = System.currentTimeMillis();

    public SelfTests(HappyGhastWar plugin) {
        this.plugin = plugin;
    }

    /** Startup self-tests (configured via startup.selftest): run each item and write to the log. Must be called on the main thread. */
    public void runFromStartup(List<String> suites) {
        for (String spec : suites) {
            String[] parts = spec.trim().split("\\s+");
            String name = parts[0].toLowerCase(Locale.ROOT);
            List<String> args = List.of(Arrays.copyOfRange(parts, 1, parts.length));
            try {
                run(name, args, result -> result.lines().forEach(line -> plugin.getLogger().info(line)));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning(PREFIX + "FAIL  unknown-suite  " + spec + " — " + e.getMessage());
            } catch (RuntimeException e) {
                // The scheduler rejects tasks while the plugin is disabling
                plugin.getLogger().warning(PREFIX + "FAIL  " + name + "  " + e);
            }
        }
    }

    /**
     * Run one self-test group.
     *
     * @param suite    world / schedule / stats / hud / rules
     * @param args     arguments for this group (hud needs a player name; the rest may be empty)
     * @param callback callback when finished (main thread)
     */
    public void run(String suite, List<String> args, Consumer<Result> callback) {
        switch (suite) {
            case "world" -> runWorld(callback);
            case "schedule" -> callback.accept(runSchedule(args));
            case "stats" -> callback.accept(runStats(args));
            case "hud" -> callback.accept(runHud(args));
            case "rules" -> callback.accept(runRules());
            default -> throw new IllegalArgumentException(
                    "未知的自检项 '" + suite + "'（可用: world / schedule --simulate / stats --dry-run / hud <玩家>）");
        }
    }

    // ------------------------------------------------------------------
    // world
    // ------------------------------------------------------------------

    private void runWorld(Consumer<Result> callback) {
        Lines lines = new Lines();
        if (!Bukkit.isPrimaryThread()) {
            lines.fail("thread", "world 自检只能在主线程执行");
            callback.accept(new Result("world", false, lines));
            return;
        }
        try {
            WorldLifecycleService lifecycle = plugin.lifecycle();
            EntityTags tags = plugin.getEntityTags();
            lines.check(lifecycle != null, "lifecycle", lifecycle == null
                    ? "世界生命周期服务不可用（需要 AdvancedSlimePaper 服务端）" : "世界生命周期服务可用");
            if (lifecycle == null || tags == null) {
                callback.accept(new Result("world", false, lines));
                return;
            }

            // A. Current state (without changing anything)
            int writable = 0;
            int staleTotal = 0;
            for (String name : lifecycle.openWorldNames()) {
                SlimeWorld slime = lifecycle.getOpenSlimeWorld(name);
                if (slime != null && !slime.isReadOnly()) {
                    writable++;
                }
                World world = Bukkit.getWorld(name);
                if (world != null) {
                    staleTotal += tags.countStale(world);
                }
            }
            lines.check(writable == 0, "open-worlds-readonly", "已打开世界 " + lifecycle.openWorldNames().size()
                    + " 个，其中以可写方式打开的 " + writable + " 个（可写 = 会被自动保存写回模板）");
            lines.check(staleTotal == 0, "no-stale-entities", "已打开世界里残留形态实体 " + staleTotal + " 个（上一局留下的乐魂/炉子/交互/名牌）");

            int idleWithTasks = 0;
            for (Arena arena : HappyGhastWar.getArenas().values()) {
                if (!arena.isRunning() && arena.getTasks() != null && arena.getTasks().activeCount() > 0) {
                    idleWithTasks++;
                }
            }
            lines.check(idleWithTasks == 0, "idle-arenas-clean", "空闲但仍有局内任务在跑的场地 " + idleWithTasks + " 个");

            long lastWrite = lifecycle.getLastTemplateWriteMillis();
            List<String> touched = new ArrayList<>();
            for (String name : lifecycle.listTemplates()) {
                Path file = new File(lifecycle.getTemplateFolder(), name + ".slime").toPath();
                long modified = file.toFile().lastModified();
                if (modified > startedAt && (lastWrite == 0 || modified > lastWrite + 60_000L)) {
                    touched.add(name);
                }
            }
            lines.check(touched.isEmpty(), "template-not-written", touched.isEmpty()
                    ? "本次运行期没有模板文件被修改（模板 " + lifecycle.listTemplates().size() + " 个）"
                    : "这些模板在运行期被修改过，且不是 /hgw admin backup 写的: " + touched
                            + " — 需要用户确认是否为手动导入/迁移");

            // B. Open/close world roundtrip (performed on an in-memory clone of a template)
            List<String> templates = lifecycle.listTemplates();
            if (templates.isEmpty()) {
                lines.fail("roundtrip", "模板目录为空，无法做“打开 → 清扫 → 关闭”回环测试；请先把一张地图导入为 Slime 模板");
                callback.accept(new Result("world", false, lines));
                return;
            }
            String source = templates.getFirst();
            String target = SELFTEST_WORLD_PREFIX + Long.toString(System.nanoTime() % 1_000_000L, 36);
            Path sourceFile = new File(lifecycle.getTemplateFolder(), source + ".slime").toPath();
            Path targetFile = new File(lifecycle.getTemplateFolder(), target + ".slime").toPath();
            long modifiedBefore = sourceFile.toFile().lastModified();
            long sizeBefore = sourceFile.toFile().length();
            Files.deleteIfExists(targetFile); // A same-named file can only be left over from an interrupted previous self-test
            lines.info("roundtrip-world", "使用模板 " + source + " 的内存克隆 " + target + " 做回环测试");
            lifecycle.openClone(source, target).whenComplete((world, error) -> {
                try {
                    roundtrip(lines, source, sourceFile, target, targetFile, world, error, modifiedBefore, sizeBefore,
                            () -> callback.accept(new Result("world", !lines.failed, lines)));
                } catch (Throwable t) {
                    lines.fail("roundtrip-crash", String.valueOf(t));
                    plugin.getLogger().log(Level.SEVERE, "selftest world failed", t);
                    callback.accept(new Result("world", false, lines));
                }
            });
        } catch (Throwable t) {
            lines.fail("world-crash", String.valueOf(t));
            plugin.getLogger().log(Level.SEVERE, "selftest world failed", t);
            callback.accept(new Result("world", false, lines));
        }
    }

    private void roundtrip(Lines lines, String source, Path sourceFile, String target, Path targetFile,
                           World world, Throwable error, long modifiedBefore, long sizeBefore, Runnable done) {
        WorldLifecycleService lifecycle = plugin.lifecycle();
        EntityTags tags = plugin.getEntityTags();
        if (world == null || error != null) {
            lines.fail("open-clone", "以模板 " + source + " 打开内存克隆 " + target + " 失败: "
                    + (error == null ? "没有返回世界" : error));
            cleanup(target, targetFile, lines);
            done.run();
            return;
        }
        try {
            lines.ok("open-clone", "已从模板 " + source + " 打开内存克隆 " + target + "（阶段 " + lifecycle.phase(target) + "）");

            SlimeWorld slime = lifecycle.getOpenSlimeWorld(target);
            boolean readOnly = slime != null && slime.isReadOnly();
            lines.check(readOnly, "clone-readonly", "克隆世界" + (readOnly ? "是只读的（自动保存不会写盘）" : "不是只读的"));
            boolean onDisk = Files.exists(targetFile);
            lines.check(!onDisk, "clone-not-on-disk", onDisk ? "克隆被写进了模板目录！" : "克隆只在内存里，没有落盘");

            // Entity sweep: owned-tagged and transient entities should be removed, untagged normal entities should be kept
            Location loc = new Location(world, 0.5, world.getHighestBlockYAt(0, 0) + 1.0, 0.5);
            ArmorStand tagged = world.spawn(loc, ArmorStand.class);
            ArmorStand plain = world.spawn(loc, ArmorStand.class);
            Item dropped = world.dropItem(loc, new ItemStack(Material.STONE));
            tags.tag(tagged, target);
            EntityTags.SweepResult sweep = tags.sweep(world, false);
            lines.check(!tagged.isValid(), "sweep-owned", "带归属标记的实体" + (tagged.isValid() ? "没有被移除" : "已移除"));
            lines.check(!dropped.isValid(), "sweep-transient", "瞬时实体（掉落物）" + (dropped.isValid() ? "没有被移除" : "已移除"));
            lines.check(plain.isValid(), "sweep-keeps-unowned", "未标记的普通实体"
                    + (plain.isValid() ? "被保留（不会误删地图自带实体）" : "被误删"));
            lines.info("sweep-counts", "清扫计数 owned=" + sweep.owned() + " transient=" + sweep.transientEntities()
                    + " stale=" + sweep.stale());
            plain.remove();

            boolean mobs = Boolean.TRUE.equals(world.getGameRuleValue(GameRules.SPAWN_MOBS));
            boolean keepInventory = Boolean.TRUE.equals(world.getGameRuleValue(GameRules.KEEP_INVENTORY));
            lines.check(!mobs && keepInventory, "gamerules", "spawnMobs=" + mobs + "，keepInventory=" + keepInventory + "（应为 false / true）");

            boolean closed = lifecycle.close(target, null);
            World left = Bukkit.getWorld(target);
            lines.check(closed && left == null && lifecycle.phase(target) == WorldLifecycleService.Phase.CLOSED,
                    "close-unloads", closed && left == null
                            ? "世界已卸载，阶段回到 CLOSED" : "世界没有卸载: closed=" + closed + "，world=" + left);

            // Leave 2 seconds to observe whether there is any delayed disk write, then make the final assertions
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                try {
                    boolean saved = Files.exists(targetFile);
                    lines.check(!saved, "close-does-not-save", saved
                            ? "关闭后模板目录出现了 " + targetFile.getFileName() + "（关闭不应保存）"
                            : "关闭后模板目录没有新增文件（关闭 = 不保存）");
                    long modifiedAfter = sourceFile.toFile().lastModified();
                    long sizeAfter = sourceFile.toFile().length();
                    boolean same = modifiedAfter == modifiedBefore && sizeAfter == sizeBefore;
                    lines.check(same, "template-untouched", "源模板 " + source + " 的大小/修改时间"
                            + (same ? "没有变化" : "发生了变化（" + sizeBefore + "→" + sizeAfter + " 字节）"));
                } finally {
                    cleanup(target, targetFile, lines);
                    done.run();
                }
            }, 40L);
        } catch (Throwable t) {
            lines.fail("roundtrip-crash", String.valueOf(t));
            plugin.getLogger().log(Level.SEVERE, "selftest world failed", t);
            cleanup(target, targetFile, lines);
            done.run();
        }
    }

    /** Cleanup: unload the test world if still loaded; delete temporary files produced by the self-test (only touches files with the hgw_selftest_ prefix) */
    private void cleanup(String target, Path targetFile, Lines lines) {
        try {
            World left = Bukkit.getWorld(target);
            if (left != null && plugin.lifecycle() != null) {
                boolean closed = plugin.lifecycle().close(target, null);
                lines.fail("cleanup", "收尾时测试世界仍在线，再次卸载: " + (closed ? "成功" : "失败"));
            }
            if (Files.exists(targetFile)) {
                Files.delete(targetFile);
                lines.fail("cleanup", "模板目录里出现了测试世界的文件，已删除: " + targetFile.getFileName());
            }
        } catch (Exception e) {
            lines.fail("cleanup", "收尾失败: " + e);
        }
    }

    // ------------------------------------------------------------------
    // schedule
    // ------------------------------------------------------------------

    private Result runSchedule(List<String> args) {
        Lines lines = new Lines();
        lines.info("mode", "--simulate：用真实的 WaitingRoomAllocator 在内存里推演，不打开任何世界、不移动任何玩家");
        try {
            int capacity = Math.max(2, plugin.getConfig().getInt("waiting.capacity", 24));
            int maxRooms = Math.max(1, plugin.getConfig().getInt("waiting.max-rooms", 3));
            List<String> names = new ArrayList<>(plugin.getConfig().getStringList("waiting.rooms"));
            if (names.isEmpty()) {
                String prefix = plugin.getConfig().getString("waiting.room-prefix", "waiting_room_");
                int predefined = Math.max(plugin.getConfig().getInt("waiting.predefined-rooms", 3), maxRooms);
                for (int i = 1; i <= predefined; i++) {
                    names.add(prefix + String.format(Locale.ROOT, "%02d", i));
                }
            }
            if (names.size() < 2) {
                names = new ArrayList<>(List.of("waiting_room_01", "waiting_room_02", "waiting_room_03"));
                lines.info("config", "配置里的房间不足 2 个，改用默认房间名做推演");
            }
            maxRooms = Math.min(maxRooms, names.size());
            lines.info("config", "房间 " + names + "，每间容量 " + capacity + "，最多同时开启 " + maxRooms + " 间");

            WaitingRoomAllocator alloc = new WaitingRoomAllocator(names, capacity, maxRooms);
            String r1 = names.get(0);
            String r2 = names.get(1);

            // A. Fill rooms that already have players first
            WaitingRoomAllocator.Allocation first = alloc.allocate();
            boolean fillFirst = first.created() && r1.equals(first.room().name());
            for (int i = 1; i < capacity && fillFirst; i++) {
                WaitingRoomAllocator.Allocation a = alloc.allocate();
                fillFirst = !a.created() && r1.equals(a.room().name());
            }
            lines.check(fillFirst, "fill-first", "前 " + capacity + " 名玩家全部进入 " + r1
                    + (fillFirst ? "，期间没有新开房间" : "（实际：首room=" + (first.room() == null ? "FULL" : first.room().name()) + "）"));
            lines.check(alloc.usedRooms() == 1 && alloc.totalAssigned() == capacity, "single-room", "已开启房间 "
                    + alloc.usedRooms() + " 间，已分配 " + alloc.totalAssigned() + "/" + capacity);

            // B. Open a new room only when all are full
            WaitingRoomAllocator.Allocation next = alloc.allocate();
            boolean opened = !next.isFull() && next.created() && r2.equals(next.room().name());
            lines.check(opened, "open-new-when-full", "第 " + (capacity + 1) + " 名玩家"
                    + (opened ? "触发了新开 " + r2 : "没有新开房间: " + describe(next)));
            for (int i = 1; i < capacity; i++) {
                WaitingRoomAllocator.Allocation a = alloc.allocate();
                if (!r2.equals(a.room().name())) {
                    opened = false;
                }
            }

            // C. No overbooking
            for (int i = 0; i < capacity; i++) {
                alloc.allocate();
            }
            int violations = 0;
            for (WaitingRoomAllocator.Room room : alloc.rooms()) {
                if (room.assigned() > room.capacity()) {
                    violations++;
                }
            }
            boolean noOverbooking = violations == 0 && alloc.totalAssigned() == capacity * maxRooms && alloc.usedRooms() == maxRooms;
            lines.check(noOverbooking, "no-over-booking", "共分配 " + alloc.totalAssigned() + " 人，开启 "
                    + alloc.usedRooms() + " 间，超容量房间 " + violations + " 间");

            // D. Return FULL once the limit is reached
            WaitingRoomAllocator.Allocation single = alloc.allocate();
            WaitingRoomAllocator.Allocation party = alloc.allocate(2);
            lines.check(single.isFull() && party.isFull() && alloc.totalAssigned() == capacity * maxRooms,
                    "full-when-maxed", "全部房间已满时单人/派对都得到 FULL，已分配人数不变");

            // E. After someone leaves, prefer returning to existing rooms
            alloc.release(r1, 3);
            int usedBefore = alloc.usedRooms();
            WaitingRoomAllocator.Allocation reuse = alloc.allocate();
            boolean reused = !reuse.isFull() && !reuse.created() && r1.equals(reuse.room().name());
            lines.check(reused && alloc.usedRooms() == usedBefore, "reuse-existing", "从 " + r1 + " 离开 3 人后，新玩家"
                    + (reused ? "进入了 " + r1 + "，没有新开房间" : "分配结果: " + describe(reuse)));

            // F. Parties are not split
            String last = names.get(names.size() - 1);
            alloc.release(last, 20); // last has 4 people left (free slots = capacity - 4), r1 has 2 free slots
            WaitingRoomAllocator.Allocation group = alloc.allocate(5);
            boolean atomic = !group.isFull() && !group.created() && last.equals(group.room().name());
            lines.check(atomic, "party-atomic", "5 人派对整体进入唯一放得下的 " + last + (atomic ? "" : "，实际: " + describe(group)));
            int beforeParty = alloc.totalAssigned();
            WaitingRoomAllocator.Allocation tooBig = alloc.allocate(capacity);
            boolean rejected = tooBig.isFull() && alloc.totalAssigned() == beforeParty;
            lines.check(rejected, "party-no-split", "没有任何房间放得下 " + capacity + " 人派对时返回 FULL，且没有预留任何名额");
            WaitingRoomAllocator.Allocation overCapacity = alloc.allocate(capacity + 1);
            lines.check(overCapacity.isFull(), "party-over-capacity", "超过单间容量的派对得到 FULL");
            WaitingRoomAllocator.Allocation follow = alloc.allocateIn(r2, 2);
            lines.check(follow.isFull(), "allocate-in-strict", "指定进入已满的 " + r2 + " 时返回 FULL，不回退到别的房间");
            for (WaitingRoomAllocator.Room room : alloc.rooms()) {
                lines.info("room", room.name() + ": assigned=" + room.assigned() + "/" + room.capacity()
                        + " state=" + room.state());
            }
        } catch (Throwable t) {
            lines.fail("schedule-crash", String.valueOf(t));
            plugin.getLogger().log(Level.SEVERE, "selftest schedule failed", t);
        }
        return new Result("schedule", !lines.failed, lines);
    }

    private static String describe(WaitingRoomAllocator.Allocation allocation) {
        return allocation.isFull() || allocation.room() == null
                ? "FULL" : allocation.room().name() + (allocation.created() ? "(new)" : "");
    }

    // ------------------------------------------------------------------
    // stats
    // ------------------------------------------------------------------

    private Result runStats(List<String> args) {
        Lines lines = new Lines();
        lines.info("mode", "--dry-run：用样例记录走一遍真实的序列化与试写流程，不写入正式数据文件");
        StatsService stats = plugin.stats();
        lines.check(stats != null, "stats-service", stats == null ? "统计服务未初始化" : "统计服务可用");
        if (stats == null) {
            return new Result("stats", false, lines);
        }
        try {
            long end = System.currentTimeMillis();
            long start = end - 754_000L; // 12 minutes 34 seconds
            List<GameResult.PlayerLine> players = List.of(
                    new GameResult.PlayerLine(selftestId("a"), "selftest-a", "RED", 3, 1, 125.5, 12, 2, 1, 0, 754,
                            GameResult.Outcome.WIN),
                    new GameResult.PlayerLine(selftestId("b"), "selftest-b", "RED", 0, 4, 20.0, 3, 0, 0, 2, 300,
                            GameResult.Outcome.WIN),
                    new GameResult.PlayerLine(selftestId("c"), "selftest-c", "BLUE", 2, 2, 80.0, 7, 1, 0, 0, 754,
                            GameResult.Outcome.LOSE));
            GameResult sample = new GameResult("selftest-" + start, plugin.getServerId(), "selftest-map", start, end,
                    "RED", GameResult.Outcome.WIN, "selftest", players);

            int submittedBefore = stats.getSubmitted();
            int jsonlBefore = stats.getJsonlWritten();
            StatsService.DryRunReport report = stats.dryRun(sample);

            lines.check(report.missingFields().isEmpty(), "fields-complete", report.missingFields().isEmpty()
                    ? "样例记录字段齐全：对局ID、服务器、地图、起止时间、胜者队伍、结束原因，以及每名玩家的 UUID/名字/队伍/击杀/死亡/乐魂伤害/资源/升级/空投/乘坐/时长/结果"
                    : "缺少字段: " + report.missingFields());
            lines.check(report.error() == null, "no-error", report.error() == null
                    ? "试写过程没有报错" : "试写报错: " + report.error());
            lines.check(report.jsonLines() == players.size(), "jsonl-dry-run", "JSONL 写入临时文件并删除，共 "
                    + report.jsonLines() + " 行（期望 " + players.size() + "）");
            if (report.jdbcConfigured()) {
                lines.check(report.jdbcRolledBackRows() != null, "jdbc-dry-run", "JDBC 试写后回滚，涉及 "
                        + report.jdbcRolledBackRows() + " 行（正式表不会留下数据）");
            } else {
                lines.info("jdbc-dry-run", "未启用 JDBC（stats.jdbc.enabled=false），本次只验证 JSONL");
            }
            lines.info("redis-sync", stats.isRedisEnabled()
                    ? "跨服统计同步已启用（已同步 " + stats.getRedisWritten() + " 局）"
                    : "未启用跨服统计同步（stats.redis.enabled=false）");

            // Negative case: a record with missing fields must be detected
            GameResult bad = new GameResult("", "", "", 0, 0, null, null, null, List.of());
            lines.check(!bad.missingFields().isEmpty(), "detect-missing", "缺字段的记录被识别，缺失项: " + bad.missingFields());

            // Serialization roundtrip
            GameResult back = GameResult.fromJson(report.json());
            boolean roundtrip = back != null && sample.getGameId().equals(back.getGameId())
                    && back.getPlayers().size() == sample.getPlayers().size()
                    && back.getDurationSeconds() == sample.getDurationSeconds();
            lines.check(roundtrip, "json-roundtrip", "JSON 反序列化后对局ID/人数/时长与原记录一致（时长 "
                    + sample.getDurationSeconds() + " 秒）");

            boolean untouched = stats.getSubmitted() == submittedBefore && stats.getJsonlWritten() == jsonlBefore;
            lines.check(untouched, "no-real-write", "正式计数器前后一致（submitted=" + stats.getSubmitted()
                    + "，jsonlWritten=" + stats.getJsonlWritten() + "），干跑不产生正式记录");
            lines.info("sample", "样例 JSON: " + abbreviate(report.json(), 420));
        } catch (Throwable t) {
            lines.fail("stats-crash", String.valueOf(t));
            plugin.getLogger().log(Level.SEVERE, "selftest stats failed", t);
        }
        return new Result("stats", !lines.failed, lines);
    }

    private static UUID selftestId(String suffix) {
        return UUID.nameUUIDFromBytes(("hgw-selftest-" + suffix).getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------
    // hud
    // ------------------------------------------------------------------

    private Result runHud(List<String> args) {
        Lines lines = new Lines();
        HudService hud = plugin.hud();
        if (hud == null) {
            lines.fail("hud-service", "HUD 服务未初始化");
            return new Result("hud", false, lines);
        }
        if (args.isEmpty()) {
            lines.fail("usage", "用法: /hgw selftest hud <玩家名>（HUD 是按玩家渲染的，需要一名在线玩家；启动自检里不要配置 hud）");
            return new Result("hud", false, lines);
        }
        Player player = Bukkit.getPlayerExact(args.get(0));
        if (player == null) {
            lines.fail("player-offline", "玩家 " + args.get(0) + " 不在线");
            return new Result("hud", false, lines);
        }
        if (!Bukkit.isPrimaryThread()) {
            lines.fail("thread", "hud 自检只能在主线程执行");
            return new Result("hud", false, lines);
        }
        UUID id = player.getUniqueId();
        Arena arena = plugin.getJoinService().arenaOf(player);
        boolean wasShowing = hud.isShowing(id);
        HudModel previous = hud.modelOf(id);
        try {
            lines.check(hud.isEnabled(), "hud-enabled", hud.isEnabled()
                    ? "HUD 已启用，后端 " + hud.getBackend() : "hud.enabled=false，HUD 被关闭");
            if (!hud.isEnabled()) {
                return new Result("hud", false, lines);
            }
            String teamColor = "<red>";
            String teamDisplay = "红";

            // 1) Global timer 06:17
            HudModel timer = model(player, "PLAYING", 377, -1, 0, 0, teamColor, teamDisplay, 1, 1, 2, null, false, 0);
            hud.renderForTest(player, timer);
            String timerLine = strip(hud.renderLine("timer", timer));
            String timerBoss = strip(hud.bossTitle(timer));
            lines.check(timerLine.contains("06:17") && timerBoss.contains("06:17"), "hud-timer",
                    "计时行=\"" + timerLine + "\"，玩家当前 BossBar=\"" + hud.bossTitleOf(id) + "\"（期望含 06:17）");

            // 2) Border rise countdown 0:21
            HudModel border = model(player, "PLAYING", 377, 21, 600, 720, teamColor, teamDisplay, 1, 1, 2, null, false, 0);
            hud.renderForTest(player, border);
            String borderLine = strip(hud.renderLine("border", border));
            String borderBoss = strip(hud.bossTitle(border));
            lines.check(borderLine.contains("0:21") && borderBoss.contains("0:21"), "hud-border",
                    "边界行=\"" + borderLine + "\"，BossBar 优先显示边界倒计时=\"" + hud.bossTitleOf(id) + "\"（期望含 0:21）");
            lines.check(hud.modelOf(id) != null && hud.modelOf(id).nextShrinkSeconds() == 21
                            && hud.modelOf(id).elapsedSeconds() == 377,
                    "hud-model-cached", "玩家当前快照已更新（nextShrinkSeconds="
                            + (hud.modelOf(id) == null ? "?" : hud.modelOf(id).nextShrinkSeconds())
                            + "，elapsedSeconds=" + (hud.modelOf(id) == null ? "?" : hud.modelOf(id).elapsedSeconds()) + "）");

            // 3) Team and survival status
            String teamLine = strip(hud.renderLine("team", timer));
            lines.check(teamLine.contains(teamDisplay) && teamLine.contains("1"), "hud-team",
                    "队伍行=\"" + teamLine + "\"（期望含队伍名 " + teamDisplay + " 与存活乐魂数 1）");

            // 4) Victory text: …Ghast survives and wins 6:17
            HudModel result = model(player, "ENDING", 377, -1, 0, 0, teamColor, teamDisplay, 1, 1, 1, "红", true, 377);
            hud.renderForTest(player, result);
            String resultLine = strip(hud.renderLine("result", result));
            String resultBoss = strip(hud.bossTitle(result));
            lines.check(resultLine.contains("存活获胜") && resultLine.contains("6:17"), "hud-result-line",
                    "结算行=\"" + resultLine + "\"（期望含“存活获胜”与 6:17）");
            lines.check(resultBoss.contains("存活获胜"), "hud-result-priority",
                    "结算期间 BossBar 显示=\"" + hud.bossTitleOf(id) + "\"（结算文案优先于计时与边界倒计时）");
            lines.check(hud.modelOf(id) != null && hud.modelOf(id).ended(), "hud-result-cached", "快照已标记为结算状态");

            NameplatesBridge bridge = hud.nameplates();
            if (bridge == null) {
                lines.info("hud-nameplates", "未挂接 Custom Nameplates，以上为内置 HUD 的渲染结果");
            } else {
                lines.info("hud-nameplates", "Custom Nameplates 占位符已注册: "
                        + bridge.isPlaceholderRegistered(NameplatesBridge.TIMER) + "/"
                        + bridge.isPlaceholderRegistered(NameplatesBridge.BORDER) + "/"
                        + bridge.isPlaceholderRegistered(NameplatesBridge.TEAM) + "/"
                        + bridge.isPlaceholderRegistered(NameplatesBridge.RESULT)
                        + "（姓名板上的实际显示效果需要玩家肉眼确认 — 需要用户确认）");
            }
            lines.info("hud-visible", "玩家 " + player.getName() + " 的屏幕上刚刚依次闪过：计时 / 边界倒计时 / 结算 三种文案");
        } catch (Throwable t) {
            lines.fail("hud-crash", String.valueOf(t));
            plugin.getLogger().log(Level.SEVERE, "selftest hud failed", t);
        } finally {
            // Restore: players originally in a match return to the real snapshot, otherwise remove the test view
            if (wasShowing && previous != null) {
                hud.update(player, previous);
            } else {
                hud.hide(id);
            }
            if (arena != null) {
                arena.refreshHud();
            }
        }
        return new Result("hud", !lines.failed, lines);
    }

    private static HudModel model(Player player, String phase, long elapsed, long nextShrink, long shrinkRemaining,
                                  long shrinkTotal, String teamColor, String teamDisplay, int ghastAlive, int ghastTotal,
                                  int teamPlayers, String winnerDisplay, boolean ended, long endSeconds) {
        return new HudModel("selftest", phase, "RED", teamColor, teamDisplay, ghastAlive, ghastTotal, teamPlayers,
                elapsed, nextShrink, shrinkRemaining, shrinkTotal, ended ? "RED" : null, ended ? teamColor : null,
                winnerDisplay, ended, endSeconds);
    }

    /** Strip MiniMessage tags so plain text can be asserted in the log */
    private static String strip(String miniMessage) {
        return miniMessage == null ? "" : miniMessage.replaceAll("<[^<>]*>", "");
    }

    private static String abbreviate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…(共 " + text.length() + " 字符)";
    }

    // ------------------------------------------------------------------
    // rules
    // ------------------------------------------------------------------

    private static final int RULE_ROLLS = 200;

    /** Rule system self-test: shop / forge / resource table / crates / drops / building / unique items / language packs / arena configs (read-only) */
    private Result runRules() {
        Lines lines = new Lines();
        RuleConfig rules = plugin.ruleConfig();
        lines.check(rules != null, "rules-config", rules == null ? "规则配置未加载（config.yml 的 economy / shop / ... 段）" : "规则配置已加载");
        if (rules == null) {
            return new Result("rules", false, lines);
        }
        checkShop(rules, lines);
        checkForge(rules, lines);
        checkResources(rules, lines);
        checkCrates(rules, lines);
        checkDrops(rules, lines);
        checkBuild(rules, lines);
        checkUniques(rules, lines);
        checkLanguages(lines);
        checkArenaConfigs(lines);
        return new Result("rules", !lines.isFailed(), lines);
    }

    private static boolean materialExists(String name) {
        Material material = Material.matchMaterial(name == null ? "" : name);
        return material != null && !material.isAir();
    }

    private static boolean priceValid(Cost price) {
        if (price == null || price.isEmpty()) {
            return false;
        }
        for (Map.Entry<Currency, Integer> entry : price.entries()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0
                    || !materialExists(entry.getKey().material())) {
                return false;
            }
        }
        return true;
    }

    private static void checkShop(RuleConfig rules, Lines lines) {
        ShopCatalog shop = rules.shop();
        if (shop == null) {
            lines.fail("shop-catalog", "商品表未生成（检查 config.yml 的 shop.prices 是否有无法解析的价格）");
            return;
        }
        Set<String> ids = new HashSet<>();
        int duplicates = 0;
        int badPrice = 0;
        int badPayload = 0;
        for (ShopCatalog.ShopItem item : shop.items()) {
            if (!ids.add(item.id())) {
                duplicates++;
            }
            if (!priceValid(item.price())) {
                badPrice++;
            }
            boolean payloadOk = switch (item.category()) {
                case EQUIPMENT, MATERIAL, UNIQUE -> materialExists(item.payload());
                case TEMPLATE -> item.payload().startsWith(ShopCatalog.TEMPLATE_ITEM_PREFIX)
                        || TemplateType.byId(item.payload()) != null;
                default -> true;
            };
            if (!payloadOk) {
                badPayload++;
            }
        }
        lines.check(duplicates == 0, "shop-ids", duplicates == 0 ? ids.size() + " 个商品，id 无重复" : "重复商品 id: " + duplicates);
        lines.check(badPrice == 0, "shop-prices", badPrice == 0 ? "全部价格可解析且为正数" : "价格非法的商品: " + badPrice);
        lines.check(badPayload == 0, "shop-payload", badPayload == 0 ? "全部商品的物品材料存在" : "材料无法识别的商品: " + badPayload);

        int missingTemplates = 0;
        for (TemplateType type : TemplateType.values()) {
            if (type == TemplateType.CROSSBOW && !rules.isCrossbowTemplate()) {
                continue;
            }
            if (type.isRuleTemplate() && shop.templateItem(type).isEmpty()) {
                missingTemplates++;
            }
        }
        lines.check(missingTemplates == 0, "shop-templates", missingTemplates == 0
                ? "规则模板均可购买" + (rules.isCrossbowTemplate() ? "（含弩术模板）" : "（弩术模板未启用）")
                : "缺少可购买模板: " + missingTemplates);
        lines.info("shop-unique-items", rules.isUniqueItemsEnabled() ? "独特道具商店已启用" : "独特道具商店已关闭");
    }

    private static void checkForge(RuleConfig rules, Lines lines) {
        UpgradeRoutes.Options options = rules.forgeOptions();
        int broken = 0;
        int checked = 0;
        for (UpgradeRoutes.Route route : UpgradeRoutes.Route.values()) {
            int tier = 1;
            int max = UpgradeRoutes.maxTier(route, options);
            for (int step = 0; step < max - 1 && tier < max; step++) {
                UpgradeRoutes.Step next = UpgradeRoutes.next(route, tier, options);
                checked++;
                boolean ok = next != null && next.to() == tier + 1 && next.from() == tier
                        && !next.materials().isEmpty() && next.enchants() != null && !next.enchants().isEmpty();
                if (ok) {
                    for (UpgradeRoutes.Enchant enchant : next.enchants()) {
                        if (enchant.level() <= 0 || HgwItems.enchantment(enchant.id()) == null) {
                            ok = false;
                        }
                    }
                    if (!next.optionalMaterial().isEmpty() && !priceValid(next.optionalMaterial())) {
                        ok = false;
                    }
                }
                if (!ok) {
                    broken++;
                    break;
                }
                tier = next.to();
            }
            if (tier != max) {
                broken++;
            }
        }
        lines.check(broken == 0, "forge-routes", broken == 0
                ? checked + " 个升级阶段连续可达，附魔与材料均可解析（下界合金=" + rules.isNetherite() + "）"
                : "不连续或无法解析的升级路线: " + broken);
    }

    private static void checkResources(RuleConfig rules, Lines lines) {
        List<String> blocks = rules.resources().blocks();
        int bad = 0;
        for (String block : blocks) {
            ResourceTable.Resource resource = rules.resources().ofBlock(block);
            if (!materialExists(block) || !materialExists(resource.drop()) || resource.amount() <= 0
                    || resource.respawnSeconds() <= 0 || resource.currency() == null) {
                bad++;
            }
        }
        boolean core = blocks.contains("EMERALD_ORE") && blocks.contains("DIAMOND_ORE")
                && blocks.contains(rules.resources().ofBlock("ANCIENT_DEBRIS") == null ? "" : "ANCIENT_DEBRIS");
        lines.check(!blocks.isEmpty() && bad == 0, "resource-table", bad == 0
                ? blocks.size() + " 种资源方块，掉落物 / 重生时间 / 币种有效" : "非法资源条目: " + bad);
        lines.check(core, "resource-core", core ? "绿宝石 / 钻石 / 重质核心矿位齐全" : "资源表缺少核心矿位（可用 resources.overrides 移除属正常，请确认是否有意）");
    }

    private static void checkCrates(RuleConfig rules, Lines lines) {
        CrateLoot.Settings settings = rules.crateSettings();
        Random random = new Random(20261220L);
        int rolls = 0;
        int bad = 0;
        for (CrateLoot.CrateTier tier : CrateLoot.CrateTier.values()) {
            for (int i = 0; i < RULE_ROLLS; i++) {
                List<CrateLoot.Loot> loot = CrateLoot.roll(tier, random, settings);
                if (loot.isEmpty()) {
                    bad++;
                }
                for (CrateLoot.Loot item : loot) {
                    rolls++;
                    boolean ok = item.amount() > 0;
                    if (item.kind() == CrateLoot.LootKind.CURRENCY) {
                        ok &= Currency.byCode(item.id()) != null && materialExists(Currency.byCode(item.id()).material());
                    } else if (item.kind() == CrateLoot.LootKind.TEMPLATE) {
                        ok &= TemplateType.byId(item.id()) != null && materialExists(TemplateType.byId(item.id()).material());
                    } else if (item.kind() == CrateLoot.LootKind.UNIQUE) {
                        ok &= UniqueItem.byId(item.id()) != null;
                    } else if (item.kind() == CrateLoot.LootKind.ITEM) {
                        ok &= materialExists(item.id());
                    }
                    if (!ok) {
                        bad++;
                    }
                }
            }
        }
        String tier = rules.crateDefaultTier();
        lines.check(bad == 0, "crate-loot", bad == 0 ? "三档物资箱各 " + RULE_ROLLS + " 次抽取共 " + rolls + " 件掉落，全部有效" : "非法掉落 / 空掉落: " + bad);
        lines.check(CrateLoot.CrateTier.byId(tier) != null, "crate-default-tier", CrateLoot.CrateTier.byId(tier) != null
                ? "默认档位 = " + tier : "crate.default-tier 无法识别: " + tier);
        lines.check(rules.crateRefreshSeconds() >= 0, "crate-refresh", "刷新间隔 = " + rules.crateRefreshSeconds() + " 秒（0 = 不刷新）");
    }

    private static void checkDrops(RuleConfig rules, Lines lines) {
        DropRules.Settings settings = rules.dropSettings();
        boolean rates = settings.resourceRate() >= 0 && settings.resourceRate() <= 1
                && settings.shardRate() >= 0 && settings.shardRate() <= 1 && settings.normalEquipmentCount() >= 0;
        lines.check(rates, "drop-settings", rates
                ? "资源 " + settings.resourceRate() + " / 碎片 " + settings.shardRate() + " / 普通装备 " + settings.normalEquipmentCount() + " 件"
                : "economy.death-drops 的比例必须在 0~1 之间");
        List<DropRules.Stack> inventory = new ArrayList<>();
        inventory.add(new DropRules.Stack("EMERALD", 10, Set.of(), Currency.EMERALD, false));
        inventory.add(new DropRules.Stack("AMETHYST_SHARD", 3, Set.of(), Currency.TEMPLATE_SHARD, true));
        inventory.add(new DropRules.Stack("IRON_SWORD", 1, DropRules.tags(false, false, true), null, false));
        inventory.add(new DropRules.Stack("IRON_SWORD", 1, DropRules.tags(true, false, false), null, false));
        inventory.add(new DropRules.Stack("MACE", 1, DropRules.tags(false, true, false), null, false));
        inventory.add(new DropRules.Stack("COBBLESTONE", 64, Set.of(), null, false));
        Random random = new Random(20261220L);
        boolean conserved = true;
        boolean boundKept = true;
        boolean uniqueDropped = false;
        for (int i = 0; i < RULE_ROLLS; i++) {
            DropRules.Outcome outcome = DropRules.resolve(inventory, random, settings);
            conserved &= outcome.kept().size() + outcome.dropped().size() == inventory.size();
            boundKept &= outcome.kept().stream().anyMatch(s -> s.tags().contains(DropRules.Tag.BOUND));
            uniqueDropped &= outcome.dropped().stream().anyMatch(s -> s.tags().contains(DropRules.Tag.UNIQUE));
        }
        lines.check(conserved, "drop-conservation", conserved ? "每一格物品要么保留要么掉落，不丢失也不复制" : "掉落结算丢失或复制了物品");
        lines.check(boundKept && uniqueDropped, "drop-bound-kept", boundKept && uniqueDropped
                ? "规则 13.1：绑定装备始终保留，独特道具始终掉落" : "绑定装备被掉落或独特道具未掉落");
    }

    private static void checkBuild(RuleConfig rules, Lines lines) {
        Set<Material> banned = rules.bannedBlocks();
        Set<Material> whitelist = rules.destructibleWhitelist();
        boolean ok = !banned.contains(Material.AIR) && !whitelist.contains(Material.AIR);
        for (Material material : whitelist) {
            ok &= material.isBlock();
        }
        lines.check(ok, "build-rules", ok ? banned.size() + " 种禁放方块 / " + whitelist.size() + " 种可破坏方块，均有效"
                : "build.banned-blocks / destructible-whitelist 含有非法材料");
        lines.info("build-radius", "乐魂出生点保护半径 = " + rules.ghastSpawnProtectionRadius() + "，出生点保护半径 = " + rules.spawnGuardRadius()
                + "，圈外建造清理 = " + (rules.isClearOutsideAfterShrink() ? "开" : "关") + "（" + rules.outsideGraceSeconds() + " 秒宽限）");
        lines.check(rules.maxEntitiesPerChunk() > 0, "build-entity-cap", "每区块实体上限 = " + rules.maxEntitiesPerChunk());
    }

    private static void checkUniques(RuleConfig rules, Lines lines) {
        int enabled = 0;
        int bad = 0;
        for (UniqueItem item : UniqueItem.values()) {
            if (!rules.isUniqueEnabled(item)) {
                continue;
            }
            enabled++;
            if (item.isLegacy() && !rules.isLegacyExtras()) {
                bad++;
            }
            if (!item.isLegacy() && rules.uniqueCooldownSeconds(item) <= 0) {
                bad++;
            }
            if (!materialExists(item.material())) {
                bad++;
            }
        }
        lines.check(bad == 0, "unique-items", bad == 0 ? enabled + " 个独特道具启用，材料 / 冷却有效（携带上限 " + rules.uniqueCarryLimit() + "）"
                : "配置非法的独特道具: " + bad);
        lines.check(rules.uniqueKillRewardChance() >= 0 && rules.uniqueKillRewardChance() <= 1
                && rules.killShardChance() >= 0 && rules.killShardChance() <= 1, "kill-rewards",
                "击杀奖励概率：独特 " + rules.uniqueKillRewardChance() + " / 碎片 " + rules.killShardChance());
    }

    private static Set<String> leafKeys(org.bukkit.configuration.ConfigurationSection section) {
        Set<String> keys = new HashSet<>();
        if (section == null) {
            return keys;
        }
        for (String key : section.getKeys(true)) {
            if (!section.isConfigurationSection(key)) {
                keys.add(key);
            }
        }
        return keys;
    }

    private void checkLanguages(Lines lines) {
        Map<String, Language> languages = plugin.languageMap;
        if (languages.isEmpty()) {
            lines.fail("lang-rules", "没有已加载的语言包");
            return;
        }
        Language reference = languages.getOrDefault("default", languages.values().iterator().next());
        Set<String> referenceKeys = leafKeys(reference.getConfig().getConfigurationSection("rules"));
        lines.check(referenceKeys.size() >= 120, "lang-rules-reference", reference.getFile().getName() + " 的 rules 段共 " + referenceKeys.size() + " 个键");
        for (Map.Entry<String, Language> entry : languages.entrySet()) {
            Language language = entry.getValue();
            Set<String> keys = leafKeys(language.getConfig().getConfigurationSection("rules"));
            List<String> missing = new ArrayList<>();
            for (String key : referenceKeys) {
                if (!keys.contains(key)) {
                    missing.add(key);
                }
            }
            // Keys assembled from ids in code: currency / template / unique item / tier
            for (Currency currency : Currency.values()) {
                if (!keys.contains("currency." + currency.key())) {
                    missing.add("currency." + currency.key());
                }
            }
            for (TemplateType type : TemplateType.values()) {
                if (!keys.contains("template." + type.id())) {
                    missing.add("template." + type.id());
                }
            }
            for (UniqueItem item : UniqueItem.values()) {
                if (!keys.contains("unique." + item.id() + ".name")) {
                    missing.add("unique." + item.id() + ".name");
                }
            }
            for (int tier = 0; tier <= 7; tier++) {
                if (!keys.contains("tier.t" + tier)) {
                    missing.add("tier.t" + tier);
                }
            }
            if (!keys.contains("tier.label")) {
                missing.add("tier.label");
            }
            lines.check(missing.isEmpty(), "lang-rules-" + entry.getKey(), missing.isEmpty()
                    ? language.getFile().getName() + " 的 rules 段 " + keys.size() + " 个键，无缺失" : "缺少 " + missing.size() + " 个键: " + missing);
        }
    }

    private void checkArenaConfigs(Lines lines) {
        Map<String, Arena> arenas = plugin.arenasView();
        if (arenas.isEmpty()) {
            lines.info("arena-configs", "当前没有已加载的场地，跳过");
            return;
        }
        int badTiers = 0;
        int badStarters = 0;
        for (Arena arena : arenas.values()) {
            ArenaConfig config = arena.getArenaConfig();
            for (ArenaConfig.ChestEntry chest : config.getChestEntries()) {
                if (chest.tier() != null && !chest.tier().isBlank() && CrateLoot.CrateTier.byId(chest.tier()) == null) {
                    badTiers++;
                }
            }
            int wanted = config.getStarterItems().size();
            if (config.isStarterCatapult() && wanted == 0) {
                badStarters++;
            }
        }
        lines.check(badTiers == 0, "arena-chests", badTiers == 0 ? arenas.size() + " 个场地的物资箱档位均有效" : "无法识别的档位: " + badTiers);
        lines.check(badStarters == 0, "arena-starters", badStarters == 0 ? "开局装备配置可用" : "开局装备配置异常的场地: " + badStarters);
    }

    // ------------------------------------------------------------------
    // Result collection
    // ------------------------------------------------------------------

    private static final class Lines extends ArrayList<String> {
        private boolean failed;

        boolean isFailed() {
            return failed;
        }

        void ok(String code, String detail) {
            add(PREFIX + "PASS  " + code + "  " + detail);
        }

        void fail(String code, String detail) {
            failed = true;
            add(PREFIX + "FAIL  " + code + "  " + detail);
        }

        void check(boolean condition, String code, String detail) {
            if (condition) {
                ok(code, detail);
            } else {
                fail(code, detail);
            }
        }

        void info(String code, String detail) {
            add(PREFIX + "INFO  " + code + "  " + detail);
        }
    }
}
