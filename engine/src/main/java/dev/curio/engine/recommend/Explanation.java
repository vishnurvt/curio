package dev.curio.engine.recommend;

import java.util.List;

/**
 * What happened while a list was put together, for the shop's "under the hood" panel. Everything in
 * here was measured or used while answering. Steps that didn't run are null.
 *
 * @param taste the visitor's vector as dot sizes
 * @param listings how many listings the release holds
 * @param sources where the candidates came from
 * @param interests what the visitor is into, newest first; empty when the page wasn't shared out
 * @param signals the ranker inputs that did most for the first pick, strongest first
 * @param details one for each pick, in the same order
 */
public record Explanation(
        int[] taste,
        int listings,
        Sources sources,
        Millis millis,
        List<Interest> interests,
        List<String> signals,
        List<Detail> details) {

    /**
     * @param match closest to the visitor's vector, null when that step didn't run
     * @param group from related product groups
     * @param popular popular in the visitor's categories
     * @param together all of them without repeats
     */
    public record Sources(Integer match, Integer group, Integer popular, int together) {}

    /** How long each model step took. */
    public record Millis(Double taste, Double compare, Double rank) {}

    /**
     * @param itemId its newest listing in the visitor's history
     * @param chosen how many listings in the history belong to it
     * @param shown how many of the picks do
     */
    public record Interest(long itemId, int chosen, int shown) {}

    /**
     * @param tastePlace its place by match with the visitor alone, null when it isn't among the nearest
     * @param rankedPlace its place among the candidates after ranking
     * @param alike the listings in the history it is most like, closest first
     */
    public record Detail(Integer tastePlace, Integer rankedPlace, List<Likeness> alike) {}

    /** @param score 1 for identical, around 0 for unrelated */
    public record Likeness(long itemId, float score) {}
}
