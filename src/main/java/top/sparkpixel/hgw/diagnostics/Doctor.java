package top.sparkpixel.hgw.diagnostics;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.events.ProxyDataEvent;
import top.sparkpixel.hgw.game.party.Party;
import top.sparkpixel.hgw.game.party.PartyManager;
import top.sparkpixel.hgw.game.upgrade.AlloyMaker;
import top.sparkpixel.hgw.hud.HudService;
import top.sparkpixel.hgw.hud.NameplatesBridge;
import top.sparkpixel.hgw.lifecycle.EntityTags;
import top.sparkpixel.hgw.lifecycle.WorldLifecycleService;
import top.sparkpixel.hgw.schedule.WaitingRoomManager;
import top.sparkpixel.hgw.scoreboard.GameScoreboard;
import top.sparkpixel.hgw.stats.StatsService;
import top.sparkpixel.hgw.util.SocketClient;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.World;
import org.bukkit.boss.KeyedBossBar;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runtime health check (also usable as a non-chat entry point for V2 self-tests: {@code /hgw doctor} is run from the console).
 * <p>
 * Read-only: does not modify any world, entity, player, or configuration; only gathers live data related to "cross-match leftovers / resource leaks / threading and lifecycle".
 * Each result has the form {@code [HGW-DOCTOR] <OK|WARN|FAIL>  <code>  <description>} for easy log searching.
 * Must be called on the main thread (it reads worlds and entities).
 */
public final class Doctor {

    public enum Level { OK, WARN, FAIL }

    /** A single diagnostic result */
    public record Finding(Level level, String code, String message) {
        public String render() {
            return "[HGW-DOCTOR] " + level + "  " + code + "  " + message;
        }
    }

    /** The complete result of one health check */
    public record Report(List<Finding> findings) {
        public int count(Level level) {
            int n = 0;
            for (Finding finding : findings) {
                if (finding.level() == level) {
                    n++;
                }
            }
            return n;
        }

        public boolean failed() {
            return count(Level.FAIL) > 0;
        }

        public String summary() {
            return "[HGW-DOCTOR] 合计 " + findings.size() + " 项: OK " + count(Level.OK)
                    + " / WARN " + count(Level.WARN) + " / FAIL " + count(Level.FAIL);
        }

        public List<String> render() {
            List<String> lines = new ArrayList<>();
            for (Finding finding : findings) {
                lines.add(finding.render());
            }
            lines.add(summary());
            return lines;
        }
    }

    private static final Pattern VERSION_HEAD = Pattern.compile("^(\\d+)\\.(\\d+)(?:\\.(\\d+))?");
    private static final String TARGET_VERSION = "1.21.11";

    private final HappyGhastWar plugin;

    public Doctor(HappyGhastWar plugin) {
        this.plugin = plugin;
    }

    public Report run() {
        List<Finding> out = new ArrayList<>();
        if (!Bukkit.isPrimaryThread()) {
            out.add(new Finding(Level.FAIL, "doctor-thread", "doctor 只能在主线程执行"));
            return new Report(out);
        }
        try {
            checkEnvironment(out);
            if (plugin.lifecycle() == null) {
                out.add(new Finding(Level.FAIL, "lifecycle-missing",
                        "世界生命周期服务未初始化（AdvancedSlimePaper API 不可用），世界相关检查已跳过"));
            } else {
                checkTemplateFolder(out);
                checkWorlds(out);
            }
            checkArenas(out);
            checkHud(out);
            checkStats(out);
            checkProxy(out);
            checkWaitingRooms(out);
            checkPlayers(out);
            checkParties(out);
            checkRules(out);
            checkReplay(out);
        } catch (Throwable t) {
            out.add(new Finding(Level.FAIL, "doctor-crash", "体检过程中出现异常: " + t));
            plugin.getLogger().log(java.util.logging.Level.SEVERE, "Doctor failed", t);
        }
        return new Report(out);
    }

