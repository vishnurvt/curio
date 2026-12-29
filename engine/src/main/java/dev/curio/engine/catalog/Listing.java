package dev.curio.engine.catalog;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;

/** One thing for sale. Empty fields are left out of responses. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Listing(
        long id,
        String name,
        BigDecimal price,
        String department,
        String category,
        String categorySlug,
        String subcategory,
        String brand,
        String condition) {}
