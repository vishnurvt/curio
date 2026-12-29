package dev.curio.engine.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.curio.engine.support.EngineTest;
import dev.curio.engine.support.Fixtures;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** What callers of the engine can rely on. */
class ApiTest extends EngineTest {

    private final UUID visitor = UUID.randomUUID();

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void bestRelease() {
        assertThat(manage("/releases", "{\"version\":\"" + Fixtures.RANKER + "\"}")
                        .status())
                .isEqualTo(200);
    }

    @Test
    void aNewVisitorGetsPopularListings() {
        JsonNode body = recommend(visitor).body();
        assertThat(body.get("level").asString()).isEqualTo("popular");
        assertThat(body.get("fallback").asString()).as("nothing is broken").isEqualTo("none");
        assertThat(body.get("items")).hasSize(12);
        assertThat(body.get("trail")).isEmpty();
        assertThat(body.get("items").get(0).get("reason").get("type").asString())
                .isEqualTo("popular");
    }

    @Test
    void theNextAnswerAlreadyKnowsAboutAnEvent() {
        long item = anItem(0);
        assertThat(act(visitor, item, "view").status()).isEqualTo(201);
        JsonNode body = recommend(visitor).body();
        assertThat(body.get("level").asString()).isEqualTo("ranked");
        assertThat(body.get("modelVersion").asString()).isEqualTo(Fixtures.RANKER);
        assertThat(ids(body.get("trail"))).containsExactly(item);
        assertThat(ids(body.get("items"))).hasSize(12).doesNotHaveDuplicates().doesNotContain(item);
    }

    @Test
    void reasonsPointToSomethingTheVisitorReallySaw() {
        List<Long> seen = List.of(anItem(0), anItem(5), anItem(9));
        seen.forEach(item -> act(visitor, item, "view"));
        for (JsonNode item : recommend(visitor).body().get("items")) {
            JsonNode reason = item.get("reason");
            if (reason.has("itemId")) {
                assertThat(seen).contains(reason.get("itemId").asLong());
                assertThat(reason.get("itemName").asString()).isNotBlank();
            }
        }
    }

    @Test
    void sendingAnEventTwiceCountsOnce() {
        UUID event = UUID.randomUUID();
        long item = anItem(1);
        assertThat(act(event, visitor, item, "like").status()).isEqualTo(201);
        assertThat(act(event, visitor, item, "like").status()).isEqualTo(200);
        assertThat(act(event, visitor, item, "like").body().get("duplicate").asBoolean())
                .isTrue();
        assertThat(savedEvents()).isEqualTo(1);
    }

    @Test
    void likesCanBeTakenBack() {
        long item = anItem(2);
        act(visitor, item, "like");
        assertThat(interest()).isEqualTo("liked");
        assertThat(get(visitor, "/v1/visitor").body().get("liked").get(0).asLong())
                .isEqualTo(item);
        act(visitor, item, "unlike");
        assertThat(interest()).isEqualTo("viewed");
        assertThat(get(visitor, "/v1/visitor").body().get("liked")).isEmpty();
    }

    @Test
    void dismissedListingsNeverComeBackAndSayNothingAboutTaste() {
        act(visitor, anItem(0), "view");
        JsonNode before = recommend(visitor).body();
        long unwanted = before.get("items").get(0).get("id").asLong();
        assertThat(act(visitor, unwanted, "dismiss").status()).isEqualTo(201);
        JsonNode after = recommend(visitor).body();
        assertThat(ids(after.get("trail"))).isEqualTo(ids(before.get("trail")));
        assertThat(ids(after.get("items"))).doesNotContain(unwanted);
        for (String method : List.of("matched", "related", "popular")) {
            assertThat(ids(with("method=" + method).get("items"))).doesNotContain(unwanted);
        }
    }

