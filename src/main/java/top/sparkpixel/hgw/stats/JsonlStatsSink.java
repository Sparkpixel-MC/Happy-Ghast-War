package top.sparkpixel.hgw.stats;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Append-only JSON Lines file writer (default backend, and also the compensating log when JDBC fails).
 * <p>
 * Path: {@code <dir>/games-yyyy-MM.jsonl}, one {@link GameResult} per line.
 */
public final class JsonlStatsSink implements StatsSink {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    private final Path dir;
    private final Object lock = new Object();

    public JsonlStatsSink(Path dir) {
        this.dir = dir;
    }

    @Override
    public String name() {
        return "jsonl";
    }

    @Override
    public void open() throws IOException {
        Files.createDirectories(dir);
    }

    public Path currentFile() {
        return dir.resolve("games-" + LocalDate.now().format(MONTH) + ".jsonl");
    }

    @Override
    public void write(GameResult result) throws IOException {
        synchronized (lock) {
            Files.writeString(currentFile(), result.toJson() + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    /** Read all records from a file (for replay and self-tests). Corrupt lines are skipped and counted. */
    public List<GameResult> readAll(Path file) throws IOException {
        List<GameResult> results = new ArrayList<>();
        if (!Files.exists(file)) {
            return results;
        }
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            try {
                results.add(GameResult.fromJson(line));
            } catch (RuntimeException ignored) {
                // Corrupt lines are excluded from replay
            }
        }
        return results;
    }

    public void append(Path file, GameResult result) throws IOException {
        synchronized (lock) {
            Files.writeString(file, result.toJson() + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    public void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The JSONL backend holds no resources */
    @Override
    public void close() {
    }

    /** Number of lines in the file (for self-tests) */
    public long countLines(Path file) throws IOException {
        if (!Files.exists(file)) {
            return 0;
        }
        try (var stream = Files.lines(file, StandardCharsets.UTF_8)) {
            return stream.filter(line -> !line.isBlank()).count();
        }
    }
}
