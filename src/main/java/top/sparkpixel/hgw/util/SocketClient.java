package top.sparkpixel.hgw.util;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.api.ClientDataReceiveEvent;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.BindException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Socket connection to the proxy (HappyGhastWar-Proxy).
 * <p>
 * Threading convention: connecting and sending/receiving happen on background threads; all Bukkit events and listener callbacks are dispatched back to the main thread.
 * <p>
 * Lifecycle (Audit H-30):
 * <ul>
 *   <li>Automatically reconnect after disconnection (fixed-interval attempts; failure logging is rate-limited to avoid log spam);</li>
 *   <li>Keep-alive and reconnect tasks are registered directly via the scheduler; this class no longer extends BukkitRunnable—
 *       BukkitRunnable can only be scheduled once, and the old implementation threw IllegalStateException on the second connection;</li>
 *   <li>Read timeout is disabled by default: the old implementation's 60-second read timeout would drop the connection when the proxy did not reply to a ping.</li>
 * </ul>
 * The proxy-side protocol (REGISTER / ping response) is not in this repository — it requires user confirmation.
 */
public class SocketClient {

    private static final long KEEPALIVE_TICKS = 30 * 20L;

    private final HappyGhastWar plugin;
    /** Serializes connection setup and close, ensuring only one socket is in use at a time */
    private final Object connectLock = new Object();
    private final AtomicBoolean connecting = new AtomicBoolean();

    private volatile Socket socket;
    private volatile PrintWriter writer;
    private Thread receiveThread;
    private volatile boolean connected = false;
    private volatile boolean nameRegistered = false;
    /** Started (keeps trying to maintain the connection until stop()) */
    private volatile boolean started = false;
    private volatile int failures = 0;
    /** Connection generation: incremented on every new connection; stale "disconnected" handling from an old connection's receive thread is discarded based on this */
    private volatile int generation = 0;

    private volatile String clientName;
    private volatile String serverAddress;
    private String host;
    private int port;
    private BukkitTask keepAliveTask;
    private BukkitTask reconnectTask;
    private volatile MessageListener messageListener;

    public SocketClient(HappyGhastWar plugin) {
        this.plugin = plugin;
    }

    public interface MessageListener {
        void onMessageReceived(String message);
        void onConnected();
        void onDisconnected();
        void onError(String error);
    }

    public void setMessageListener(MessageListener listener) {
        this.messageListener = listener;
    }

