package dev.curio.engine.catalog;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Finds listings by words in their title, brand or category. Every word has to match the start of a
 * word in the listing, so results narrow down while somebody is still typing. Built once and never
 * changed.
 */
public final class ListingSearch {

    private static final Pattern ACCENTS = Pattern.compile("\\p{M}+");
    private static final Pattern NOT_A_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    /** Longer searches are cut off here. Nobody needs more words to find something. */
    private static final int MOST_WORDS = 8;

    /** @param total how many listings match, of which `listings` are the first few */
    public record Found(List<Listing> listings, int total) {

        static final Found NOTHING = new Found(List.of(), 0);
    }

    /** Most popular first, so walking through matches in order gives the most popular ones first. */
    private final Listing[] listings;

    private final Map<Long, Integer> placeOf;

    /** Every word in the catalogue, sorted, so that words with the same beginning are neighbours. */
    private final String[] words;

    /** For each word, where it occurs: 2 * place, plus 1 when it is in the title. */
    private final int[][] uses;

    ListingSearch(List<Listing> mostPopularFirst) {
        listings = mostPopularFirst.toArray(Listing[]::new);
        placeOf = new HashMap<>(2 * listings.length);
        Map<String, Uses> index = new HashMap<>();
        for (int place = 0; place < listings.length; place++) {
            Listing listing = listings[place];
            placeOf.put(listing.id(), place);
            Set<String> title = words(listing.name());
            for (String word : title) {
                index.computeIfAbsent(word, w -> new Uses()).add(2 * place + 1);
            }
            Set<String> rest = new HashSet<>();
            for (String field : Arrays.asList(listing.brand(), listing.category(), listing.subcategory())) {
                rest.addAll(field == null ? Set.of() : words(field));
            }
            rest.removeAll(title);
            for (String word : rest) {
                index.computeIfAbsent(word, w -> new Uses()).add(2 * place);
            }
        }
        words = index.keySet().stream().sorted().toArray(String[]::new);
        uses = Arrays.stream(words).map(word -> index.get(word).trimmed()).toArray(int[][]::new);
    }

    /** Listings with every word in the title come first, and popular ones before others. */
    Found find(String text, int limit, Set<Long> sold) {
        Matches matches = match(text);
        if (matches == null) {
            return Found.NOTHING;
        }
        BitSet left = matches.anywhere;
        for (long id : sold) {
            Integer place = placeOf.get(id);
            if (place != null) {
                left.clear(place);
            }
        }
        int total = left.cardinality();
        BitSet named = matches.inTitle;
        named.and(left);
        List<Listing> found = new ArrayList<>(limit);
        Set<String> titles = new HashSet<>();
        collect(named, limit, found, titles);
        left.andNot(named);
        collect(left, limit, found, titles);
        return new Found(found, total);
    }

    /** Null when nothing matches both the text and the condition. */
    Listing mostPopular(String text, Predicate<Listing> condition) {
        Matches matches = match(text);
        return matches == null
                ? null
                : matches.anywhere.stream()
                        .mapToObj(place -> listings[place])
                        .filter(condition)
                        .findFirst()
                        .orElse(null);
    }

    /** Sellers often list the same thing many times. One of each title is enough. */
    private void collect(BitSet places, int limit, List<Listing> found, Set<String> titles) {
        for (int place = places.nextSetBit(0);
                place >= 0 && found.size() < limit;
                place = places.nextSetBit(place + 1)) {
            if (titles.add(listings[place].name().toLowerCase(Locale.ROOT))) {
                found.add(listings[place]);
            }
        }
    }

    private record Matches(BitSet anywhere, BitSet inTitle) {}

    /** Null when there is no word to look for. */
    private Matches match(String text) {
        Matches all = null;
        for (String word : words(text).stream().limit(MOST_WORDS).toList()) {
            BitSet anywhere = new BitSet(listings.length);
            BitSet inTitle = new BitSet(listings.length);
            int at = Arrays.binarySearch(words, word);
            for (int i = at >= 0 ? at : -at - 1; i < words.length && words[i].startsWith(word); i++) {
                mark(i, anywhere, inTitle);
            }
            if (word.length() > 3 && word.endsWith("s")) {
                // "cameras" should find a camera.
                int singular = Arrays.binarySearch(words, word.substring(0, word.length() - 1));
                if (singular >= 0) {
                    mark(singular, anywhere, inTitle);
                }
            }
            if (all == null) {
                all = new Matches(anywhere, inTitle);
            } else {
                all.anywhere.and(anywhere);
                all.inTitle.and(inTitle);
            }
        }
        return all;
    }

    private void mark(int word, BitSet anywhere, BitSet inTitle) {
        for (int use : uses[word]) {
            anywhere.set(use >>> 1);
            if ((use & 1) == 1) {
                inTitle.set(use >>> 1);
            }
        }
    }

    /** Lower case, without accents. */
    static Set<String> words(String text) {
        String plain = ACCENTS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKD))
                .replaceAll("")
                .toLowerCase(Locale.ROOT);
        Set<String> words = new LinkedHashSet<>(Arrays.asList(NOT_A_WORD.split(plain)));
        words.remove("");
        return words;
    }

    /** A list of numbers without a box around each one. */
    private static final class Uses {

        private int[] values = new int[2];
        private int size;

        void add(int value) {
            if (size == values.length) {
                values = Arrays.copyOf(values, size * 2);
            }
            values[size++] = value;
        }

        int[] trimmed() {
            return Arrays.copyOf(values, size);
        }
    }
}