    @Test
    void aForgottenListingLeavesTheTrailAndMayBeSuggestedAgain() {
        act(visitor, anItem(0), "like");
        List<Long> before = ids(recommend(visitor).body().get("items"));
        act(visitor, before.get(0), "like");
        act(visitor, before.get(0), "forget");
        JsonNode after = recommend(visitor).body();
        assertThat(ids(after.get("trail"))).containsExactly(anItem(0));
        assertThat(ids(after.get("items"))).isEqualTo(before);
    }

    @Test
    void eachMethodAnswersFromItsOwnLevel() {
        act(visitor, anItem(0), "view");
        for (String method : List.of("ranked", "matched", "related", "popular")) {
            JsonNode body = with("method=" + method);
            assertThat(body.get("level").asString()).isEqualTo(method);
            assertThat(body.get("fallback").asString()).as("nothing is broken").isEqualTo("none");
            assertThat(body.get("items")).hasSize(12);
        }
    }

    @Test
    void explanationsAddUp() {
        List<Long> seen = List.of(anItem(0), anItem(5), anItem(9), anItem(13));
        seen.forEach(item -> act(visitor, item, "like"));
        JsonNode body = with("limit=9&explain=true");
        JsonNode explained = body.get("explanation");
        assertThat(explained.get("taste"))
                .hasSameSizeAs(body.get("items").get(0).get("pattern"));
        long all = jdbc.sql("SELECT count(*) FROM listing WHERE in_catalogue")
                .query(Long.class)
                .single();
        assertThat(explained.get("listings").asLong())
                .as("sold ones are compared too, and left out later")
                .isEqualTo(all);

        int chosen = 0;
        int shown = 0;
        for (JsonNode interest : explained.get("interests")) {
            assertThat(seen).contains(interest.get("itemId").asLong());
            chosen += interest.get("chosen").asInt();
            shown += interest.get("shown").asInt();
        }
        assertThat(chosen).isEqualTo(4);
        assertThat(shown).isEqualTo(9);
        for (int i = 0; i < Math.min(3, explained.get("interests").size()); i++) {
            assertThat(explained.get("interests").get(i).get("shown").asInt())
                    .as("the newest interests are all on the page")
                    .isPositive();
        }

        JsonNode sources = explained.get("sources");
        int most = sources.get("match").asInt()
                + sources.get("group").asInt()
                + sources.get("popular").asInt();
        assertThat(sources.get("together").asInt())
                .isBetween(sources.get("match").asInt(), most);
        for (JsonNode item : body.get("items")) {
            assertThat(item.get("rankedPlace").asInt())
                    .as("the best one always leads")
                    .isBetween(
                            body.get("items").get(0).get("rankedPlace").asInt(),
                            sources.get("together").asInt());
            if (item.has("tastePlace")) {
                assertThat(item.get("tastePlace").asInt())
                        .isBetween(1, sources.get("match").asInt());
            }
            double last = 1.001;
            for (JsonNode alike : item.get("alike")) {
                assertThat(seen).contains(alike.get("itemId").asLong());
                assertThat(alike.get("score").asDouble()).isLessThanOrEqualTo(last);
                last = alike.get("score").asDouble();
            }
        }
        assertThat(explained.get("millis").get("compare").asDouble()).isPositive();
        assertThat(explained.get("testScores")).hasSize(4);
    }

    /** Asking how the list came about must not change the list. */
    @Test
    void explainingChangesNothing() {
        act(visitor, anItem(0), "view");
        act(visitor, anItem(7), "like");
        for (String method : List.of("ranked", "matched", "related", "popular")) {
            JsonNode plain = with("method=" + method);
            assertThat(plain.has("explanation")).isFalse();
            assertThat(plain.get("items").get(0).has("alike")).isFalse();
            assertThat(ids(with("explain=true&method=" + method).get("items"))).isEqualTo(ids(plain.get("items")));
        }
    }

