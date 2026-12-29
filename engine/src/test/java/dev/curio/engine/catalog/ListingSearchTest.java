package dev.curio.engine.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ListingSearchTest {

    private static final int ENOUGH = 10;

    /** Most popular first. The id is the place in the list. */
    private final ListingSearch search = new ListingSearch(listings(
            "Leather strap|Yashica|Cameras",
            "Yashica Mat 124G|Yashica|Cameras",
            "Pokémon card, Charizard|Pokémon|Trading Cards",
            "Camera bag|Lowepro|Bags",
            "Glasgow tea towel||Kitchen",
            "Wine glass set||Kitchen",
            "camera BAG||Bags",
            "ウルトラマン figure||Toys"));

    @ParameterizedTest
    @CsvSource({
        "yashica, 1 0", // the title counts for more than being popular
        "yash mat, 1",
        "mat yash, 1",
        "pokemon, 2",
        "POKÉMON charizard!, 2",
        "cameras, 3 0 1",
        "camera, 3 0 1",
        "glass, 5",
        "kitchen glas, 4 5",
        "ウルトラ, 7",
        "124g, 1"
    })
    void findsListingsByTheStartOfEveryWord(String text, String expected) {
        assertThat(ids(search.find(text, ENOUGH, Set.of())))
                .containsExactlyElementsOf(
                        List.of(expected.split(" ")).stream().map(Long::valueOf).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "?!", "typewriter", "yashica typewriter"})
    void findsNothingWhenThereIsNothing(String text) {
        assertThat(search.find(text, ENOUGH, Set.of())).isEqualTo(ListingSearch.Found.NOTHING);
    }

    @Test
    void sameTitlesAreShownOnceButAllCounted() {
        ListingSearch.Found found = search.find("camera bag", ENOUGH, Set.of());
        assertThat(ids(found)).containsExactly(3L);
        assertThat(found.total()).isEqualTo(2);
    }

    @Test
    void soldListingsAreGone() {
        ListingSearch.Found found = search.find("camera bag", ENOUGH, Set.of(3L, 999L));
        assertThat(ids(found)).containsExactly(6L);
        assertThat(found.total()).isEqualTo(1);
        assertThat(search.find("camera bag", ENOUGH, Set.of()).total())
                .as("one search doesn't change the next")
                .isEqualTo(2);
    }

    @Test
    void aShortListStillHasTheFullCount() {
        ListingSearch.Found found = search.find("camera", 1, Set.of());
        assertThat(ids(found)).containsExactly(3L);
        assertThat(found.total()).isEqualTo(4);
    }

    @Test
    void theMostPopularMatchCanBeAskedToMeetACondition() {
        assertThat(search.mostPopular("yashica", listing -> true).id()).isZero();
        assertThat(search.mostPopular("yashica", listing -> listing.name().contains("Mat"))
                        .id())
                .isEqualTo(1);
        assertThat(search.mostPopular("yashica", listing -> false)).isNull();
        assertThat(search.mostPopular("typewriter", listing -> true)).isNull();
    }

    private static List<Long> ids(ListingSearch.Found found) {
        return found.listings().stream().map(Listing::id).toList();
    }

    /** From "title|brand|category". */
    private static List<Listing> listings(String... lines) {
        List<Listing> listings = new ArrayList<>();
        for (String line : lines) {
            String[] fields = line.split("\\|");
            listings.add(new Listing(
                    listings.size(),
                    fields[0],
                    BigDecimal.TEN,
                    "Any",
                    fields[2],
                    "any",
                    null,
                    fields[1].isEmpty() ? null : fields[1],
                    null));
        }
        return listings;
    }
}
