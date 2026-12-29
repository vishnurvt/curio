package dev.curio.engine.recommend;

/** How much of the engine took part in an answer, from best to simplest. */
public enum Level {
    /** Ranked by the ranker. */
    RANKED,
    /** Two-tower order, without the ranker. */
    MATCHED,
    /** Related product groups, then popular listings in the visitor's categories. */
    RELATED,
    /** Popular listings, the same for everybody. */
    POPULAR
}
