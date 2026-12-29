package dev.curio.engine.release;

import java.util.List;
import java.util.Map;

/**
 * The description at the heart of a release. Written by the Python side, read here.
 *
 * @param levelScores Recall@10 on the test days for each level this release can answer from
 */
public record Manifest(
        int format,
        String version,
        String title,
        String createdAt,
        String snapshot,
        int items,
        int dim,
        int historyLength,
        Models models,
        Serving serving,
        Pattern pattern,
        Map<String, Float> levelScores,
        List<String> features,
        Map<String, FileEntry> files,
        Map<String, Object> scores,
        Map<String, Object> source) {

    /** The only layout this engine understands. */
    public static final int FORMAT = 2;

    public record Models(boolean collaborative, boolean twoTower, boolean ranker) {}

    public record FileEntry(String sha256, long bytes) {}

    /**
     * How the shop draws a listing's numbers as dots. Missing when the release has no vectors.
     *
     * @param order which number each dot stands for, row by row
     * @param fullAt the number from which a dot has its full size
     */
    public record Pattern(int[] order, float fullAt) {}

    /** How candidates are gathered and spread out. Tuned offline, so it travels with the models. */
    public record Serving(
            int matchCandidates,
            int groupCandidates,
            int popularCandidates,
            int listLength,
            int maxPerGroup,
            int maxPerBrand,
            float recencyDecay,
            float popularityWeight,
            float[] actionWeights,
            float similarThreshold,
            int pageLength,
            int sharedInterests,
            int placesEach,
            int placesEachNew,
            int newVisitorBelow) {}
}
