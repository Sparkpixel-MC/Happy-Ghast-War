package top.sparkpixel.hgw.game.replay;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplayCodecTest {

    private static ReplayCodec.Pose pose(double x, double y, double z, float yaw, float pitch, String item) {
        return new ReplayCodec.Pose(ReplayCodec.ON_GROUND, x, y, z, yaw, pitch, item);
    }

    private static ReplayCodec.Replay roundTrip(ReplayCodec.Encoder encoder, int interval) {
        byte[] file = encoder.encode("game-1", "Example", "example", "lobby-1", 1_700_000_000_000L, interval);
        try {
            return ReplayCodec.decode(file);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void roundTripKeepsHeaderEntitiesMotionAndEvents() {
        ReplayCodec.Encoder encoder = new ReplayCodec.Encoder();
        UUID alice = UUID.randomUUID();
        int a = encoder.entity(ReplayCodec.PLAYER, alice, "Alice", "RED");
        int b = encoder.entity(ReplayCodec.PLAYER, UUID.randomUUID(), "Bob", "BLUE");
        int g = encoder.entity(ReplayCodec.GHAST, null, "red-ghast", "RED");
        assertEquals(a, encoder.entity(ReplayCodec.PLAYER, alice, "Alice", "RED"), "the same uuid keeps its index");

        encoder.frame(new ReplayCodec.Pose[]{pose(10, 64, 10, 90f, 0f, "IRON_SWORD"),
                pose(-20.5, 70, -4, 180f, -30f, null), pose(12, 70, 12, 0f, 0f, null)});
        encoder.frame(new ReplayCodec.Pose[]{pose(10.25, 64, 10.5, 95f, 0f, "IRON_SWORD"),
                null, pose(12.5, 71, 12.5, 10f, 0f, null)});
        encoder.event(3, ReplayCodec.DAMAGE_DEALT, a, 7);
        encoder.event(4, ReplayCodec.HURT, g, 7);
        encoder.frame(new ReplayCodec.Pose[]{pose(11, 64, 11, 100f, 5f, "BOW"),
                pose(200, 64, 200, 0f, 0f, "IRON_SWORD"), pose(13, 72, 13, 20f, 0f, null)});
        encoder.event(7, ReplayCodec.DEATH, g, 0);

        ReplayCodec.Replay replay = roundTrip(encoder, 4);
        assertEquals("game-1", replay.gameId());
        assertEquals("example", replay.world());
        assertEquals(1_700_000_000_000L, replay.startTs());
        assertEquals(4, replay.sampleIntervalTicks());
        assertEquals(12, replay.durationTicks());
        assertEquals(3, replay.entities().size());
        assertEquals(alice, replay.entities().get(0).uuid());
        assertEquals("red-ghast", replay.entities().get(2).name());
        assertNull(replay.entities().get(2).uuid());

        // In frame 2 Bob is absent; when he returns in frame 3 the position is encoded relative to his "last present" position, and must still be restored to absolute coordinates
        assertNull(replay.pose(1, b));
        assertEquals(200, replay.pose(2, b).x(), 0.02);
        assertEquals("IRON_SWORD", replay.pose(2, b).item());
        assertEquals(10.25, replay.pose(1, a).x(), 0.02);
        assertEquals("BOW", replay.pose(2, a).item(), "a changed item is stored and restored");
        assertEquals("IRON_SWORD", replay.pose(1, a).item(), "an unchanged item carries over");
        assertEquals(95f, replay.pose(1, a).yaw(), 1.5f);
        assertEquals(-30f, replay.pose(0, b).pitch(), 1f);
        assertTrue(replay.pose(0, a).has(ReplayCodec.ON_GROUND));

        List<int[]> events = replay.events();
        assertEquals(3, events.size());
        assertArrayEquals(new int[]{3, ReplayCodec.DAMAGE_DEALT, 0, 7}, events.get(0));
        assertArrayEquals(new int[]{4, ReplayCodec.HURT, 2, 7}, events.get(1));
        assertArrayEquals(new int[]{7, ReplayCodec.DEATH, 2, 0}, events.get(2));
        assertEquals(2, replay.eventsBetween(0, 4).size(), "events are placed after the frame they belong to");
        assertEquals(1, replay.eventsBetween(4, 12).size());
        assertEquals(0, replay.eventsBetween(7, 12).size());
        assertNull(replay.pose(99, 0));
    }

    @Test
    void stillEntitiesCostAboutFiveBytesPerSample() {
        ReplayCodec.Encoder encoder = new ReplayCodec.Encoder();
        for (int i = 0; i < 24; i++) {
            encoder.entity(ReplayCodec.PLAYER, new UUID(0, i), "p" + i, "RED");
        }
        ReplayCodec.Pose[] still = new ReplayCodec.Pose[24];
        for (int i = 0; i < 24; i++) {
            still[i] = pose(i, 64, 0, 0f, 0f, "IRON_SWORD");
        }
        for (int frame = 0; frame < 200; frame++) {
            encoder.frame(still);
        }
        byte[] file = encoder.encode("g", "a", "w", "s", 0, 2);
        // 24 players × 200 frames: per frame 1 byte present count + 24 ids + 6 bytes per person (state, 3 zero deltas, yaw, pitch)
        long samples = 24L * 200;
        assertTrue(file.length < samples * 7, "still players should stay under 7 bytes per sample: " + file.length);
    }

    @Test
    void walkingPlayersStayCompact() {
        ReplayCodec.Encoder encoder = new ReplayCodec.Encoder();
        for (int i = 0; i < 24; i++) {
            encoder.entity(ReplayCodec.PLAYER, new UUID(1, i), "p" + i, "BLUE");
        }
        Random random = new Random(7);
        double[] x = new double[24];
        double[] z = new double[24];
        for (int frame = 0; frame < 300; frame++) {
            ReplayCodec.Pose[] poses = new ReplayCodec.Pose[24];
            for (int i = 0; i < 24; i++) {
                x[i] += (random.nextDouble() - 0.5) * 0.6;
                z[i] += (random.nextDouble() - 0.5) * 0.6;
                poses[i] = pose(x[i], 64, z[i], random.nextFloat() * 360f, 0f, "IRON_SWORD");
            }
            encoder.frame(poses);
        }
        byte[] file = encoder.encode("g", "a", "w", "s", 0, 2);
        long samples = 24L * 300;
        // About 10 samples per second, under 14 bytes per person: a 20-minute match with 24 players is within about 4 MB
        assertTrue(file.length < samples * 14, "moving players should stay under 14 bytes per sample: " + file.length);
    }

    @Test
    void damagedFilesAreRejected() throws IOException {
        ReplayCodec.Encoder encoder = new ReplayCodec.Encoder();
        encoder.entity(ReplayCodec.PLAYER, new UUID(2, 2), "p", "RED");
        encoder.frame(new ReplayCodec.Pose[]{pose(1, 64, 1, 0f, 0f, null)});
        encoder.frame(new ReplayCodec.Pose[]{pose(1.5, 64, 1, 0f, 0f, null)});
        byte[] file = encoder.encode("g", "a", "w", "s", 0, 2);
        assertNotNull(ReplayCodec.decode(file));

        byte[] flipped = file.clone();
        flipped[flipped.length - 1] ^= 0x01;
        assertThrows(ReplayCodec.ReplayFormatException.class, () -> ReplayCodec.decode(flipped), "checksum mismatch");

        byte[] cut = new byte[file.length - 5];
        System.arraycopy(file, 0, cut, 0, cut.length);
        assertThrows(IOException.class, () -> ReplayCodec.decode(cut));

        byte[] notReplay = "not a replay at all..........".getBytes(StandardCharsets.US_ASCII);
        assertThrows(ReplayCodec.ReplayFormatException.class, () -> ReplayCodec.decode(notReplay));
    }

    @Test
    void rotationWrapsAround() {
        assertEquals(0, ReplayCodec.yawByte(0f));
        assertEquals(0, ReplayCodec.yawByte(360f));
        assertEquals(128, ReplayCodec.yawByte(180f));
        assertEquals(255, ReplayCodec.yawByte(-1f), "-1 degree is just below 360");
        assertEquals(0, ReplayCodec.pitchByte(-90f));
        assertEquals(255, ReplayCodec.pitchByte(90f));
        assertEquals(128, ReplayCodec.pitchByte(0f));
    }
}
