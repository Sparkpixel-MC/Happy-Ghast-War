package top.sparkpixel.hgw.stats;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * Optional JDBC backend (requirement P5). Not created unless enabled in the {@code stats.jdbc} section of {@code config.yml}.
 * <p>
 * Table schema: one row per player, with match-level fields repeated in each row so external systems can query directly by player.
 * The table creation statement is in {@code docs/sql/create_stats_table.sql}; with {@code auto-create-table: true} the table is created automatically on first open
 * (using portable types). The PostgreSQL JDBC driver is shaded into the plugin jar, so no extra jar is needed on the server.
 * <p>
 * This class's connection parameters come from the config; the password is stored only in the config file and is never written to logs.
 */
public final class JdbcStatsSink implements StatsSink {

    public static final String DEFAULT_TABLE = "hgw_game_results";

    private static final String[] COLUMNS = {
            "game_id", "server", "map", "start_ts", "end_ts", "duration_seconds", "winner_team", "outcome", "end_reason",
            "player_uuid", "player_name", "team", "kills", "deaths", "ghast_damage",
            "resources_mined", "upgrades", "airdrops", "ghast_rides", "play_time_seconds", "player_outcome"
    };

    private final String url;
    private final String user;
    private final String password;
    private final String driverClass;
    private final String table;
    private final boolean autoCreateTable;
    private final Logger logger;
    private boolean tableChecked;

    public JdbcStatsSink(String url, String user, String password, String driverClass, String table,
                         boolean autoCreateTable, Logger logger) {
        this.url = url;
        this.user = user;
        this.password = password;
        this.driverClass = driverClass;
        this.table = sanitizeTable(table == null || table.isBlank() ? DEFAULT_TABLE : table);
        this.autoCreateTable = autoCreateTable;
        this.logger = logger;
    }

    public String getTable() {
        return table;
    }

    @Override
    public String name() {
        return "jdbc";
    }

    @Override
    public void open() throws Exception {
        String resolvedDriver = driverClass;
        if ((resolvedDriver == null || resolvedDriver.isBlank())
                && url != null && url.startsWith("jdbc:postgresql:")) {
            resolvedDriver = "org.postgresql.Driver";
        }
        if (resolvedDriver != null && !resolvedDriver.isBlank()) {
            Class.forName(resolvedDriver);
        }
        try (Connection connection = connect()) {
            if (autoCreateTable) {
                ensureTable(connection);
            } else {
                tableExists(connection);
            }
        }
    }

