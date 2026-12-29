package dev.curio.engine.recommend;

/** One recommended listing and the true reason it is there. */
public record Pick(long itemId, Reason reason) {

    /**
     * @param type what brought the listing in
     * @param itemId the listing in the visitor's history that explains it, when there is one
     */
    public record Reason(Type type, Long itemId) {

        public static final Reason POPULAR = new Reason(Type.POPULAR, null);
        static final Reason POPULAR_IN_CATEGORY = new Reason(Type.POPULAR_IN_CATEGORY, null);
        static final Reason TASTE = new Reason(Type.TASTE, null);
    }

    public enum Type {
        /** Its vector is close to one listing the visitor looked at. */
        SIMILAR,
        /** Shoppers who care about that listing's product group care about this one's. */
        RELATED,
        /** It fits the history as a whole, without one clear source. */
        TASTE,
        POPULAR_IN_CATEGORY,
        POPULAR
    }
}
