package dev.curio.engine.catalog;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Every live listing, held in memory. Recommendations are turned into names and prices from here,
 * so they keep working when the database is down. Also knows what is popular, which is what
 * visitors get when no model is usable at all.
 */
@Component
public class ListingDirectory {

    private static final int POPULAR_KEPT = 200;
    private static final int POPULAR_PER_CATEGORY = 4;

    /** @param popularity recent interest, only used for sorting */
    record Entry(Listing listing, float popularity) {}

    private record Contents(long[] ids, Listing[] listings, List<Listing> popular) {}

    private volatile Contents contents = new Contents(new long[0], new Listing[0], List.of());
    private final Set<Long> sold = ConcurrentHashMap.newKeySet();

    /** Replaces everything at once. Readers see either the old or the new contents, never a mix. */
    void replace(List<Entry> entries, Set<Long> soldIds) {
        List<Entry> byId = entries.stream()
                .sorted(Comparator.comparingLong(entry -> entry.listing().id()))
                .toList();
        long[] ids = byId.stream().mapToLong(entry -> entry.listing().id()).toArray();
        Listing[] listings = byId.stream().map(Entry::listing).toArray(Listing[]::new);
        Map<String, Integer> perCategory = new HashMap<>();
        List<Listing> popular = entries.stream()
                .sorted(Comparator.<Entry>comparingDouble(entry -> -entry.popularity())
                        .thenComparingLong(entry -> entry.listing().id()))
                .map(Entry::listing)
                .filter(listing -> perCategory.merge(listing.categorySlug(), 1, Integer::sum) <= POPULAR_PER_CATEGORY)
                .limit(POPULAR_KEPT)
                .toList();
        contents = new Contents(ids, listings, popular);
        sold.addAll(soldIds);
    }

    /** Null when unknown. Sold listings are still found. */
    public Listing find(long id) {
        Contents now = contents;
        int at = Arrays.binarySearch(now.ids, id);
        return at >= 0 ? now.listings[at] : null;
    }

    /** Null when unknown or already sold. */
    public Listing findAvailable(long id) {
        return sold.contains(id) ? null : find(id);
    }

    public boolean isSold(long id) {
        return sold.contains(id);
    }

    void markSold(long id) {
        sold.add(id);
    }

    /** Popular listings that are still for sale, with no more than a few from each category. */
    public List<Listing> popular(int limit) {
        return contents.popular.stream()
                .filter(listing -> !sold.contains(listing.id()))
                .limit(limit)
                .toList();
    }

    public int size() {
        return contents.ids.length;
    }
}