    @Override
    public void write(GameResult result) throws Exception {
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(insertSql())) {
                int rows = result.getPlayers().isEmpty() ? 1 : result.getPlayers().size();
                for (int i = 0; i < rows; i++) {
                    GameResult.PlayerLine line = result.getPlayers().isEmpty() ? null : result.getPlayers().get(i);
                    bind(statement, result, line);
                    statement.addBatch();
                }
                statement.executeBatch();
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    /**
     * Dry run: write inside a transaction and then roll back, verifying connectivity, table schema, and field bindings without leaving any data behind.
     *
     * @return the number of rows that were rolled back
     */
    public int dryRun(GameResult result) throws Exception {
        try (Connection connection = connect()) {
            if (autoCreateTable) {
                ensureTable(connection);
            }
            connection.setAutoCommit(false);
            int rows;
            try (PreparedStatement statement = connection.prepareStatement(insertSql())) {
                rows = result.getPlayers().isEmpty() ? 1 : result.getPlayers().size();
                for (int i = 0; i < rows; i++) {
                    GameResult.PlayerLine line = result.getPlayers().isEmpty() ? null : result.getPlayers().get(i);
                    bind(statement, result, line);
                    statement.addBatch();
                }
                statement.executeBatch();
            } finally {
                connection.rollback();
            }
            return rows;
        }
    }

    @Override
    public void close() {
        // Uses a one-off connection outside a connection pool, so no release is needed
    }

    private Connection connect() throws SQLException {
        Properties properties = new Properties();
        if (user != null) {
            properties.setProperty("user", user);
        }
        if (password != null) {
            properties.setProperty("password", password);
        }
        properties.setProperty("connectTimeout", "5000");
        properties.setProperty("socketTimeout", "15000");
        return DriverManager.getConnection(url, properties);
    }

    private String insertSql() {
        StringBuilder columns = new StringBuilder();
        StringBuilder marks = new StringBuilder();
        for (String column : COLUMNS) {
            if (!columns.isEmpty()) {
                columns.append(", ");
                marks.append(", ");
            }
            columns.append(column);
            marks.append('?');
        }
        return "INSERT INTO " + table + " (" + columns + ") VALUES (" + marks + ")";
    }

    private void bind(PreparedStatement statement, GameResult result, GameResult.PlayerLine line) throws SQLException {
        int i = 1;
        statement.setString(i++, result.getGameId());
        statement.setString(i++, result.getServer());
        statement.setString(i++, result.getMap());
        statement.setLong(i++, result.getStartTs());
        statement.setLong(i++, result.getEndTs());
        statement.setLong(i++, result.getDurationSeconds());
        statement.setString(i++, result.getWinnerTeam());
        statement.setString(i++, result.getOutcome().name());
        statement.setString(i++, result.getEndReason() == null ? "" : result.getEndReason());
        if (line == null) {
            statement.setString(i++, null);
            statement.setString(i++, null);
            statement.setString(i++, null);
            statement.setInt(i++, 0);
            statement.setInt(i++, 0);
            statement.setDouble(i++, 0);
            statement.setInt(i++, 0);
            statement.setInt(i++, 0);
            statement.setInt(i++, 0);
            statement.setInt(i++, 0);
            statement.setLong(i++, 0);
            statement.setString(i++, result.getOutcome().name());
        } else {
            statement.setString(i++, line.uuid() == null ? null : line.uuid().toString());
            statement.setString(i++, line.name());
            statement.setString(i++, line.team());
            statement.setInt(i++, line.kills());
            statement.setInt(i++, line.deaths());
            statement.setDouble(i++, line.ghastDamage());
            statement.setInt(i++, line.resourcesMined());
            statement.setInt(i++, line.upgrades());
            statement.setInt(i++, line.airdrops());
            statement.setInt(i++, line.ghastRides());
            statement.setLong(i++, line.playTimeSeconds());
            statement.setString(i++, line.outcome().name());
        }
    }

    private void ensureTable(Connection connection) throws SQLException {
        if (tableChecked) {
            return;
        }
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + table + " ("
                    + "game_id VARCHAR(64) NOT NULL, "
                    + "server VARCHAR(64), "
                    + "map VARCHAR(128), "
                    + "start_ts BIGINT NOT NULL, "
                    + "end_ts BIGINT NOT NULL, "
                    + "duration_seconds BIGINT, "
                    + "winner_team VARCHAR(32), "
                    + "outcome VARCHAR(16), "
                    + "end_reason VARCHAR(64), "
                    + "player_uuid VARCHAR(36), "
                    + "player_name VARCHAR(16), "
                    + "team VARCHAR(32), "
                    + "kills INT, "
                    + "deaths INT, "
                    + "ghast_damage DOUBLE, "
                    + "resources_mined INT, "
                    + "upgrades INT, "
                    + "airdrops INT, "
                    + "ghast_rides INT, "
                    + "play_time_seconds BIGINT, "
                    + "player_outcome VARCHAR(16))");
        }
        tableChecked = true;
    }

    private void tableExists(Connection connection) throws SQLException {
        if (tableChecked) {
            return;
        }
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT 1 FROM " + table + " WHERE 1=0")) {
            resultSet.getMetaData().getColumnCount();
        }
        tableChecked = true;
    }

    /** Table names may contain only letters, digits, underscores, and dots to prevent config injection */
    static String sanitizeTable(String raw) {
        if (!raw.matches("[A-Za-z0-9_.]{1,64}")) {
            throw new IllegalArgumentException("Illegal stats.jdbc.table: " + raw);
        }
        return raw;
    }
}
