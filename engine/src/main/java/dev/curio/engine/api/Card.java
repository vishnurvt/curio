package dev.curio.engine.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.curio.engine.catalog.Listing;

/**
 * A listing as the shop shows it.
 *
 * @param pattern its vector as dot sizes from 0 to 100, missing when the live release has none
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record Card(@JsonUnwrapped Listing listing, int[] pattern) {}
