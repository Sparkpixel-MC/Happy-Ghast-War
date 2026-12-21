package top.sparkpixel.hgw.stats.redis;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Minimal Redis client: implements the RESP2 text protocol itself, with no third-party libraries (so no extra driver needs to be installed on the server).
 * <p>
 * Threading contract: this class is <b>not</b> thread-safe and must be used by only one thread — in this plugin only the stats thread ({@code HGW-Stats}) accesses it,
 * so Redis connections and reads/writes all happen on that thread and no Bukkit objects are touched on async threads.
 * Connections are established on demand, dropped on read/write failure, and re-established on the next call.
 * The password is only used for the AUTH command and never appears in any log or exception message.
 */
public final class RespClient implements Closeable {

    private final String host;
    private final int port;
    private final String password;
    private final int database;
    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;

    private Socket socket;
    private InputStream in;
    private OutputStream out;

    public RespClient(String host, int port, String password, int database, int connectTimeoutMillis, int readTimeoutMillis) {
        this.host = host == null || host.isBlank() ? "127.0.0.1" : host.trim();
        this.port = port > 0 ? port : 6379;
        this.password = password == null ? "" : password.trim();
        this.database = database > 0 ? database : 0;
        this.connectTimeoutMillis = Math.max(100, connectTimeoutMillis);
        this.readTimeoutMillis = Math.max(100, readTimeoutMillis);
    }

    /** Establish connection, authenticate, and select the database; throws on failure and leaves the connection closed */
    public synchronized void connect() throws IOException {
        close();
        Socket opened = new Socket();
        try {
            opened.connect(new InetSocketAddress(host, port), connectTimeoutMillis);
            opened.setSoTimeout(readTimeoutMillis);
            opened.setTcpNoDelay(true);
            InputStream input = new BufferedInputStream(opened.getInputStream());
            OutputStream output = new BufferedOutputStream(opened.getOutputStream());
            socket = opened;
            in = input;
            out = output;
            if (!password.isEmpty()) {
                // Since Redis 6, AUTH can be written as "AUTH username password"; do not perform this split when the password itself contains a space
                int space = password.indexOf(' ');
                if (space > 0) {
                    exchange("AUTH", password.substring(0, space), password.substring(space + 1));
                } else {
                    exchange("AUTH", password);
                }
            }
            if (database != 0) {
                exchange("SELECT", String.valueOf(database));
            }
        } catch (IOException | RuntimeException e) {
            close();
            throw e instanceof IOException io ? io : new IOException("Redis handshake failed: " + e.getMessage(), e);
        }
    }

    /** Execute a command and return the reply; automatically reconnects once if the connection is dropped. Reply types are described in {@link RespCodec}. */
    public synchronized Object call(String... args) throws IOException {
        if (socket == null || socket.isClosed() || !socket.isConnected()) {
            connect();
        }
        try {
            return exchange(args);
        } catch (IOException | RuntimeException e) {
            close();
            throw e instanceof IOException io ? io : new IOException("Redis command failed: " + e.getMessage(), e);
        }
    }

    /** Whether connected and the most recent communication succeeded (does not send a command) */
    public synchronized boolean isConnected() {
        return socket != null && !socket.isClosed() && socket.isConnected();
    }

    /** Connection test: returns true on success; any failure simply returns false without throwing */
    public synchronized boolean ping() {
        try {
            Object reply = call("PING");
            return "PONG".equals(reply);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    @Override
    public synchronized void close() {
        Socket closing = socket;
        socket = null;
        in = null;
        out = null;
        if (closing != null) {
            try {
                closing.close();
            } catch (IOException ignored) {
                // Exceptions on close have no recovery and do not affect later reconnects
            }
        }
    }

    /** Connection description for logging only (excludes the password) */
    public String describe() {
        return host + ":" + port + (database == 0 ? "" : "/" + database);
    }

    private Object exchange(String... args) throws IOException {
        out.write(RespCodec.encode(args));
        out.flush();
        return RespCodec.read(in);
    }
}