    // ------------------------------------------------------------------
    // Environment
    // ------------------------------------------------------------------

    private void checkEnvironment(List<Finding> out) {
        String version = Bukkit.getBukkitVersion(); // e.g. 1.21.11-R0.1-SNAPSHOT
        Matcher matcher = VERSION_HEAD.matcher(version);
        String detected = matcher.find()
                ? matcher.group(1) + "." + matcher.group(2) + (matcher.group(3) == null ? "" : "." + matcher.group(3))
                : version;
        boolean onTarget = TARGET_VERSION.equals(detected);
        add(out, onTarget ? Level.OK : Level.WARN, "server-version", "服务端 " + version
                + (onTarget ? "" : "（适配目标是 " + TARGET_VERSION + "，其它版本未做适配验证 — 需要用户确认）"));

        add(out, Level.OK, "mode", plugin.isWaitingMode()
                ? "等待世界模式（waiting.enabled=true）"
                : "legacy 模式（等待点在场地世界内，waiting.enabled=false）");

        boolean nameplates = Bukkit.getPluginManager().getPlugin("CustomNameplates") != null;
        add(out, Level.OK, "nameplates", nameplates
                ? "已安装 Custom Nameplates（挂接状态见 hud-nameplates）"
                : "未安装 Custom Nameplates（使用内置 HUD）");
    }

    // ------------------------------------------------------------------
    // Worlds and templates
    // ------------------------------------------------------------------

    private void checkTemplateFolder(List<Finding> out) {
        File folder = plugin.lifecycle().getTemplateFolder();
        List<String> templates = plugin.lifecycle().listTemplates();
        add(out, templates.isEmpty() ? Level.WARN : Level.OK, "templates",
                "模板目录 " + folder.getAbsolutePath() + "：可读 " + folder.canRead()
                        + "，模板 " + templates.size() + " 个（运行期只读，仅 /hgw admin backup 会写入）");
        File[] files = folder.listFiles();
        List<String> leftovers = new ArrayList<>();
        if (files != null) {
            for (File file : files) {
                String name = file.getName();
                if (name.endsWith("__hgw_publish.slime") || name.startsWith("hgw_selftest_")) {
                    leftovers.add(name);
                }
            }
        }
        add(out, leftovers.isEmpty() ? Level.OK : Level.WARN, "template-leftovers",
                leftovers.isEmpty() ? "模板目录没有发布/自检留下的临时文件"
                        : "模板目录存在临时文件（可安全删除）: " + leftovers);
    }

