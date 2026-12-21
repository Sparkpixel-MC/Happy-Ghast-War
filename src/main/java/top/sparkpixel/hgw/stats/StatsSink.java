package top.sparkpixel.hgw.stats;

/** Statistics storage backend. Implementations must tolerate duplicate writes (idempotent by gameId + playerUuid). */
public interface StatsSink {

    /** Backend name (for logs) */
    String name();

    /** Open the backend; throws on failure, and {@link StatsService} logs it and disables that backend */
    void open() throws Exception;

    /** Write one match record. Throwing means this record was not written and the service will retry it. */
    void write(GameResult result) throws Exception;

    /** Release resources; must not throw */
    void close();
}
