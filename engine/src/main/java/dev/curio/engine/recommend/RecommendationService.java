package dev.curio.engine.recommend;

import ai.onnxruntime.OrtException;
import dev.curio.engine.CurioProperties;
import dev.curio.engine.ops.Faults;
import dev.curio.engine.recommend.Guard.StepFailedException;
import dev.curio.engine.release.Manifest;
import dev.curio.engine.release.Release;
import dev.curio.engine.release.ReleaseManager;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongPredicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Answers every request, whatever breaks. It starts with the best models the live release has and
 * steps down a level each time something fails, ending at popular listings, which need nothing
 * but memory.
 */
@Service
public class RecommendationService {

    private static final Logger log = LoggerFactory.getLogger(RecommendationService.class);

    /** Why an answer came from a simpler level than the release can offer. */
    public enum Fallback {
        NONE,
        RANKER_UNAVAILABLE,
        MODELS_UNAVAILABLE,
        OVERLOADED,
        NO_RELEASE
    }

    /**
     * @param limit how many listings to return
     * @param most the best level to use, to see what a simpler method would have picked
     * @param available whether a listing can still be bought
     * @param explain also say how the list came about, which costs a little time
     */
    public record Question(History history, int limit, Level most, LongPredicate available, boolean explain) {}

    /**
     * @param release the release that answered, or null when none is loaded
     * @param picks best first; empty when the caller should show its own popular listings
     * @param explanation null when nobody asked, or when there was no history to explain it with
     */
    public record Answer(Manifest release, Level level, Fallback fallback, List<Pick> picks, Explanation explanation) {

        public String version() {
            return release == null ? null : release.version();
        }
    }

    private final ReleaseManager releases;
    private final Faults faults;
    private final MeterRegistry meters;
    private final Semaphore room;
    private final ThreadPoolExecutor threads;
    private final Guard matching;
    private final Guard ranking;

