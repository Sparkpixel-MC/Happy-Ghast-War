package top.sparkpixel.hgw.stats.redis;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Encoding and decoding for RESP2 (the Redis text protocol). Pure logic with no network dependency, easy to unit test.
 * <p>
 * Supported reply types: simple string (returns {@link String}), error (throws {@link RespError}), integer (returns {@link Long}),
 * bulk string (returns {@link String}; null value returns {@code null}), array (returns {@code List<Object>}; empty array returns {@code null}).
 * The sending side only produces "array of bulk strings", which is the standard Redis client practice.
 */
public final class RespCodec {

    /** Error reply returned by Redis (-ERR …); the message will not contain any sensitive information */
    public static final class RespError extends IOException {
        public RespError(String message) {
            super(message);
        }
    }

    private static final int MAX_BULK_LENGTH = 64 * 1024 * 1024;
    private static final int MAX_ARRAY_LENGTH = 1 << 20;

    private RespCodec() {
    }

    /** Encode a command as a Redis-readable array of bulk strings; null arguments are not allowed */
    public static byte[] encode(String... args) {
        if (args == null || args.length == 0) {
            throw new IllegalArgumentException("a Redis command needs at least one argument");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeLine(out, "*" + args.length);
        for (String arg : args) {
            if (arg == null) {
                throw new IllegalArgumentException("Redis command arguments must not be null");
            }
            byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
            writeLine(out, "$" + bytes.length);
            out.write(bytes, 0, bytes.length);
            out.write('\r');
            out.write('\n');
        }
        return out.toByteArray();
    }

    /** Read a reply */
    public static Object read(InputStream in) throws IOException {
        int type = in.read();
        if (type == -1) {
            throw new IOException("Redis connection closed");
        }
        if (type == '\r') {
            // Tolerate stray line breaks
            return read(in);
        }
        String line = readLine(in);
        switch (type) {
            case '+':
                return line;
            case '-':
                throw new RespError(line);
            case ':':
                return Long.parseLong(line.trim());
            case '$':
                return readBulk(in, length(line));
            case '*':
                return readArray(in, length(line));
            default:
                throw new IOException("Unexpected Redis reply type: " + (char) type);
        }
    }

    private static int length(String line) throws IOException {
        try {
            return Integer.parseInt(line.trim());
        } catch (NumberFormatException e) {
            throw new IOException("Malformed Redis reply (bad length)");
        }
    }

    private static Object readBulk(InputStream in, int length) throws IOException {
        if (length < 0) {
            return null;
        }
        if (length > MAX_BULK_LENGTH) {
            throw new IOException("Redis bulk string too large: " + length);
        }
        byte[] bytes = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(bytes, offset, length - offset);
            if (read == -1) {
                throw new IOException("Redis connection closed inside a bulk string");
            }
            offset += read;
        }
        // Bulk string content is followed immediately by CRLF (unlike readLine, the CR has not been consumed yet here)
        if (in.read() != 13) {
            throw new IOException("Malformed Redis reply (expected CR after a bulk string)");
        }
        expectCrLf(in);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static Object readArray(InputStream in, int length) throws IOException {
        if (length < 0) {
            return null;
        }
        if (length > MAX_ARRAY_LENGTH) {
            throw new IOException("Redis array too large: " + length);
        }
        List<Object> items = new ArrayList<>(Math.min(length, 64));
        for (int i = 0; i < length; i++) {
            items.add(read(in));
        }
        return items;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(64);
        int b;
        while ((b = in.read()) != -1 && b != '\r') {
            buffer.write(b);
        }
        if (b == -1) {
            throw new IOException("Redis connection closed inside a reply");
        }
        expectCrLf(in);
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static void expectCrLf(InputStream in) throws IOException {
        int lf = in.read();
        if (lf != '\n') {
            throw new IOException("Malformed Redis reply (expected CRLF)");
        }
    }

    private static void writeLine(ByteArrayOutputStream out, String line) {
        byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
        out.write(bytes, 0, bytes.length);
        out.write('\r');
        out.write('\n');
    }
}
