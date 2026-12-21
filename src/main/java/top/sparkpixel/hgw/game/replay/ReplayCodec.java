package top.sparkpixel.hgw.game.replay;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Match replay file format ({@code .hgwreplay}). Pure logic, no Bukkit dependency.
 * <p>
 * The design goals are "small size, fast reading, detectable corruption":
 * <ul>
 *   <li><b>Stored as sampled frames</b>: every few game ticks, the position, orientation, state, and held item of all tracked objects (players, Ghasts) are recorded;</li>
 *   <li><b>Delta encoding</b>: positions use 1/32-block precision, storing only the displacement relative to that object's previous sample, encoded with ZigZag + varint—
 *       when standing still, each of the three coordinates takes only 1 byte; yaw and pitch take 1 byte each; the held item is recorded only when it changes;</li>
 *   <li><b>Event stream</b>: swings, hurts, damage dealt, and deaths are recorded at the tick they occur, between adjacent frames;</li>
 *   <li><b>Whole-file compression</b>: all content is delta-encoded first, then compressed with DEFLATE; the uncompressed content's CRC32 is stored at the end of the file, and corrupted files are rejected.</li>
 * </ul>
 * File layout: {@code magic "HGWR"(4 bytes) + version(1) + uncompressed length(varint) + compressed length(varint)
 * + compressed content + CRC32(4 bytes)}.
 */
public final class ReplayCodec {

    public static final byte[] MAGIC = {'H', 'G', 'W', 'R'};
    public static final int VERSION = 1;
    /** Upper limit for decompressed content, preventing corrupted or malicious files from exhausting memory */
    public static final int MAX_RAW_BYTES = 256 << 20;
    /** Position precision: 1/32 block */
    static final int POSITION_SCALE = 32;

    public static final String PLAYER = "P";
    public static final String GHAST = "G";

    /** State flags (Pose.flags) */
    public static final int SNEAKING = 1;
    public static final int SPRINTING = 2;
    public static final int GLIDING = 4;
    public static final int SWIMMING = 8;
    public static final int ON_GROUND = 16;
    /** Encoding only: this frame records absolute coordinates */
    static final int ABSOLUTE = 32;
    /** Encoding only: the held item changes after this frame */
    static final int ITEM_CHANGED = 64;

    /** Event types */
    public static final int SWING = 1;
    public static final int HURT = 2;
    public static final int DEATH = 3;
    public static final int DAMAGE_DEALT = 4;

    private static final int MAX_BYTES = 64 * 1024 * 1024;
    private static final int MAX_ITEMS = 1 << 20;

    private ReplayCodec() {
    }

    /** A tracked object: a player (with UUID, usable to show its skin) or a Ghast */
    public record Entity(String kind, UUID uuid, String name, String team) {
    }

    /**
     * The state of an object in a given frame.
     *
     * @param flags state flags (a combination of SNEAKING … ON_GROUND)
     * @param item  material name of the held item; {@code null} means empty-handed
     */
    public record Pose(int flags, double x, double y, double z, float yaw, float pitch, String item) {
        public boolean has(int flag) {
            return (flags & flag) != 0;
        }
    }

    // ------------------------------------------------------------------
    // Encoding
    // ------------------------------------------------------------------

    /** The recorded content of one match. All methods are called only on the main thread (while recording); {@link #encode} turns it into savable bytes. */
    public static final class Encoder {
        private final List<Entity> entities = new ArrayList<>();
        private final List<Pose[]> frames = new ArrayList<>();
        private final List<int[]> events = new ArrayList<>();
        private final List<String> items = new ArrayList<>();

        /** Get an object's index; registers it on first appearance */
        public int entity(String kind, UUID uuid, String name, String team) {
            for (int i = 0; i < entities.size(); i++) {
                Entity known = entities.get(i);
                if (Objects.equals(known.uuid(), uuid) && (uuid != null || Objects.equals(known.name(), name))) {
                    return i;
                }
            }
            entities.add(new Entity(kind, uuid, name == null ? "" : name, team == null ? "" : team));
            return entities.size() - 1;
        }

        public int entityCount() {
            return entities.size();
        }

