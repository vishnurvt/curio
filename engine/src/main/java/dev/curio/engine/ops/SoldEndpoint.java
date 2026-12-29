package dev.curio.engine.ops;

import dev.curio.engine.catalog.Catalog;
import java.util.Map;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.stereotype.Component;

/** Marks a listing as sold, as a checkout system would. Only on the management port. */
@Component
@Endpoint(id = "sold")
class SoldEndpoint {

    private final Catalog catalog;

    SoldEndpoint(Catalog catalog) {
        this.catalog = catalog;
    }

    /** Takes the id in a JSON body, which web pages from elsewhere can't send without permission. */
    @WriteOperation
    WebEndpointResponse<Map<String, Object>> sold(long id) {
        return catalog.markSold(id)
                ? new WebEndpointResponse<>(Map.of("id", id, "sold", true))
                : new WebEndpointResponse<>(Map.of("error", "there is no listing " + id), 404);
    }
}