    public RecommendationService(
            ReleaseManager releases, Faults faults, CurioProperties properties, MeterRegistry meters) {
        CurioProperties.Serving serving = properties.serving();
        this.releases = releases;
        this.faults = faults;
        this.meters = meters;
        this.room = new Semaphore(serving.maxConcurrent());
        AtomicInteger number = new AtomicInteger();
        this.threads = new ThreadPoolExecutor(
                serving.modelThreads(),
                serving.modelThreads(),
                0,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(serving.maxConcurrent()),
                task -> {
                    Thread thread = new Thread(task, "model-" + number.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
        this.threads.prestartAllCoreThreads();
        this.matching = new Guard(threads, serving.matchLimit(), CircuitBreaker.standard());
        this.ranking = new Guard(threads, serving.rankLimit(), CircuitBreaker.standard());
        // Failures of the old models say nothing about the new ones.
        releases.onSwitch(() -> {
            matching.breaker().reset();
            ranking.breaker().reset();
        });
        registerGauges();
    }

    public Answer recommend(Question question) {
        long started = System.nanoTime();
        Answer answer = answer(question);
        Timer.builder("curio.recommend")
                .description("Time to work out one list of recommendations")
                .tag("level", label(answer.level()))
                .tag("fallback", label(answer.fallback()))
                .register(meters)
                .record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
        return answer;
    }

    private Answer answer(Question question) {
        Release.Lease lease = releases.lease();
        if (lease == null) {
            return new Answer(null, Level.POPULAR, Fallback.NO_RELEASE, List.of(), null);
        }
        try (lease) {
            Recommender recommender = lease.recommender();
            if (!room.tryAcquire()) {
                List<Pick> picks = recommender.popular(question.history(), question.limit(), question.available());
                return new Answer(lease.release().manifest(), Level.POPULAR, Fallback.OVERLOADED, picks, null);
            }
            try {
                return new Attempt(lease.release(), recommender, question).answer();
            } finally {
                room.release();
            }
        }
    }

    /** @param signals what put the first pick first, empty when nobody asked */
    private record Ranked(Recommender.Ranking ranking, List<String> signals) {}

    /** One question on its way down the levels, until one of them works. */
    private final class Attempt {

        private final Release release;
        private final Recommender recommender;
        private final Question question;
        private final Recommender.Session session;
        private final Level best;

        private Attempt(Release release, Recommender recommender, Question question) {
            this.release = release;
            this.recommender = recommender;
            this.question = question;
            this.session = recommender.open(question.history());
            // Levels go from best to simplest.
            this.best =
                    question.most().compareTo(recommender.bestLevel()) > 0 ? question.most() : recommender.bestLevel();
        }

        private Answer answer() {
            // Nothing is broken here: a new visitor simply has no history yet.
            if (session.isBlank() || best == Level.POPULAR) {
                return popular(Fallback.NONE);
            }
            if (best == Level.RELATED) {
                return related(Fallback.NONE);
            }
            Recommender.Matches matches;
            try {
                matches = matching.call(cancellation -> holding(release, () -> {
                    faults.apply(Faults.Step.MATCH, cancellation);
                    return session.match(cancellation);
                }));
            } catch (StepFailedException problem) {
                note("match", problem);
                return related(reason(problem, Fallback.MODELS_UNAVAILABLE));
            }
            if (best == Level.MATCHED) {
                return matched(matches, Fallback.NONE);
            }
            Ranked ranked;
            try {
                ranked = ranking.call(cancellation -> holding(release, () -> {
                    faults.apply(Faults.Step.RANK, cancellation);
                    return rank(matches, cancellation);
                }));
            } catch (StepFailedException problem) {
                note("rank", problem);
                return matched(matches, reason(problem, Fallback.RANKER_UNAVAILABLE));
            }
            List<Pick> picks = present(Level.RANKED, ranked.ranking().places());
            return answer(Level.RANKED, Fallback.NONE, picks, ranked.ranking().sources(), matches, ranked);
        }

        /** Explaining the order takes the same model, so it happens in the same turn. */
        private Ranked rank(Recommender.Matches matches, Cancellation cancellation) throws OrtException {
            Recommender.Ranking ranking = session.rank(matches, cancellation);
            List<String> signals =
                    question.explain() ? session.signals(ranking, question.available(), cancellation) : List.of();
            return new Ranked(ranking, signals);
        }

        private Answer matched(Recommender.Matches matches, Fallback fallback) {
            return answer(
                    Level.MATCHED,
                    fallback,
                    present(Level.MATCHED, matches.places()),
                    matches.sources(),
                    matches,
                    null);
        }

        private Answer related(Fallback fallback) {
            Recommender.Related related = session.related();
            List<Pick> picks = present(Level.RELATED, related.places());
            return picks.isEmpty()
                    ? popular(fallback)
                    : answer(Level.RELATED, fallback, picks, related.sources(), null, null);
        }

        private Answer popular(Fallback fallback) {
            List<Pick> picks = recommender.popular(question.history(), question.limit(), question.available());
            return answer(Level.POPULAR, fallback, picks, null, null, null);
        }

        private List<Pick> present(Level level, int[] places) {
            return session.present(level, places, question.limit(), question.available());
        }

        private Answer answer(
                Level level,
                Fallback fallback,
                List<Pick> picks,
                Explanation.Sources sources,
                Recommender.Matches matches,
                Ranked ranked) {
            Explanation explanation = !question.explain() || session.isBlank()
                    ? null
                    : session.explain(
                            level,
                            picks,
                            sources,
                            matches,
                            ranked == null ? null : ranked.ranking(),
                            ranked == null ? List.of() : ranked.signals());
            return new Answer(release.manifest(), level, fallback, picks, explanation);
        }
    }

    private static Fallback reason(StepFailedException problem, Fallback broken) {
        return problem.failure() == Guard.Failure.BUSY ? Fallback.OVERLOADED : broken;
    }

    private interface Work<T> {
        T run() throws Exception;
    }

    /**
     * Model work takes its own lease. A step that ran out of time can outlive its request, and the
     * models must not be freed under it.
     */
    private static <T> T holding(Release release, Work<T> work) throws Exception {
        try (Release.Lease own = release.tryLease()) {
            if (own == null) {
                throw new CancellationException("the release was replaced before this step started");
            }
            return work.run();
        }
    }

    private void note(String step, StepFailedException problem) {
        meters.counter("curio.step.failures", "step", step, "reason", label(problem.failure()))
                .increment();
        if (problem.failure() == Guard.Failure.ERROR) {
            log.warn("The {} step failed: {}", step, String.valueOf(problem.getCause()));
        }
    }

    private void registerGauges() {
        Gauge.builder("curio.model.queue", threads, pool -> pool.getQueue().size())
                .description("Model steps waiting for a thread")
                .register(meters);
        Gauge.builder("curio.breaker.open", matching, RecommendationService::openness)
                .tag("step", "match")
                .description("1 while a step is paused after repeated failures")
                .register(meters);
        Gauge.builder("curio.breaker.open", ranking, RecommendationService::openness)
                .tag("step", "rank")
                .description("1 while a step is paused after repeated failures")
                .register(meters);
    }

    private static double openness(Guard guard) {
        return guard.breaker().state() == CircuitBreaker.State.CLOSED ? 0 : 1;
    }

    private static String label(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    @PreDestroy
    void stop() throws InterruptedException {
        threads.shutdown();
        if (!threads.awaitTermination(3, TimeUnit.SECONDS)) {
            threads.shutdownNow();
        }
    }
}
