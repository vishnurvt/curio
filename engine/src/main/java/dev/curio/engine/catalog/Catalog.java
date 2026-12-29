package dev.curio.engine.catalog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Keeps the in-memory listings and the database in step. */
@Service
public class Catalog {

    private static final Logger log = LoggerFactory.getLogger(Catalog.class);

    private final ListingStore store;
    private final ListingDirectory directory;

    public Catalog(CatalogImporter importer, ListingStore store, ListingDirectory directory) {
        this.store = store;
        this.directory = directory;
        importer.importIfChanged();
        directory.replace(store.all(), store.sold());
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