    private void checkWorlds(List<Finding> out) {
        WorldLifecycleService lifecycle = plugin.lifecycle();
        EntityTags tags = plugin.getEntityTags();
        Set<String> open = lifecycle.openWorldNames();
        add(out, Level.OK, "open-worlds", "由本插件打开且仍在内存中的世界 " + open.size() + " 个: " + open);

        for (String name : open) {
            World world = Bukkit.getWorld(name);
            if (world == null) {
                out.add(new Finding(Level.FAIL, "world-missing", name + ": 记录为已打开，但世界里不存在（状态与实际不一致）"));
                continue;
            }
            if (lifecycle.phase(name) != WorldLifecycleService.Phase.OPEN) {
                add(out, Level.WARN, "world-phase", name + ": 处于 " + lifecycle.phase(name) + " 阶段（正在打开或关闭）");
            }
            // Read-only is the precondition for "the template not being written back by autosave" (based on ASP dev/1.21.11 source)
            com.infernalsuite.asp.api.world.SlimeWorld slime = lifecycle.getOpenSlimeWorld(name);
            add(out, slime == null || slime.isReadOnly() ? Level.OK : Level.FAIL, "world-readonly", name
                    + (slime == null ? ": 无 SlimeWorld 记录" : slime.isReadOnly()
                    ? ": 以只读方式打开（自动保存不会写模板）"
                    : ": 以可写方式打开！ASP 的自动保存/关服保存会把它写回模板文件"));

            Arena arena = HappyGhastWar.arenas.get(name);
            boolean running = arena != null && arena.isRunning();
            int stale = tags.countStale(world);
            int owned = tags.countOwned(world);
            int transientEntities = tags.countTransient(world);
            int other = tags.countNonPlayer(world) - stale - owned - transientEntities;
            add(out, stale == 0 ? Level.OK : Level.FAIL, "stale-entities", name + ": 残留形态实体 "
                    + stale + " 个（乐魂/炉子/交互/“…乐魂”名牌，未打归属标记；>0 说明有上一局的残留）");
            add(out, owned == 0 || running ? Level.OK : Level.WARN, "owned-entities", name + ": 带归属标记的实体 "
                    + owned + " 个，瞬时实体 " + transientEntities + " 个，其它非玩家实体 " + other + " 个"
                    + (running ? "" : "（空闲场地应接近 0，关闭世界时会被清扫）"));

            boolean mobs = Boolean.TRUE.equals(world.getGameRuleValue(GameRules.SPAWN_MOBS));
            boolean keepInventory = Boolean.TRUE.equals(world.getGameRuleValue(GameRules.KEEP_INVENTORY));
            add(out, !mobs && keepInventory ? Level.OK : Level.WARN, "gamerules", name + ": spawnMobs=" + mobs
                    + " keepInventory=" + keepInventory + "（应为 false / true）");

            List<String> foreign = new ArrayList<>();
            for (Player player : world.getPlayers()) {
                if (arena == null || !arena.getPlayers().contains(player)) {
                    foreign.add(player.getName());
                }
            }
            add(out, foreign.isEmpty() ? Level.OK : Level.WARN, "foreign-players", name + " 内有 " + foreign.size()
                    + " 名不在对局中的玩家: " + foreign);
        }

        // A template world with the same name is loaded but was not opened by this plugin: it lacks read-only protection, so autosave may overwrite the template
        for (String template : lifecycle.listTemplates()) {
            if (!open.contains(template) && Bukkit.getWorld(template) != null) {
                add(out, Level.WARN, "untracked-world", template + ": 世界已加载但不是由本插件打开的"
                        + "（bukkit.yml/其他插件/上次未卸载？），不受只读保护，请检查其是否会被写回模板");
            }
        }
    }

    // ------------------------------------------------------------------
    // Arenas
    // ------------------------------------------------------------------

