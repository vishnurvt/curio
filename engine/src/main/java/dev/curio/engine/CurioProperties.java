package dev.curio.engine;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Everything about the engine that can be set from outside. Defaults suit a single machine. */
@Validated
@ConfigurationProperties("curio")
public record CurioProperties(
        @NotNull @Valid Releases releases,
        @NotNull @Valid Serving serving,
        @NotNull @Valid Visitors visitors,
        @NotNull @Valid @DefaultValue Shop shop) {

    /**
     * @param folder where releases live, one folder per version
     * @param stateFile remembers which version is live across restarts
     */
    public record Releases(
            @NotBlank String folder, @NotBlank String stateFile) {

        // Kept as text because Spring turns a relative path into a class path lookup.

        public Path folderPath() {
            return Path.of(folder).toAbsolutePath().normalize();
        }

        public Path stateFilePath() {
            return Path.of(stateFile).toAbsolutePath().normalize();
        }
    }

    /**
     * @param matchLimit most time the visitor model and the vector search may take
     * @param rankLimit most time the ranker may take
     * @param modelThreads threads that run models
     * @param maxConcurrent requests worked on at once; more than this get popular listings straight away
     * @param faultsEnabled allows breaking models on purpose, for tests and demos
     */
    public record Serving(
            @DefaultValue("40ms") Duration matchLimit,
            @DefaultValue("25ms") Duration rankLimit,
            @DefaultValue("6") @Min(1) int modelThreads,
            @DefaultValue("48") @Min(1) int maxConcurrent,
            @DefaultValue("false") boolean faultsEnabled) {}

    /**
     * @param keep how many visitors to hold in memory
     * @param idle how long to hold a visitor after their last request
     * @param remember how many different listings to remember for each visitor
     */
    public record Visitors(
            @DefaultValue("100000") @Min(1) int keep,
            @DefaultValue("30m") Duration idle,
            @DefaultValue("500") @Min(1) int remember) {}

    /** @param starters searches whose most popular result is offered to somebody who has just arrived */
    public record Shop(@DefaultValue List<@NotBlank String> starters) {}
}
