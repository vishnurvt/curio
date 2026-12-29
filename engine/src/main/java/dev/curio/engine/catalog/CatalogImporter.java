package dev.curio.engine.catalog;

import dev.curio.engine.CurioProperties;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Loads releases/catalogue/listings.csv into the database. The same file is never imported twice,
 * and importing again changes rows in place instead of adding copies.
 */
@Component
class CatalogImporter {

    private static final Logger log = LoggerFactory.getLogger(CatalogImporter.class);
    private static final String COLUMNS =
            "id, name, price, department, category, category_slug, subcategory, brand, condition, popularity";

    /** Any constant will do: it stops two engines from importing at the same time. */
    private static final long LOCK = 4_203_118;

    /** Importing takes far longer than the few seconds a request may wait for the database. */
    private static final int IMPORT_LIMIT_MILLIS = 300_000;

    private final DataSource dataSource;
    private final Path file;

    CatalogImporter(DataSource dataSource, CurioProperties properties) {
        this.dataSource = dataSource;
        this.file = properties.releases().folderPath().resolve("catalogue").resolve("listings.csv");
    }

    /** True when something was imported. */
    boolean importIfChanged() {
        if (!Files.isRegularFile(file)) {
            log.warn("No catalogue at {}, using what is already in the database", file);
            return false;
        }
        String fingerprint = fingerprint();
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            int patience = connection.getNetworkTimeout();
            connection.setNetworkTimeout(Runnable::run, IMPORT_LIMIT_MILLIS);
            connection.setAutoCommit(false);
            try {
                statement.execute("SET LOCAL statement_timeout = 0");
                statement.execute("SELECT pg_advisory_xact_lock(" + LOCK + ")");
                if (alreadyImported(connection, fingerprint)) {
                    connection.rollback();
                    return false;
                }
                int rows = load(connection, statement, fingerprint);
                connection.commit();
                log.info("Imported {} listings", rows);
                return true;
            } catch (SQLException | IOException | RuntimeException problem) {
                connection.rollback();
                throw problem;
            } finally {
                connection.setNetworkTimeout(Runnable::run, patience);
            }
        } catch (SQLException problem) {
            throw new IllegalStateException("could not import the catalogue: " + problem.getMessage(), problem);
        } catch (IOException problem) {
            throw new UncheckedIOException("could not read the catalogue", problem);
        }
    }

    private int load(Connection connection, Statement statement, String fingerprint) throws SQLException, IOException {
        statement.execute("CREATE TEMP TABLE incoming (LIKE listing INCLUDING DEFAULTS) ON COMMIT DROP");
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            connection
                    .unwrap(PGConnection.class)
                    .getCopyAPI()
                    .copyIn("COPY incoming (" + COLUMNS + ") FROM STDIN WITH (FORMAT csv, HEADER true)", reader);
        }
        statement.execute("UPDATE listing SET in_catalogue = false WHERE in_catalogue");
        int rows = statement.executeUpdate("INSERT INTO listing (" + COLUMNS + ", in_catalogue) SELECT " + COLUMNS
                + ", true FROM incoming "
                + """
                ON CONFLICT (id) DO UPDATE SET
                    name = excluded.name, price = excluded.price, department = excluded.department,
                    category = excluded.category, category_slug = excluded.category_slug,
                    subcategory = excluded.subcategory, brand = excluded.brand,
                    condition = excluded.condition, popularity = excluded.popularity, in_catalogue = true
                """);
        try (var insert =
                connection.prepareStatement("INSERT INTO catalogue_import (fingerprint, listings) VALUES (?, ?)")) {
            insert.setString(1, fingerprint);
            insert.setInt(2, rows);
            insert.executeUpdate();
        }
        statement.execute("ANALYZE listing");
        return rows;
    }

    /** Only the latest import counts, so switching back to an older file imports it again. */
    private static boolean alreadyImported(Connection connection, String fingerprint) throws SQLException {
        try (var query = connection.prepareStatement(
                        "SELECT fingerprint FROM catalogue_import ORDER BY id DESC LIMIT 1");
                var row = query.executeQuery()) {
            return row.next() && fingerprint.equals(row.getString(1));
        }
    }

    private String fingerprint() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(Files.readAllBytes(file)));
        } catch (IOException problem) {
            throw new UncheckedIOException("could not read the catalogue", problem);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