    /**
     * Connect to the proxy and enter "keep-alive + auto-reconnect" mode. Can be called from any thread (the plugin calls it from an async thread).
     * Repeated calls only update the target address and reconnect; tasks are not registered repeatedly.
     */
    public boolean connect(String host, int port, String name) {
        if (name == null || name.trim().isEmpty()) {
            plugin.getLogger().warning("客户端名称不能为空");
            notifyError("客户端名称不能为空");
            return false;
        }
        synchronized (connectLock) {
            this.clientName = name.trim();
            this.host = host;
            this.port = port;
            this.serverAddress = host + ":" + port;
            if (!started) {
                started = true;
                failures = 0;
                keepAliveTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::keepAlive,
                        KEEPALIVE_TICKS, KEEPALIVE_TICKS);
                long delayTicks = Math.max(1, plugin.getConfig().getInt("bungee.reconnect-delay-seconds", 10)) * 20L;
                reconnectTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::reconnectIfNeeded,
                        delayTicks, delayTicks);
            }
        }
        return connectOnce();
    }

    private void keepAlive() {
        if (connected) {
            sendMessage("ping");
        }
    }

    private void reconnectIfNeeded() {
        if (started && !connected && !connecting.get()) {
            connectOnce();
        }
    }

    /** Establish a single connection; returns false on failure, after which the reconnect task continues trying */
    private boolean connectOnce() {
        if (!connecting.compareAndSet(false, true)) {
            return false;
        }
        try {
            final String targetHost;
            final int targetPort;
            final int gen;
            synchronized (connectLock) {
                targetHost = host;
                targetPort = port;
                if (targetHost == null || !started) {
                    return false;
                }
                connected = false;
                nameRegistered = false;
                gen = ++generation;
                closeSocketQuietly();
            }
            // Blocking I/O does not hold connectLock: disconnect() on the main thread during shutdown will not be blocked by a connect timeout.
            InetAddress address;
            try {
                address = InetAddress.getByName(targetHost);
            } catch (UnknownHostException e) {
                return fail("无法解析主机地址: " + targetHost, e);
            }
            int connectTimeout = Math.max(1000, plugin.getConfig().getInt("bungee.connect-timeout-millis", 10_000));
            int readTimeout = plugin.getConfig().getInt("bungee.read-timeout-seconds", 0);
            Socket candidate = new Socket();
            try {
                final BufferedReader candidateReader;
                final PrintWriter candidateWriter;
                try {
                    candidate.connect(new InetSocketAddress(address, targetPort), connectTimeout);
                    candidate.setKeepAlive(true);
                    candidate.setTcpNoDelay(true);
                    // 0 = no read timeout: rely on TCP keepalive and the proxy's response to determine connection status
                    candidate.setSoTimeout(readTimeout <= 0 ? 0 : readTimeout * 1000);
                    candidateReader = new BufferedReader(new InputStreamReader(candidate.getInputStream()));
                    candidateWriter = new PrintWriter(candidate.getOutputStream(), true);
                } catch (ConnectException e) {
                    return fail("连接被拒绝，请确保代理端正在运行", e);
                } catch (SocketTimeoutException e) {
                    return fail("连接超时，请检查网络和代理端状态", e);
                } catch (BindException e) {
                    return fail("无法绑定本地端口，可能端口被占用", e);
                } catch (NoRouteToHostException e) {
                    return fail("无法路由到代理端，网络不可达", e);
                } catch (IOException e) {
                    return fail("连接失败: " + e.getMessage(), e);
                }
                synchronized (connectLock) {
                    if (gen != generation || !started) {
                        // The plugin was disabled or a new connection was initiated while connecting: discard this connection attempt's result
                        return false;
                    }
                    socket = candidate;
                    writer = candidateWriter;
                    connected = true;
                    nameRegistered = false;
                    if (failures > 0) {
                        plugin.getLogger().info("已重新连接到代理端 " + serverAddress);
                    }
                    failures = 0;
                    receiveThread = new Thread(() -> receiveMessages(gen, candidateReader), "HGW-Proxy-Receive");
                    receiveThread.setDaemon(true);
                    receiveThread.start();
                }
                if (connected) {
                    // Send registration information
                    sendMessage("REGISTER:" + clientName);
                    plugin.getLogger().info("已连接到代理端 " + serverAddress + "，正在注册...");
                }
                return true;
            } finally {
                // Connection not published to socket (when published successfully, the socket field has taken it over)
                if (socket != candidate) {
                    closeQuietly(candidate);
                }
            }
        } finally {
            connecting.set(false);
        }
    }

    /** Record a connection failure; log rate-limited (first failure and every 12th failure thereafter) */
    private boolean fail(String message, Exception cause) {
        failures++;
        if (failures == 1 || failures % 12 == 0) {
            plugin.getLogger().severe(message + "（已失败 " + failures + " 次，将继续在后台重连）"
                    + (cause == null ? "" : ": " + cause.getMessage()));
        }
        notifyError(message);
        return false;
    }

    public void sendMessage(String message) {
        PrintWriter out = writer;
        if (connected && out != null) {
            synchronized (out) {
                out.println(message);
            }
        }
    }

    private void receiveMessages(int gen, BufferedReader in) {
        try {
            String message;
            while (connected && (message = in.readLine()) != null) {
                handle(message, gen);
            }
        } catch (IOException e) {
            if (connected && gen == generation) {
                plugin.getLogger().warning("与代理端 '" + clientName + "' 的连接中断: " + e.getMessage());
            }
        } finally {
            // Peer closed or read failed: mark disconnected and wait for the reconnect task to take over
            handleLoss(gen);
        }
    }

    private void handle(String message, int gen) {
        if (message.startsWith("REGISTER_SUCCESS:")) {
            nameRegistered = true;
            plugin.getLogger().info("代理端注册成功!");
            notifyMain(() -> {
                if (messageListener != null && connected) {
                    messageListener.onConnected();
                }
            });
            return;
        }
        if (message.startsWith("ERROR:")) {
            String error = message.substring(6);
            plugin.getLogger().warning("代理端错误: " + error);
            notifyMain(() -> notifyError(error));
            if (!nameRegistered) {
                // Rejected during registration: after disconnecting, the reconnect task registers again
                handleLoss(gen);
            }
            return;
        }
        if (message.equalsIgnoreCase("ping")) {
            return;
        }
        // Regular message: trigger the event on the main thread (the listener parses join commands)
        notifyMain(() -> {
            ClientDataReceiveEvent event = new ClientDataReceiveEvent(clientName, serverAddress, message);
            Bukkit.getPluginManager().callEvent(event);
            if (!event.isCancelled() && messageListener != null) {
                messageListener.onMessageReceived(message);
            }
        });
    }

    /** Connection lost: close the socket, clear state, and notify listeners on the main thread (only effective for the still-valid connection generation) */
    private void handleLoss(int gen) {
        synchronized (connectLock) {
            if (gen != generation || !connected) {
                return;
            }
            connected = false;
            nameRegistered = false;
            closeSocketQuietly();
        }
        plugin.getLogger().warning("代理端连接已断开" + (started ? "，将在后台自动重连（跨服入口暂不可用）" : ""));
        notifyMain(() -> {
            if (messageListener != null && !connected) {
                messageListener.onDisconnected();
            }
        });
    }

    /** Plugin disable: stop keep-alive and reconnection, close the connection */
    public void disconnect() {
        started = false;
        BukkitTask keepAlive;
        BukkitTask reconnect;
        synchronized (connectLock) {
            generation++;
            connected = false;
            nameRegistered = false;
            closeSocketQuietly();
            keepAlive = keepAliveTask;
            reconnect = reconnectTask;
            keepAliveTask = null;
            reconnectTask = null;
        }
        if (keepAlive != null) {
            keepAlive.cancel();
        }
        if (reconnect != null) {
            reconnect.cancel();
        }
    }

    private void closeSocketQuietly() {
        Socket old = socket;
        socket = null;
        writer = null;
        closeQuietly(old);
    }

    private static void closeQuietly(Socket target) {
        if (target != null) {
            try {
                target.close();
            } catch (IOException ignored) {
                // Errors on close need no handling
            }
        }
    }

    private void notifyMain(Runnable runnable) {
        try {
            Bukkit.getScheduler().runTask(plugin, runnable);
        } catch (RuntimeException ignored) {
            // The scheduler rejects tasks while the plugin is being disabled
        }
    }

    private void notifyError(String error) {
        notifyMain(() -> {
            if (messageListener != null) {
                messageListener.onError(error);
            }
        });
    }

    /** Connection usable = connected and registered with the proxy */
    public boolean isConnected() {
        return connected && nameRegistered;
    }

    /** TCP connected (regardless of whether registration is complete) */
    public boolean isSocketOpen() {
        return connected;
    }

    public String getClientName() {
        return clientName;
    }

    public String getServerAddress() {
        return serverAddress;
    }
}
