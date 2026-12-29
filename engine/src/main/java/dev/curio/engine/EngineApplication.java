package dev.curio.engine;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ConfigurableApplicationContext;
import sun.misc.Signal;

@SpringBootApplication
@ConfigurationPropertiesScan
public class EngineApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(EngineApplication.class);
        // ONNX Runtime frees its native memory in a JVM shutdown hook, and hooks run side by side. So
        // requests must be finished and models closed before the JVM starts to shut down at all.
        application.setRegisterShutdownHook(false);
        ConfigurableApplicationContext context = application.run(args);
        for (String name : new String[] {"TERM", "INT"}) {
            Signal.handle(new Signal(name), signal -> stop(context, 128 + signal.getNumber()));
        }
    }

    private static void stop(ConfigurableApplicationContext context, int exitCode) {
        try {
            context.close();
        } finally {
            System.exit(exitCode);
        }
    }
}