        /**
         * Record a frame.
         *
         * @param poses states arranged by object index; the array may be shorter than the total object count, and missing or null entries mean "not present in this frame"
         */
        public void frame(Pose[] poses) {
            Pose[] frame = new Pose[entities.size()];
            if (poses != null) {
                System.arraycopy(poses, 0, frame, 0, Math.min(poses.length, frame.length));
            }
            frames.add(frame);
        }

        public int frameCount() {
            return frames.size();
        }

        /** Record an event */
        public void event(int tick, int type, int entityIndex, int value) {
            if (entityIndex >= 0 && entityIndex < entities.size()) {
                events.add(new int[]{Math.max(0, tick), type, entityIndex, value});
            }
        }

        public int eventCount() {
            return events.size();
        }

        /**
         * Encode into savable bytes.
         *
         * @param sampleIntervalTicks sampling interval (game ticks); frame n corresponds to tick n × this interval
         */
        public byte[] encode(String gameId, String arena, String world, String server, long startTs, int sampleIntervalTicks) {
            if (sampleIntervalTicks <= 0) {
                throw new IllegalArgumentException("sample interval must be positive");
            }
            int interval = sampleIntervalTicks;
            // Sort events by tick; events are written after frame n covering "after the previous frame up to this frame"
            List<int[]> sorted = new ArrayList<>(events);
            sorted.sort(Comparator.comparingInt(e -> e[0]));
            // After each frame, write the events from after the previous frame up to this frame; all events after the last frame also go into the last frame
            int[] counts = new int[frames.size()];
            for (int[] event : sorted) {
                int frame = Math.min(frames.size() - 1, (event[0] + interval - 1) / interval);
                if (frame >= 0) {
                    counts[frame]++;
                }
            }

            Bytes out = new Bytes();
            writeText(out, gameId);
            writeText(out, arena);
            writeText(out, world);
            writeText(out, server);
            writeZigZag(out, startTs);
            writeVarint(out, interval);
            writeVarint(out, entities.size());
            for (Entity entity : entities) {
                writeText(out, entity.kind());
                writeText(out, entity.uuid() == null ? "" : entity.uuid().toString());
                writeText(out, entity.name());
                writeText(out, entity.team());
            }
            writeVarint(out, frames.size());

            Pose[] last = new Pose[entities.size()];
            int eventIndex = 0;
            for (int f = 0; f < frames.size(); f++) {
                Pose[] frame = frames.get(f);
                int present = 0;
                for (Pose pose : frame) {
                    if (pose != null) {
                        present++;
                    }
                }
                writeVarint(out, present);
                int previous = -1;
                for (int i = 0; i < frame.length; i++) {
                    if (frame[i] != null) {
                        writeVarint(out, i - previous);
                        previous = i;
                    }
                }
                for (int i = 0; i < frame.length; i++) {
                    Pose pose = frame[i];
                    if (pose != null) {
                        writePose(out, pose, last[i]);
                        last[i] = pose;
                    }
                }
                // Events belonging to this frame (between frame start and frame end, plus all events after the last frame)
                int frameStart = Math.max(0, (f - 1) * interval);
                int limit = f * interval;
                writeVarint(out, counts[f]);
                for (int written = 0; written < counts[f]; eventIndex++) {
                    int[] event = sorted.get(eventIndex);
                    if (event[0] > limit) {
                        break;
                    }
                    writeVarint(out, event[0] - frameStart);
                    writeVarint(out, event[1]);
                    writeVarint(out, event[2]);
                    writeZigZag(out, event[3]);
                    written++;
                }
            }
            return wrap(out.toByteArray());
        }
    }

    // ------------------------------------------------------------------
    // File container
    // ------------------------------------------------------------------