    private void checkArenas(List<Finding> out) {
        EntityTags tags = plugin.getEntityTags();
        add(out, Level.OK, "arenas", "已注册场地 " + HappyGhastWar.arenas.size() + " 个: " + HappyGhastWar.arenas.keySet());
        for (Arena arena : HappyGhastWar.arenas.values()) {
            String name = arena.getName();
            List<Player> players = arena.getPlayers();
            boolean running = arena.isRunning();

            add(out, players.size() <= arena.getCapacity() ? Level.OK : Level.FAIL, "capacity", name + ": 玩家 "
                    + players.size() + " / 容量 " + arena.getCapacity());
            add(out, arena.getStatus() != Arena.GameStatus.ERROR ? Level.OK : Level.FAIL, "arena-status",
                    name + ": 状态 " + arena.getStatus() + (arena.isWorldOpen() ? "，世界已加载" : "，世界未加载"));

            int tasks = arena.getTasks() == null ? 0 : arena.getTasks().activeCount();
            add(out, running || tasks == 0 ? Level.OK : Level.FAIL, "arena-tasks", name + ": 局内任务 " + tasks
                    + " 个" + (running ? "" : "（场地空闲时必须为 0，否则是上一局遗留的任务）"));

            if (running && (plugin.lifecycle() == null
                    || plugin.lifecycle().phase(arena.getWorldName()) != WorldLifecycleService.Phase.OPEN)) {
                out.add(new Finding(Level.FAIL, "running-without-world",
                        name + ": 对局进行中但世界未处于 OPEN 阶段"));
            }

            if (plugin.lifecycle() != null) {
                int swept = plugin.lifecycle().lastStaleSwept(arena.getWorldName());
                add(out, swept == 0 ? Level.OK : Level.WARN, "template-polluted", name + ": 本次加载时清扫掉 "
                        + swept + " 个残留实体（实体已清；模板里的方块/容器残留需要重新导入干净地图）");
            }

            AlloyMaker maker = arena.alloyMaker;
            if (maker != null) {
                add(out, !maker.isChecking() || running ? Level.OK : Level.WARN, "alloy-task", name
                        + ": 合金合成轮询任务" + (maker.isChecking() ? "运行中" : "已停止"));
                int leaked = maker.offlineTrackedCount();
                add(out, leaked == 0 ? Level.OK : Level.WARN, "alloy-cache", name + ": 合金进度缓存里已离线玩家 "
                        + leaked + " 条");
            }

            GameScoreboard board = arena.getGameScoreboard();
            if (board != null) {
                int staleTracked = board.staleTrackedCount(players);
                add(out, staleTracked == 0 ? Level.OK : Level.WARN, "scoreboard-leak", name + ": 记分板仍跟踪 "
                        + board.trackedPlayerCount() + " 名玩家，其中 " + staleTracked + " 名已离线或不在对局中");
            }

            int invalid = 0;
            int untagged = 0;
            for (HappyGhast ghast : arena.getGhasts().keySet()) {
                if (!ghast.isValid()) {
                    invalid++;
                }
                if (tags != null && !tags.isOwned(ghast)) {
                    untagged++;
                }
            }
            add(out, invalid == 0 && untagged == 0 ? Level.OK : Level.WARN, "ghast-refs", name + ": 登记乐魂 "
                    + arena.getGhasts().size() + " 只，其中实体已失效 " + invalid + " 只、未打归属标记 " + untagged + " 只");

            if (running && plugin.hud() != null) {
                int missing = 0;
                for (Player player : players) {
                    if (!plugin.hud().isShowing(player.getUniqueId())) {
                        missing++;
                    }
                }
                add(out, missing == 0 ? Level.OK : Level.WARN, "hud-coverage", name + ": 对局内 " + players.size()
                        + " 名玩家，" + missing + " 名没有 HUD 视图");
            }
        }
    }

    // ------------------------------------------------------------------
    // HUD
    // ------------------------------------------------------------------

    private void checkHud(List<Finding> out) {
        HudService hud = plugin.hud();
        if (hud == null) {
            out.add(new Finding(Level.FAIL, "hud-missing", "HUD 服务未初始化"));
            return;
        }
        int views = hud.viewCount();
        int orphans = hud.orphanViewCount();
        add(out, orphans == 0 ? Level.OK : Level.FAIL, "hud-views", "HUD 视图 " + views
                + " 个，其中持有者已离线 " + orphans + " 个（>0 即视图泄漏）");

        int bars = 0;
        Iterator<KeyedBossBar> iterator = Bukkit.getBossBars();
        while (iterator.hasNext()) {
            iterator.next();
            bars++;
        }
        boolean ownBars = hud.isBossbarEnabled() && hud.getBackend() != HudService.Backend.NAMEPLATES;
        add(out, Level.OK, "bossbars", "服务器 BossBar 总数 " + bars + "（本插件 " + (ownBars ? "启用" : "不使用")
                + " BossBar，后端 " + hud.getBackend() + "）"
                + (ownBars && bars > views ? "；多于 HUD 视图数，可能是其他插件的，也可能是泄漏" : ""));

        NameplatesBridge bridge = hud.nameplates();
        if (bridge == null) {
            add(out, Level.OK, "hud-nameplates", "未挂接 Custom Nameplates（使用内置 HUD）");
        } else {
            boolean timer = bridge.isPlaceholderRegistered(NameplatesBridge.TIMER);
            boolean border = bridge.isPlaceholderRegistered(NameplatesBridge.BORDER);
            boolean team = bridge.isPlaceholderRegistered(NameplatesBridge.TEAM);
            boolean result = bridge.isPlaceholderRegistered(NameplatesBridge.RESULT);
            add(out, timer && border && team && result ? Level.OK : Level.WARN, "hud-nameplates",
                    "Custom Nameplates 占位符 hgw_timer=" + timer + " hgw_border=" + border + " hgw_team=" + team
                            + " hgw_result=" + result + "（实际显示效果需要玩家肉眼确认 — 需要用户确认）");
        }
    }

