package dev.curio.engine;

import dev.curio.engine.events.Visitors;
import dev.curio.engine.release.ReleaseManager;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.time.Clock;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class EngineConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Shows which release is live, so a change in the graphs can be matched to a switch. */
    @Bean
    MultiGauge releaseGauge(MeterRegistry meters, ReleaseManager releases, Visitors visitors) {
        meters.gauge("curio.visitors", visitors, Visitors::inMemory);
        MultiGauge gauge = MultiGauge.builder("curio.release")
                .description("1 for the live release")
                .register(meters);
        Runnable update = () -> {
            String active = releases.state().active();
            gauge.register(List.of(MultiGauge.Row.of(Tags.of("version", active == null ? "none" : active), 1)), true);
        };
        update.run();
        releases.onSwitch(update);
        return gauge;
    }
}