    @Test
    void tasteOnlyPicksAreInOrderOfTaste() {
        act(visitor, anItem(0), "view");
        int last = 0;
        for (JsonNode item : with("method=matched&explain=true").get("items")) {
            assertThat(item.get("tastePlace").asInt()).isGreaterThanOrEqualTo(last);
            last = item.get("tastePlace").asInt();
        }
    }

    @Test
    void searchFindsListingsByName() {
        String name = get(visitor, "/v1/items?limit=1")
                .body()
                .get("items")
                .get(0)
                .get("name")
                .asString();
        String query = URLEncoder.encode(name, StandardCharsets.UTF_8);
        JsonNode found = get(visitor, "/v1/search?q=" + query).body();
        assertThat(found.get("total").asInt()).isPositive();
        assertThat(found.get("items").get(0).get("name").asString()).isEqualToIgnoringCase(name);
        assertThat(found.get("items").get(0).get("pattern")).hasSize(64);
        assertThat(get(visitor, "/v1/search?q=nothingiscalledthis").body().get("items"))
                .isEmpty();
    }

    @Test
    void startersAreDifferentThingsForSale() {
        JsonNode body = get(visitor, "/v1/starters").body();
        assertThat(body.get("listings").asInt())
                .isEqualTo(allPages("popular", null).size());
        assertThat(ids(body.get("items"))).hasSize(12).doesNotHaveDuplicates();
        long first = ids(body.get("items")).get(0);
        manage("/sold", "{\"id\":" + first + "}");
        JsonNode after = get(visitor, "/v1/starters").body();
        assertThat(ids(after.get("items"))).hasSize(12).doesNotContain(first);
        assertThat(after.get("listings").asInt()).isEqualTo(body.get("listings").asInt() - 1);
    }

    private JsonNode with(String options) {
        String path = "/v1/recommendations?" + (options.contains("limit=") ? "" : "limit=12&") + options;
        return get(visitor, path).body();
    }

    @Test
    void visitorsDoNotAffectEachOther() {
        act(visitor, anItem(0), "view");
        assertThat(recommend(UUID.randomUUID()).body().get("trail")).isEmpty();
    }

    @Test
    void clearingTheTrailDeletesEverything() {
        act(visitor, anItem(0), "view");
        assertThat(delete(visitor, "/v1/visitor").status()).isEqualTo(204);
        assertThat(recommend(visitor).body().get("level").asString()).isEqualTo("popular");
        assertThat(savedEvents()).isZero();
    }

    @Test
    void similarListingsLeaveOutTheListingItself() {
        long item = anItem(3);
        JsonNode body =
                get(visitor, "/v1/recommendations?limit=6&similarTo=" + item).body();
        assertThat(ids(body.get("items"))).hasSize(6).doesNotContain(item);
        assertThat(savedEvents()).as("looking is not an event").isZero();
    }

    @Test
    void soldListingsDisappearEverywhereAtOnce() {
        act(visitor, anItem(0), "view");
        long sold = recommend(visitor).body().get("items").get(0).get("id").asLong();
        assertThat(manage("/sold", "{\"id\":" + sold + "}").status()).isEqualTo(200);
        assertThat(ids(recommend(visitor).body().get("items"))).doesNotContain(sold);
        assertThat(allPages("popular", null)).doesNotContain(sold);
        assertThat(get(visitor, "/v1/items/" + sold).body().get("sold").asBoolean())
                .isTrue();
        assertThat(manage("/sold", "{\"id\":1}").status()).isEqualTo(404);
    }

    @ParameterizedTest
    @ValueSource(strings = {"popular", "price_low", "price_high"})
    void pagesShowEveryListingOnceAndInOrder(String sort) {
        List<Long> all = allPages(sort, null);
        assertThat(all).doesNotHaveDuplicates();
        long available = jdbc.sql("SELECT count(*) FROM listing WHERE in_catalogue AND sold_at IS NULL")
                .query(Long.class)
                .single();
        assertThat(all).hasSize((int) available);
        List<Double> prices = new ArrayList<>();
        get(visitor, "/v1/items?limit=60&sort=" + sort)
                .body()
                .get("items")
                .forEach(item -> prices.add(item.get("price").asDouble()));
        if (!sort.equals("popular")) {
            assertThat(prices)
                    .isSortedAccordingTo((a, b) -> sort.equals("price_low") ? a.compareTo(b) : b.compareTo(a));
        }
    }