    // ------------------------------------------------------------------
    // Stats / proxy / waiting worlds
    // ------------------------------------------------------------------

    private void checkStats(List<Finding> out) {
        StatsService stats = plugin.stats();
        if (stats == null) {
            out.add(new Finding(Level.FAIL, "stats-missing", "统计服务未初始化"));
            return;
        }
        add(out, Level.OK, "stats-redis", stats.isRedisEnabled()
                ? "跨服统计同步已启用：已同步 " + stats.getRedisWritten() + " 局，失败 " + stats.getRedisFailed()
                + " 局，等待重放 " + Math.max(0, stats.pendingRedisCount()) + " 局"
                : "跨服统计同步未启用（stats.redis.enabled=false），/gw stats 只显示本局数据");
        add(out, Level.OK, "stats", "已提交 " + stats.getSubmitted() + " 局 / JSONL 写入 " + stats.getJsonlWritten()
                + " / JDBC 写入 " + stats.getJdbcWritten() + "，失败 " + stats.getJdbcFailed()
                + (stats.isJdbcEnabled() ? "（JDBC 已启用）" : "（JDBC 未启用，仅写 JSONL）"));
        if (stats.getJdbcFailed() > 0) {
            add(out, Level.WARN, "stats-jdbc-failed", "有 " + stats.getJdbcFailed() + " 局写库失败（会自动重试并进入补偿文件）");
        }
        String lastError = stats.getLastError();
        add(out, lastError == null ? Level.OK : Level.WARN, "stats-last-error",
                lastError == null ? "没有记录到统计错误" : "最近一次统计错误: " + lastError);
        int pending = stats.pendingJdbcCount();
        add(out, pending == 0 ? Level.OK : Level.WARN, "stats-pending", pending < 0
                ? "补偿文件 pending-jdbc.jsonl 无法读取"
                : "等待下次启动重放的记录 " + pending + " 条（stats/pending-jdbc.jsonl）");
    }

    private void checkProxy(List<Finding> out) {
        boolean bungee = plugin.getConfig().getBoolean("bungee.enable", false);
        if (!bungee) {
            add(out, Level.OK, "proxy", "代理连接未启用（bungee.enable=false），跨服入口不可用");
        } else {
            SocketClient socket = plugin.getSocketClient();
            boolean connected = socket != null && socket.isConnected();
            add(out, connected ? Level.OK : Level.WARN, "proxy-socket", connected
                    ? "已连接代理（" + (socket == null ? "?" : socket.getServerAddress()) + "）"
                    : "未连接代理（跨服入口 /hgw join 暂不可用；后台会继续重连）");
        }
        int queued = ProxyDataEvent.pendingCount();
        int flags = plugin.getProxyPending().size();
        add(out, flags == 0 && queued < 200 ? Level.OK : Level.WARN, "proxy-pending",
                "待处理的代理加入指令 " + queued + " 条，处理中标记 " + flags + " 个");
    }

