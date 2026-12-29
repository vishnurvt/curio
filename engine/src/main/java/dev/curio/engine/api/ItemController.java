package dev.curio.engine.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.curio.engine.catalog.Listing;
import dev.curio.engine.catalog.ListingDirectory;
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

/** Browsing for the demo shop. The engine itself doesn't need any of this. */
@RestController
@RequestMapping("/v1")
class ItemController {

    private static final int MOST = 60;
    private static final Pattern CATEGORY = Pattern.compile("[a-z0-9-]{1,80}");

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PageResponse(List<Listing> items, String nextCursor) {}

    record ItemResponse(@JsonUnwrapped Listing listing, boolean sold) {}

    private final ListingStore store;
    private final ListingDirectory listings;

    ItemController(ListingStore store, ListingDirectory listings) {
        this.store = store;
        this.listings = listings;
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
        return new PageResponse(page.listings(), encode(page.next()));
    }

    @GetMapping("/items/{id}")
    ItemResponse item(@PathVariable long id) {
        Listing listing = listings.find(id);
        if (listing == null) {
            throw new Problems.NotFoundException("There is no item " + id + ".");
        }
        return new ItemResponse(listing, listings.isSold(id));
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