    @Test
    void categoriesAddUpToTheWholeShop() {
        long total = 0;
        for (JsonNode category : get(visitor, "/v1/categories").body()) {
            List<Long> listed = allPages("popular", category.get("slug").asString());
            assertThat(listed).hasSize(category.get("listings").asInt());
            total += listed.size();
        }
        assertThat(total).isEqualTo(allPages("popular", null).size());
    }

    @ParameterizedTest
    @CsvSource({
        "/v1/items/1, 404",
        "/v1/recommendations?similarTo=1, 404",
        "/v1/recommendations?limit=0, 400",
        "/v1/recommendations?limit=1000, 400",
        "/v1/recommendations?limit=many, 400",
        "/v1/recommendations?method=magic, 400",
        "/v1/search, 400",
        "/v1/search?q=a&limit=0, 400",
        "/v1/items?sort=random, 400",
        "/v1/items?cursor=nonsense, 400",
        "/v1/items?cursor=TmFOfDE, 400",
        "/v1/nothing-here, 404"
    })
    void mistakesGetAClearAnswer(String path, int status) {
        Reply reply = get(visitor, path);
        assertThat(reply.status()).isEqualTo(status);
        assertThat(reply.body().get("detail").asString()).isNotBlank().doesNotContain("Exception");
    }

    @Test
    void badEventsAreRefused() {
        assertThat(act(visitor, 1, "view").status()).isEqualTo(404);
        assertThat(act(visitor, anItem(0), "steal").status()).isEqualTo(400);
        assertThat(post(visitor, "/v1/events", "{}").status()).isEqualTo(400);
        assertThat(post(visitor, "/v1/events", "not json").status()).isEqualTo(400);
        assertThat(get(null, "/v1/recommendations").status()).isEqualTo(400);
        assertThat(savedEvents()).isZero();
    }

    @Test
    void healthAndMetricsAreOnTheManagementPortOnly() {
        recommend(visitor);
        assertThat(manage("/health/readiness").body().get("status").asString()).isEqualTo("UP");
        assertThat(manage("/prometheus").text())
                .contains("curio_recommend_seconds_bucket")
                .contains("curio_release{")
                .contains("curio_breaker_open{");
        assertThat(get(visitor, "/actuator/releases").status()).isEqualTo(404);
    }

    private String interest() {
        return recommend(visitor).body().get("trail").get(0).get("interest").asString();
    }

    private long anItem(int n) {
        return ids(get(visitor, "/v1/items?limit=20").body().get("items")).get(n);
    }

    private long savedEvents() {
        return jdbc.sql("SELECT count(*) FROM visitor_event WHERE visitor_id = :visitor")
                .param("visitor", visitor)
                .query(Long.class)
                .single();
    }

    private List<Long> allPages(String sort, String category) {
        List<Long> all = new ArrayList<>();
        HashSet<String> cursors = new HashSet<>();
        String cursor = null;
        do {
            JsonNode page = get(
                            visitor,
                            "/v1/items?limit=60&sort=" + sort + (category == null ? "" : "&category=" + category)
                                    + (cursor == null ? "" : "&cursor=" + cursor))
                    .body();
            all.addAll(ids(page.get("items")));
            cursor = page.has("nextCursor") ? page.get("nextCursor").asString() : null;
            assertThat(cursor == null || cursors.add(cursor))
                    .as("pages move forward")
                    .isTrue();
        } while (cursor != null);
        return all;
    }
}
