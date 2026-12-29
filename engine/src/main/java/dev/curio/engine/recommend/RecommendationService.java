package dev.curio.engine.recommend;

import dev.curio.engine.CurioProperties;
import dev.curio.engine.ops.Faults;
import dev.curio.engine.recommend.Guard.StepFailedException;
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
     * @param version the release that answered, or null when none is loaded
     * @param picks best first; empty when the caller should show its own popular listings
     */
    public record Answer(String version, Level level, Fallback fallback, List<Pick> picks) {}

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

    /** @param limit how many listings to return */
    public Answer recommend(History history, int limit) {
        long started = System.nanoTime();
        Answer answer = answer(history, limit);
        Timer.builder("curio.recommend")
                .description("Time to work out one list of recommendations")
                .tag("level", label(answer.level()))
                .tag("fallback", label(answer.fallback()))
                .register(meters)
                .record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
        return answer;
    }

    private Answer answer(History history, int limit) {
        Release.Lease lease = releases.lease();
        if (lease == null) {
            return new Answer(null, Level.POPULAR, Fallback.NO_RELEASE, List.of());
        }
        try (lease) {
            String version = lease.release().version();
            Recommender recommender = lease.recommender();
            if (!room.tryAcquire()) {
                return new Answer(version, Level.POPULAR, Fallback.OVERLOADED, recommender.popular(history, limit));
            }
            try {
                return answer(lease.release(), recommender, history, limit);
            } finally {
                room.release();
            }
        }
    }

    private Answer answer(Release release, Recommender recommender, History history, int limit) {
        String version = release.version();
        Recommender.Session session = recommender.open(history);
        if (session.isBlank()) {
            // Nothing is broken here: a new visitor simply has no history yet.
            return new Answer(version, Level.POPULAR, Fallback.NONE, recommender.popular(history, limit));
        }
        if (recommender.bestLevel() == Level.RELATED) {
            return related(version, recommender, session, history, limit, Fallback.NONE);
        }
        Recommender.Matches matches;
        try {
            matches = matching.call(cancellation -> holding(release, () -> {
                faults.apply(Faults.Step.MATCH, cancellation);
                return session.match(cancellation);
            }));
        } catch (StepFailedException problem) {
            note("match", problem);
            return related(version, recommender, session, history, limit, reason(problem, Fallback.MODELS_UNAVAILABLE));
        }
        if (recommender.bestLevel() == Level.MATCHED) {
            return new Answer(version, Level.MATCHED, Fallback.NONE, session.present(matches.places(), limit));
        }
        try {
            int[] ranked = ranking.call(cancellation -> holding(release, () -> {
                faults.apply(Faults.Step.RANK, cancellation);
                return session.rank(matches, cancellation);
            }));
            return new Answer(version, Level.RANKED, Fallback.NONE, session.present(ranked, limit));
        } catch (StepFailedException problem) {
            note("rank", problem);
            return new Answer(
                    version,
                    Level.MATCHED,
                    reason(problem, Fallback.RANKER_UNAVAILABLE),
                    session.present(matches.places(), limit));
        }
    }

    private static Answer related(
            String version,
            Recommender recommender,
            Recommender.Session session,
            History history,
            int limit,
            Fallback fallback) {
        List<Pick> picks = session.present(session.related(), limit);
        return picks.isEmpty()
                ? new Answer(version, Level.POPULAR, fallback, recommender.popular(history, limit))
                : new Answer(version, Level.RELATED, fallback, picks);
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
