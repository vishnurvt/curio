package dev.curio.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class CurioPropertiesTest {

    @EnableConfigurationProperties(CurioProperties.class)
    static class Settings {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Settings.class)
            .withPropertyValues(
                    "curio.releases.folder=../releases",
                    "curio.releases.state-file=../data/live.json",
                    "curio.serving.faults-enabled=false",
                    "curio.visitors.keep=10");

    @Test
    void relativeFoldersStartAtTheWorkingFolder() {
        runner.run(context -> {
            CurioProperties settings = context.getBean(CurioProperties.class);
            assertThat(settings.releases().folderPath())
                    .isEqualTo(Path.of("").toAbsolutePath().resolveSibling("releases"));
            assertThat(settings.serving().matchLimit()).isEqualTo(Duration.ofMillis(40));
        });
    }

    @Test
    void settingsThatMakeNoSenseStopTheEngine() {
        runner.withPropertyValues("curio.visitors.keep=0")
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("curio.releases.folder=")
                .run(context -> assertThat(context).hasFailed());
    }
}
