package dev.curio.engine.catalog;

import dev.curio.engine.release.ReleaseManager;
import java.io.IOException;
import java.sql.SQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Service;

/** Keeps the in-memory listings and the database in step. */
@Service
public class Catalog {

    private static final Logger log = LoggerFactory.getLogger(Catalog.class);

    private static final int ROWS_AT_ONCE = 5_000;

    private final CatalogImporter importer;
    private final PatientWork patient;
    private final ListingStore store;
    private final ListingDirectory directory;

    public Catalog(
            CatalogImporter importer,
            PatientWork patient,
            ListingStore store,
            ListingDirectory directory,
            ReleaseManager releases) {
        this.importer = importer;
        this.patient = patient;
        this.store = store;
        this.directory = directory;
        importer.importIfChanged();
        readAll();
        // New releases come with new listings, which must be known before anybody is shown one.
        releases.beforeSwitch(this::refresh);
    }

    /** Switching must work without a database, or a bad release couldn't be rolled back during an outage. */
    private void refresh() {
        try {
            if (importer.importIfChanged()) {
                readAll();
            }
        } catch (RuntimeException problem) {
            log.warn("Kept the listings already in memory: {}", problem.getMessage());
        }
    }

    private void readAll() {
        try {
            patient.run(connection -> {
                JdbcTemplate reader = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                reader.setFetchSize(ROWS_AT_ONCE);
                JdbcClient jdbc = JdbcClient.create(reader);
                directory.replace(ListingStore.all(jdbc), ListingStore.sold(jdbc));
                return null;
            });
        } catch (SQLException | IOException problem) {
            throw new IllegalStateException("could not read the listings: " + problem.getMessage(), problem);
        }
        log.info("{} listings in memory", directory.size());
    }

    /** A secondhand listing exists once, so it leaves everybody's recommendations at once. */
    public boolean markSold(long id) {
        if (!store.markSold(id)) {
            return false;
        }
        directory.markSold(id);
        return true;
    }
}