    private void checkWaitingRooms(List<Finding> out) {
        WaitingRoomManager manager = plugin.getWaitingRoomManager();
        if (manager == null || !manager.isEnabled()) {
            add(out, Level.OK, "waiting", "等待世界未启用（waiting.enabled=false）");
            return;
        }
        add(out, Level.OK, "waiting-rooms", "等待房间: " + manager.describeRooms()
                + "，等待中的玩家 " + manager.getWaitingPlayerCount() + " 名，容量 " + manager.getCapacity()
                + "，最少开局人数 " + manager.getMinPlayers());
        int tasks = manager.getTasks() == null ? 0 : manager.getTasks().activeCount();
        add(out, tasks == 0 || manager.getOpenRoomCount() > 0 ? Level.OK : Level.WARN, "waiting-tasks",
                "等待世界调度任务 " + tasks + " 个，开启的房间 " + manager.getOpenRoomCount() + " 个（没有房间时任务应为 0）");
        int untracked = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (manager.isWaitingWorld(player.getWorld().getName()) && manager.getRoom(player) == null) {
                untracked++;
            }
        }
        add(out, untracked == 0 ? Level.OK : Level.WARN, "waiting-untracked",
                "身处等待世界但未被任何房间登记的玩家 " + untracked + " 名");
    }

    private void checkPlayers(List<Finding> out) {
        List<String> invulnerable = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.isInvulnerable()) {
                invulnerable.add(player.getName());
            }
        }
        add(out, invulnerable.isEmpty() ? Level.OK : Level.WARN, "invulnerable", "处于无敌状态的在线玩家 "
                + invulnerable.size() + " 名: " + invulnerable
                + "（复活保护期内属正常；持续无敌说明保护没有被解除 — 需要用户确认）");
    }

    private void checkParties(List<Finding> out) {
        PartyManager manager = plugin.getPartyManager();
        if (manager == null || manager.getAllParties() == null) {
            return;
        }
        int empty = 0;
        for (Party party : manager.getAllParties().values()) {
            if (party.getOnlineMembers().isEmpty()) {
                empty++;
            }
        }
        add(out, empty == 0 ? Level.OK : Level.WARN, "parties", "派对 " + manager.getAllParties().size()
                + " 个，其中没有任何在线成员的 " + empty + " 个");
    }

    /** Match replay: whether enabled, and whether recording or playing */
    private void checkReplay(List<Finding> out) {
        var replay = plugin.replay();
        if (replay == null || !replay.isEnabled()) {
            add(out, Level.WARN, "replay-disabled", "对局回放未启用或回放目录不可用（replay.enabled / plugins/HappyGhastWar/replays）");
            return;
        }
        add(out, Level.OK, "replay", "对局回放已启用：正在录制的场地 " + replay.recorderCount()
                + " 个，正在观看回放的玩家 " + replay.viewerCount() + " 名");
    }

    /** Static consistency of the rules system (shop / resource table / build rules); per-item assertions are in /hgw selftest rules */
    private void checkRules(List<Finding> out) {
        var rules = plugin.ruleConfig();
        if (rules == null) {
            add(out, Level.FAIL, "rules-config", "规则配置未加载（config.yml 的 economy / shop / crates / resources / build 段）");
            return;
        }
        var shop = rules.shop();
        add(out, shop != null && !shop.items().isEmpty() ? Level.OK : Level.FAIL, "rules-shop",
                shop == null ? "商品表未生成" : "商品 " + shop.items().size() + " 件");
        add(out, rules.resources().blocks().isEmpty() ? Level.WARN : Level.OK, "rules-resources",
                "资源方块 " + rules.resources().blocks().size() + " 种");
        add(out, rules.isGhastSkillsEnabled() && rules.isGhastAttackSkills() ? Level.WARN : Level.OK, "rules-ghast-skills",
                rules.isGhastSkillsEnabled()
                        ? (rules.isGhastAttackSkills() ? "乐魂技能开启（含火球 / 爆炸；规则 10.2 未定义，是否关闭需要用户确认）"
                        : "乐魂技能开启，仅速度提升与防护罩")
                        : "乐魂技能已关闭");
    }

    private static void add(List<Finding> out, Level level, String code, String message) {
        out.add(new Finding(level, code.toLowerCase(Locale.ROOT), message));
    }
}