    static byte[] wrap(byte[] raw) {
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        deflater.setInput(raw);
        deflater.finish();
        byte[] buffer = new byte[Math.max(1024, raw.length / 2 + 64)];
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        while (!deflater.finished()) {
            int count = deflater.deflate(buffer);
            compressed.write(buffer, 0, count);
        }
        deflater.end();
        byte[] body = compressed.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(raw);

        Bytes out = new Bytes();
        out.write(MAGIC);
        out.write(VERSION);
        writeVarint(out, raw.length);
        writeVarint(out, body.length);
        out.write(body);
        long value = crc.getValue();
        for (int shift = 24; shift >= 0; shift -= 8) {
            out.write((int) (value >>> shift) & 0xFF);
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // Decoding
    // ------------------------------------------------------------------

    /** Thrown when reading fails; the message explains the reason and contains no file content */
    public static final class ReplayFormatException extends IOException {
        public ReplayFormatException(String message) {
            super(message);
        }

        ReplayFormatException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** A decoded match replay; immutable and safe to share among multiple viewers */
    public static final class Replay {
        private final String gameId;
        private final String arena;
        private final String world;
        private final String server;
        private final long startTs;
        private final int sampleIntervalTicks;
        private final List<Entity> entities;
        private final Pose[][] frames;
        private final List<int[]> events;

        private Replay(String gameId, String arena, String world, String server, long startTs, int sampleIntervalTicks,
                      List<Entity> entities, Pose[][] frames, List<int[]> events) {
            this.gameId = gameId;
            this.arena = arena;
            this.world = world;
            this.server = server;
            this.startTs = startTs;
            this.sampleIntervalTicks = sampleIntervalTicks;
            this.entities = List.copyOf(entities);
            this.frames = frames;
            this.events = List.copyOf(events);
        }

        public String gameId() {
            return gameId;
        }

        public String arena() {
            return arena;
        }

        /** Name of the arena world where the recording took place */
        public String world() {
            return world;
        }

        public String server() {
            return server;
        }

        public long startTs() {
            return startTs;
        }

        public int sampleIntervalTicks() {
            return sampleIntervalTicks;
        }

        public List<Entity> entities() {
            return entities;
        }

        public int frameCount() {
            return frames.length;
        }

        /** Total replay duration (game ticks) */
        public int durationTicks() {
            return frames.length * sampleIntervalTicks;
        }

        /** The state of an object in a given frame; returns null if it is not present in that frame */
        public Pose pose(int frame, int entityIndex) {
            if (frame < 0 || frame >= frames.length || entityIndex < 0 || entityIndex >= frames[frame].length) {
                return null;
            }
            return frames[frame][entityIndex];
        }

        /** All events, sorted by tick. Each entry is {@code {tick, type, entityIndex, value}} */
        public List<int[]> events() {
            return events;
        }

        /**
         * Events between two moments ({@code fromTick} exclusive, {@code toTick} inclusive). Used to trigger events tick by tick during playback.
         */
        public List<int[]> eventsBetween(int fromTick, int toTick) {
            List<int[]> result = new ArrayList<>();
            for (int[] event : events) {
                if (event[0] > fromTick && event[0] <= toTick) {
                    result.add(event);
                } else if (event[0] > toTick) {
                    break;
                }
            }
            return result;
        }
    }

    public static Replay decode(byte[] file) throws IOException {
        if (file == null || file.length < MAGIC.length + 9) {
            throw new ReplayFormatException("file is too short");
        }
        Bytes in = new Bytes(file);
        for (byte magic : MAGIC) {
            if (in.readByte() != (magic & 0xFF)) {
                throw new ReplayFormatException("not a replay file");
            }
        }
        int version = in.readByte();
        if (version != VERSION) {
            throw new ReplayFormatException("unsupported replay version " + version);
        }
        int rawLength = in.varint();
        int compressedLength = in.varint();
        if (rawLength <= 0 || rawLength > MAX_RAW_BYTES || compressedLength <= 0
                || in.position() + compressedLength + 4 > file.length) {
            throw new ReplayFormatException("corrupt replay lengths");
        }
        byte[] compressed = new byte[compressedLength];
        in.bytes(compressed, 0, compressedLength);
        long storedCrc = in.int32() & 0xFFFFFFFFL;
        byte[] raw = inflate(compressed, rawLength);
        CRC32 crc = new CRC32();
        crc.update(raw);
        if (crc.getValue() != storedCrc) {
            throw new ReplayFormatException("checksum mismatch");
        }
        return parse(new Bytes(raw));
    }

    private static byte[] inflate(byte[] compressed, int expected) throws IOException {
        Inflater inflater = new Inflater();
        inflater.setInput(compressed);
        byte[] raw = new byte[expected];
        int offset = 0;
        try {
            while (!inflater.finished()) {
                int count = inflater.inflate(raw, offset, raw.length - offset);
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break;
                }
                offset += count;
            }
        } catch (DataFormatException e) {
            throw new ReplayFormatException("compressed data is damaged");
        } finally {
            inflater.end();
        }
        if (offset != expected) {
            throw new ReplayFormatException("decompressed length mismatch");
        }
        return raw;
    }

    private static Replay parse(Bytes in) throws IOException {
        try {
            String gameId = readText(in);
            String arena = readText(in);
            String world = readText(in);
            String server = readText(in);
            long startTs = readZigZag(in);
            int interval = in.varint();
            int entityCount = in.varint();
            if (interval <= 0 || entityCount < 0 || entityCount > MAX_ITEMS) {
                throw new ReplayFormatException("corrupt replay header");
            }
            List<Entity> entities = new ArrayList<>(entityCount);
            for (int i = 0; i < entityCount; i++) {
                String kind = readText(in);
                String uuidText = readText(in);
                entities.add(new Entity(kind, uuidText.isEmpty() ? null : UUID.fromString(uuidText), readText(in), readText(in)));
            }
            int frameCount = in.varint();
            if (frameCount < 0 || frameCount > MAX_ITEMS) {
                throw new ReplayFormatException("corrupt replay frame count");
            }
            Pose[][] frames = new Pose[frameCount][];
            List<int[]> events = new ArrayList<>();
            // Displacement is relative to "the frame where this object was last present", not to the previous frame
            Pose[] last = new Pose[entityCount];
            for (int f = 0; f < frameCount; f++) {
                int count = in.varint();
                if (count > entityCount) {
                    throw new ReplayFormatException("corrupt replay frame");
                }
                Pose[] frame = new Pose[entityCount];
                // Matches encoding order: first read all present indices consecutively, then read their states in order
                int[] present = new int[count];
                int previous = -1;
                for (int i = 0; i < count; i++) {
                    previous += in.varint();
                    if (previous >= entityCount) {
                        throw new ReplayFormatException("corrupt replay frame");
                    }
                    present[i] = previous;
                }
                for (int index : present) {
                    frame[index] = readPose(in, last[index]);
                    last[index] = frame[index];
                }
                frames[f] = frame;
                int frameStart = Math.max(0, (f - 1) * interval);
                int eventCount = in.varint();
                for (int i = 0; i < eventCount; i++) {
                    int tick = frameStart + in.varint();
                    int type = in.varint();
                    int entity = in.varint();
                    int value = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, readZigZag(in)));
                    if (entity >= entityCount) {
                        continue;
                    }
                    events.add(new int[]{tick, type, entity, value});
                }
            }
            return new Replay(gameId, arena, world, server, startTs, interval, entities, frames, events);
        } catch (RuntimeException e) {
            throw new ReplayFormatException("corrupt replay data: " + e, e);
        }
    }

