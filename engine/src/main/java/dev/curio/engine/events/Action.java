package dev.curio.engine.events;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** What a visitor can do. The codes are stored in the database, so they must never change. */
public enum Action {
    VIEW(1),
    LIKE(2),
    ADD_TO_CART(3),
    /** Takes back a like. */
    UNLIKE(12),
    /** Takes back an add to cart. */
    REMOVE_FROM_CART(13),
    /** Not for me: never suggest it again, and don't read anything into it. */
    DISMISS(14),
    /** Takes the listing out of the trail, as if the visitor had never met it. */
    FORGET(15);

    private final short code;

    Action(int code) {
        this.code = (short) code;
    }

    public short code() {
        return code;
    }

    /** Taking something back changes how strong the interest is, but is not new interest. */
    public boolean takesBack() {
        return this == UNLIKE || this == REMOVE_FROM_CART;
    }

    @JsonValue
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    static Action fromLabel(String label) {
        return Arrays.stream(values())
                .filter(action -> action.label().equals(label))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("action must be one of "
                        + Arrays.stream(values()).map(Action::label).collect(Collectors.joining(", "))));
    }
}
