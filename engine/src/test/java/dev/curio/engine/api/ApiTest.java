package dev.curio.engine.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.curio.engine.support.EngineTest;
import dev.curio.engine.support.Fixtures;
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
