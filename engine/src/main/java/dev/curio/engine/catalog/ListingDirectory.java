package dev.curio.engine.catalog;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongPredicate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Every listing, held in memory, including those that have left the catalogue: an older release or
 * a visitor's trail may still mention them. Recommendations are turned into names and prices from
 * here, so they keep working when the database is down. Also knows what is popular, which is what
 * visitors get when no model is usable at all.
 */
@Component
public class ListingDirectory {

    private static final int POPULAR_KEPT = 200;
    private static final int POPULAR_PER_CATEGORY = 4;

    public record Category(String slug, String department, String name, long listings) {}

    /**
     * @param popularity recent interest, only used for sorting
     * @param current whether it is in the latest catalogue
     */
    record Entry(Listing listing, float popularity, boolean current) {}

    /** @param categories counts every current listing, sold or not */
    private record Contents(
            long[] ids,
            Listing[] listings,
            List<Listing> popular,
            List<Category> categories,
            Set<Long> retired,
            ListingSearch search) {}

    private volatile Contents contents =
            new Contents(new long[0], new Listing[0], List.of(), List.of(), Set.of(), new ListingSearch(List.of()));
    private final Set<Long> sold = ConcurrentHashMap.newKeySet();

    /** Replaces everything at once. Readers see either the old or the new contents, never a mix. */
    void replace(List<Entry> entries, Set<Long> soldIds) {
        List<Entry> byId = entries.stream()
                .sorted(Comparator.comparingLong(entry -> entry.listing().id()))
                .toList();
        long[] ids = byId.stream().mapToLong(entry -> entry.listing().id()).toArray();
        Listing[] listings = byId.stream().map(Entry::listing).toArray(Listing[]::new);
        Map<String, Integer> perCategory = new HashMap<>();
        List<Listing> popularFirst = entries.stream()
                .filter(Entry::current)
                .sorted(Comparator.<Entry>comparingDouble(entry -> -entry.popularity())
                        .thenComparingLong(entry -> entry.listing().id()))
                .map(Entry::listing)
                .toList();
        List<Listing> popular = popularFirst.stream()
                .filter(listing -> perCategory.merge(listing.categorySlug(), 1, Integer::sum) <= POPULAR_PER_CATEGORY)
                .limit(POPULAR_KEPT)
                .toList();
        Map<String, List<Listing>> bySlug = entries.stream()
                .filter(Entry::current)
                .map(Entry::listing)
                .collect(Collectors.groupingBy(Listing::categorySlug));
        List<Category> categories = bySlug.entrySet().stream()
                .map(entry -> {
                    Listing any = entry.getValue().get(0);
                    return new Category(
                            entry.getKey(),
                            any.department(),
                            any.category(),
                            entry.getValue().size());
                })
                .toList();
        Set<Long> retired = entries.stream()
                .filter(entry -> !entry.current())
                .map(entry -> entry.listing().id())
                .collect(Collectors.toUnmodifiableSet());
        sold.addAll(soldIds);
        contents = new Contents(ids, listings, popular, categories, retired, new ListingSearch(popularFirst));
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

    /** Categories with something for sale, biggest first. */
    public List<Category> categories() {
        Contents now = contents;
        Map<String, Long> soldBySlug = sold.stream()
                .filter(id -> !now.retired.contains(id))
                .map(this::find)
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(Listing::categorySlug, Collectors.counting()));
        return now.categories.stream()
                .map(all -> new Category(
                        all.slug(),
                        all.department(),
                        all.name(),
                        all.listings() - soldBySlug.getOrDefault(all.slug(), 0L)))
                .filter(left -> left.listings() > 0)
                .sorted(Comparator.comparingLong(Category::listings).reversed().thenComparing(Category::slug))
                .toList();
    }

    /** Popular listings that are still for sale, with no more than a few from each category. */
    public List<Listing> popular(int limit, LongPredicate hidden) {
        return contents.popular.stream()
                .filter(listing -> !sold.contains(listing.id()) && !hidden.test(listing.id()))
                .limit(limit)
                .toList();
    }

    /** Current listings that match every word, those with all words in the title first. */
    public ListingSearch.Found search(String text, int limit) {
        return contents.search.find(text, limit, sold);
    }

    /**
     * Listings to begin with: the most popular one for each of these searches, then, if that isn't
     * enough, the most popular in each category.
     */
    public List<Listing> starters(List<String> searches, int limit) {
        Contents now = contents;
        Map<Long, Listing> found = new LinkedHashMap<>();
        for (String text : searches) {
            Listing listing = now.search.mostPopular(text, one -> isPresentable(one) && !found.containsKey(one.id()));
            if (listing != null) {
                found.put(listing.id(), listing);
            }
        }
        Set<String> categories = new HashSet<>();
        for (int i = 0; found.size() < limit && i < now.popular.size(); i++) {
            Listing listing = now.popular.get(i);
            if (isPresentable(listing) && categories.add(listing.categorySlug())) {
                found.putIfAbsent(listing.id(), listing);
            }
        }
        return found.values().stream().limit(limit).toList();
    }

    /** For sale, and with a title that is neither a few letters, nor a paragraph, nor shouted. */
    private boolean isPresentable(Listing listing) {
        String name = listing.name();
        return !sold.contains(listing.id())
                && name.length() >= 12
                && name.length() <= 52
                && !name.equals(name.toUpperCase(Locale.ROOT));
    }

    /** How many listings are for sale. */
    public long available() {
        return categories().stream().mapToLong(Category::listings).sum();
    }

    public int size() {
        return contents.ids.length;
    }
}