    // ------------------------------------------------------------------
    // Primitive encoding
    // ------------------------------------------------------------------

    private static void writePose(Bytes out, Pose pose, Pose previous) {
        boolean absolute = previous == null;
        int flags = pose.flags() & 0x1F;
        if (absolute) {
            flags |= ABSOLUTE;
        }
        boolean itemChanged = absolute || !Objects.equals(previous.item(), pose.item());
        if (itemChanged) {
            flags |= ITEM_CHANGED;
        }
        out.write(flags);
        if (absolute) {
            writeZigZag(out, Math.round(pose.x() * POSITION_SCALE));
            writeZigZag(out, Math.round(pose.y() * POSITION_SCALE));
            writeZigZag(out, Math.round(pose.z() * POSITION_SCALE));
        } else {
            writeZigZag(out, Math.round(pose.x() * POSITION_SCALE) - Math.round(previous.x() * POSITION_SCALE));
            writeZigZag(out, Math.round(pose.y() * POSITION_SCALE) - Math.round(previous.y() * POSITION_SCALE));
            writeZigZag(out, Math.round(pose.z() * POSITION_SCALE) - Math.round(previous.z() * POSITION_SCALE));
        }
        out.write(yawByte(pose.yaw()));
        out.write(pitchByte(pose.pitch()));
        if (itemChanged) {
            writeText(out, pose.item() == null ? "" : pose.item());
        }
    }

