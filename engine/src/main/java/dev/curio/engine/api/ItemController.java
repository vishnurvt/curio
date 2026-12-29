package dev.curio.engine.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.curio.engine.CurioProperties;
import dev.curio.engine.catalog.Listing;
import dev.curio.engine.catalog.ListingDirectory;
import dev.curio.engine.catalog.ListingSearch;
import dev.curio.engine.catalog.ListingStore;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Finding listings without recommendations. The engine itself doesn't need any of this. */
@RestController
@RequestMapping("/v1")
class ItemController {

    private static final int MOST = 60;
    private static final int LONGEST_SEARCH = 100;
    private static final int STARTERS = 12;
    private static final Pattern CATEGORY = Pattern.compile("[a-z0-9-]{1,80}");

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PageResponse(List<Card> items, String nextCursor) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ItemResponse(@JsonUnwrapped Listing listing, int[] pattern, boolean sold) {}

    /** @param total how many listings match, of which `items` are the first few */
    record SearchResponse(List<Card> items, int total) {}

    /** @param listings how many listings are for sale in the whole shop */
    record StartersResponse(List<Card> items, long listings) {}

    private final ListingStore store;
    private final ListingDirectory listings;
    private final Patterns patterns;
    private final CurioProperties.Shop shop;

    ItemController(ListingStore store, ListingDirectory listings, Patterns patterns, CurioProperties properties) {
        this.store = store;
        this.listings = listings;
        this.patterns = patterns;
        this.shop = properties.shop();
    }

    /** Runs on every pause in typing, so it is answered from memory. */
    @GetMapping("/search")
    SearchResponse search(@RequestParam("q") String text, @RequestParam(defaultValue = "12") int limit) {
        if (limit < 1 || limit > MOST) {
            throw new Problems.BadRequestException("limit must be between 1 and " + MOST + ".");
        }
        if (text.length() > LONGEST_SEARCH) {
            throw new Problems.BadRequestException("That search is too long.");
        }
        ListingSearch.Found found = listings.search(text, limit);
        return new SearchResponse(patterns.cards(found.listings()), found.total());
    }

    /** A few different things to begin with, for somebody who doesn't know what to search for. */
    @GetMapping("/starters")
    StartersResponse starters() {
        return new StartersResponse(patterns.cards(listings.starters(shop.starters(), STARTERS)), listings.available());
    }

    @GetMapping("/items")
    PageResponse page(
            @RequestParam(required = false) String category,
            @RequestParam(defaultValue = "popular") String sort,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "24") int limit) {
        if (limit < 1 || limit > MOST) {
            throw new Problems.BadRequestException("limit must be between 1 and " + MOST + ".");
        }
        if (category != null && !CATEGORY.matcher(category).matches()) {
            throw new Problems.BadRequestException("That isn't a category.");
        }
        ListingStore.Page page = store.page(category, sort(sort), decode(cursor), limit);
        return new PageResponse(patterns.cards(page.listings()), encode(page.next()));
    }

    @GetMapping("/items/{id}")
    ItemResponse item(@PathVariable long id) {
        Listing listing = listings.find(id);
        if (listing == null) {
            throw new Problems.NotFoundException("There is no item " + id + ".");
        }
        return new ItemResponse(listing, patterns.of(List.of(id)).get(id), listings.isSold(id));
    }

    @GetMapping("/categories")
    List<ListingDirectory.Category> categories() {
        return listings.categories();
    }

    private static ListingStore.Sort sort(String name) {
        for (ListingStore.Sort sort : ListingStore.Sort.values()) {
            if (sort.name().toLowerCase(Locale.ROOT).equals(name)) {
                return sort;
            }
        }
        throw new Problems.BadRequestException("sort must be popular, price_low or price_high.");
    }

    private static String encode(ListingStore.Cursor cursor) {
        if (cursor == null) {
            return null;
        }
        String plain = cursor.value() + "|" + cursor.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }

    private static ListingStore.Cursor decode(String cursor) {
        if (cursor == null) {
            return null;
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", 2);
            double value = Double.parseDouble(parts[0]);
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("not a number");
            }
            return new ListingStore.Cursor(value, Long.parseLong(parts[1]));
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException problem) {
            throw new Problems.BadRequestException("That cursor isn't valid.");
        }
    }
}
