package top.sparkpixel.hgw.stats.redis;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RespCodecTest {

    private static Object reply(String text) throws IOException {
        return RespCodec.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void commandsAreEncodedAsArraysOfBulkStrings() {
        byte[] encoded = RespCodec.encode("HINCRBY", "hgw:stats:player:1", "kills", "3");
        assertEquals("*4\r\n$7\r\nHINCRBY\r\n$18\r\nhgw:stats:player:1\r\n$5\r\nkills\r\n$1\r\n3\r\n",
                new String(encoded, StandardCharsets.US_ASCII));
        // Byte length of non-ASCII text must be computed as UTF-8 bytes, not character count
        byte[] utf8 = RespCodec.encode("SET", "k", "玩家");
        assertEquals("*3\r\n$3\r\nSET\r\n$1\r\nk\r\n$6\r\n玩家\r\n", new String(utf8, StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> RespCodec.encode());
        assertThrows(IllegalArgumentException.class, () -> RespCodec.encode("PING", null));
    }

    @Test
    void everyReplyTypeIsDecoded() throws IOException {
        assertEquals("PONG", reply("+PONG\r\n"));
        assertEquals(1L, reply(":1\r\n"));
        assertEquals("value", reply("$5\r\nvalue\r\n"));
        assertEquals("", reply("$0\r\n\r\n"));
        assertNull(reply("$-1\r\n"));
        assertNull(reply("*-1\r\n"));
        assertEquals(List.of(), reply("*0\r\n"));
        List<?> array = (List<?>) reply("*3\r\n$5\r\nfield\r\n$2\r\n12\r\n:7\r\n");
        assertEquals(List.of("field", "12", 7L), array);
        List<?> nested = (List<?>) reply("*2\r\n*1\r\n$1\r\na\r\n$-1\r\n");
        assertEquals(java.util.Arrays.asList(List.of("a"), null), nested);
    }

    @Test
    void errorsAndTruncationSurfaceAsExceptions() {
        assertThrows(RespCodec.RespError.class, () -> reply("-ERR unknown command\r\n"));
        assertThrows(RespCodec.RespError.class, () -> reply("-WRONGPASS invalid username-password pair\r\n"));
        assertThrows(IOException.class, () -> reply("$5\r\nabc"), "bulk string shorter than its length");
        assertThrows(IOException.class, () -> reply("$3\r\nabcX"), "missing CRLF after the bulk string");
        assertThrows(IOException.class, () -> reply("*2\r\n$1\r\na\r\n"), "array with a missing element");
        assertThrows(IOException.class, () -> reply("$abc\r\n"), "non-numeric length");
        assertThrows(IOException.class, () -> RespCodec.read(new ByteArrayInputStream(new byte[0])), "empty stream");
        assertThrows(IOException.class, () -> reply("!3\r\nabc\r\n"), "unknown reply type");
    }

    @Test
    void fragmentedDeliveryIsHandled() throws IOException {
        byte[] payload = "*2\r\n$6\r\n玩家\r\n:7\r\n".getBytes(StandardCharsets.UTF_8);
        InputStream in = new ByteArrayInputStream(payload) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
                // Simulate the network: deliver only 1 byte at a time
                return super.read(b, off, Math.min(len, 1));
            }
        };
        Object value = RespCodec.read(in);
        assertEquals(List.of("玩家", 7L), value);
    }
}
