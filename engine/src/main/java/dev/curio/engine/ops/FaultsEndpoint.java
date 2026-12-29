package dev.curio.engine.ops;

import java.util.Map;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Breaks a model step on purpose. Doesn't exist unless curio.serving.faults-enabled is true. */
@Component
@Endpoint(id = "faults")
@ConditionalOnProperty("curio.serving.faults-enabled")
class FaultsEndpoint {

    private final Faults faults;

    FaultsEndpoint(Faults faults) {
        this.faults = faults;
    }

    @ReadOperation
    Map<Faults.Step, Faults.Mode> current() {
        return faults.current();
    }

    @WriteOperation
    Map<Faults.Step, Faults.Mode> set(Faults.Step step, Faults.Mode mode) {
        faults.set(step, mode);
        return faults.current();
    }
}
