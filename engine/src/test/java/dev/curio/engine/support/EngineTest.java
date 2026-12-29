package dev.curio.engine.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole engine on real ports, with a real database and the made-up releases. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "curio.releases.folder=../fixtures/releases")
public abstract class EngineTest {

    /** Shared by all test classes and removed when the run ends. */
    @SuppressWarnings("resource")
    protected static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");

    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Autowired
    protected JsonMapper json;

    @Value("${local.server.port}")
    private int port;

    @Value("${local.management.port}")
    private int managementPort;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            DATABASE.start();
            return DATABASE.getJdbcUrl();
        });
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("management.server.port", () -> 0);
        registry.add("spring.test.metrics.export", () -> true);
        registry.add("curio.serving.faults-enabled", () -> true);
        // Generous limits: these tests are about what happens, not how fast a busy machine is.
        registry.add("curio.serving.match-limit", () -> "400ms");
        registry.add("curio.serving.rank-limit", () -> "400ms");
        registry.add(
                "curio.releases.state-file", () -> temp().resolve("live.json").toString());
    }

    private static Path temp() {
        try {
            return Files.createTempDirectory("curio-test");
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
    }

    public record Reply(int status, JsonNode body, String text) {}

    protected Reply get(UUID visitor, String path) {
        return send(request(port, path, visitor).GET());
    }

    protected Reply post(UUID visitor, String path, String body) {
        return send(request(port, path, visitor)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    protected Reply delete(UUID visitor, String path) {
        return send(request(port, path, visitor).DELETE());
    }

    protected Reply manage(String path) {
        return send(request(managementPort, "/actuator" + path, null).GET());
    }

    protected Reply manage(String path, String body) {
        return send(request(managementPort, "/actuator" + path, null)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    protected Reply act(UUID visitor, long item, String action) {
        return act(UUID.randomUUID(), visitor, item, action);
    }

    protected Reply act(UUID event, UUID visitor, long item, String action) {
        return post(
                visitor,
                "/v1/events",
                "{\"eventId\":\"%s\",\"itemId\":%d,\"action\":\"%s\"}".formatted(event, item, action));
    }

    protected Reply recommend(UUID visitor) {
        return get(visitor, "/v1/recommendations?limit=12");
    }

    protected static List<Long> ids(JsonNode items) {
        List<Long> ids = new ArrayList<>();
        items.forEach(item -> ids.add(item.get("id").asLong()));
        return ids;
    }

    private static HttpRequest.Builder request(int port, String path, UUID visitor) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20));
        return visitor == null ? request : request.header("X-Visitor-Id", visitor.toString());
    }

    private Reply send(HttpRequest.Builder request) {
        try {
            HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
            String type = response.headers().firstValue("Content-Type").orElse("");
            JsonNode body = type.contains("json") ? json.readTree(response.body()) : null;
            return new Reply(response.statusCode(), body, response.body());
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(stopped);
        }
    }
}