    private static Pose readPose(Bytes in, Pose previous) throws IOException {
        int flags = in.readByte();
        boolean absolute = (flags & ABSOLUTE) != 0;
        boolean itemChanged = (flags & ITEM_CHANGED) != 0;
        int state = flags & 0x1F;
        long x;
        long y;
        long z;
        if (absolute) {
            x = readZigZag(in);
            y = readZigZag(in);
            z = readZigZag(in);
        } else {
            x = Math.round(previous.x() * POSITION_SCALE) + readZigZag(in);
            y = Math.round(previous.y() * POSITION_SCALE) + readZigZag(in);
            z = Math.round(previous.z() * POSITION_SCALE) + readZigZag(in);
        }
        float yaw = (in.readByte() & 0xFF) * 360f / 256f;
        float pitch = (in.readByte() & 0xFF) * 180f / 255f - 90f;
        String item;
        if (itemChanged) {
            String text = readText(in);
            item = text.isEmpty() ? null : text;
        } else {
            item = previous == null ? null : previous.item();
        }
        return new Pose(state, x / (double) POSITION_SCALE, y / (double) POSITION_SCALE, z / (double) POSITION_SCALE,
                yaw, pitch, item);
    }

    static int yawByte(float yaw) {
        float normalized = yaw % 360f;
        if (normalized < 0) {
            normalized += 360f;
        }
        return Math.round(normalized * 256f / 360f) & 0xFF;
    }

    static int pitchByte(float pitch) {
        float clamped = Math.max(-90f, Math.min(90f, pitch));
        return Math.round((clamped + 90f) * 255f / 180f) & 0xFF;
    }

    private static void writeText(Bytes out, String text) {
        byte[] bytes = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        writeVarint(out, bytes.length);
        out.write(bytes);
    }

    private static String readText(Bytes in) throws IOException {
        int length = in.varint();
        if (length < 0 || length > MAX_BYTES) {
            throw new ReplayFormatException("corrupt text length");
        }
        byte[] bytes = new byte[length];
        in.bytes(bytes, 0, length);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void writeVarint(Bytes out, int value) {
        if (value < 0) {
            throw new IllegalArgumentException("negative varint");
        }
        while (value > 0x7F) {
            out.write((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.write(value);
    }

    private static void writeZigZag(Bytes out, long value) {
        long zigzag = (value << 1) ^ (value >> 63);
        while (zigzag > 0x7F) {
            out.write(((int) zigzag & 0x7F) | 0x80);
            zigzag >>>= 7;
        }
        out.write((int) zigzag);
    }

    private static long readZigZag(Bytes in) throws IOException {
        long result = 0;
        int shift = 0;
        while (true) {
            int b = in.readByte();
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                break;
            }
            shift += 7;
            if (shift > 63) {
                throw new ReplayFormatException("varint is too long");
            }
        }
        return (result >>> 1) ^ -(result & 1);
    }

    /** Read/write buffer with a position cursor */
    private static final class Bytes {
        private byte[] data;
        private int position;
        private int limit;

        Bytes() {
            data = new byte[4096];
        }

        Bytes(byte[] data) {
            this.data = data;
            limit = data.length;
        }

        int position() {
            return position;
        }

        void write(int value) {
            if (position == data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            data[position++] = (byte) value;
        }

        void write(byte[] values) {
            for (byte value : values) {
                write(value & 0xFF);
            }
        }

        int readByte() throws IOException {
            if (position >= limit) {
                throw new ReplayFormatException("unexpected end of replay data");
            }
            return data[position++] & 0xFF;
        }

        void bytes(byte[] target, int offset, int length) throws IOException {
            if (length < 0 || position + length > limit) {
                throw new ReplayFormatException("unexpected end of replay data");
            }
            System.arraycopy(data, position, target, offset, length);
            position += length;
        }

        int int32() throws IOException {
            return (readByte() << 24) | (readByte() << 16) | (readByte() << 8) | readByte();
        }

        int varint() throws IOException {
            int result = 0;
            int shift = 0;
            while (true) {
                int b = readByte();
                result |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    return result;
                }
                shift += 7;
                if (shift > 31) {
                    throw new ReplayFormatException("varint is too long");
                }
            }
        }

        byte[] toByteArray() {
            return Arrays.copyOf(data, position);
        }
    }
}
