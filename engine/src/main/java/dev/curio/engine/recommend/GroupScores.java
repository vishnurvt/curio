package dev.curio.engine.recommend;

import dev.curio.engine.release.ItemTable;
import dev.curio.engine.release.Manifest;
import dev.curio.engine.release.RelatedGroups;
import java.util.Arrays;
import java.util.BitSet;

/** Collaborative filtering: how strongly a history points at each product group. */
final class GroupScores {

    private final RelatedGroups related;
    private final ItemTable items;
    private final float[] actionWeights;
    private final float recencyDecay;
    private final float popularityWeight;

    /** Listings by group: the listings of group g are members[start[g]] to members[start[g + 1]]. */
    private final int[] start;

    private final int[] members;

    GroupScores(RelatedGroups related, ItemTable items, Manifest.Serving serving) {
        this.related = related;
        this.items = items;
        this.actionWeights = serving.actionWeights();
        this.recencyDecay = serving.recencyDecay();
        this.popularityWeight = serving.popularityWeight();
        int groups = related.groups();
        start = new int[groups + 1];
        for (int group : items.group()) {
            start[group + 1]++;
        }
        for (int g = 0; g < groups; g++) {
            start[g + 1] += start[g];
        }
        members = new int[items.size()];
        int[] next = Arrays.copyOf(start, groups);
        for (int place = 0; place < items.size(); place++) {
            members[next[items.group()[place]]++] = place;
        }
    }

    /** Scores for one history. Only the touched groups are non-zero. */
    final class Match {

        private final float[] byGroup = new float[related.groups()];
        private final int[] touched;

        private Match(KnownHistory history) {
            int[] found = new int[64];
            int count = 0;
            for (int i = 0; i < history.size(); i++) {
                int group = items.group()[history.place(i)];
                if (group == 0) {
                    continue;
                }
                float weight = weight(history, i);
                if (byGroup[group] == 0) {
                    found = append(found, count++, group);
                }
                byGroup[group] += weight;
                for (int at = (int) related.pointer()[group]; at < related.pointer()[group + 1]; at++) {
                    int other = related.index()[at];
                    float add = weight * related.score()[at];
                    if (add <= 0) {
                        continue;
                    }
                    if (byGroup[other] == 0) {
                        found = append(found, count++, other);
                    }
                    byGroup[other] += add;
                }
            }
            touched = Arrays.copyOf(found, count);
        }

        float of(int place) {
            int group = items.group()[place];
            return group == 0 ? 0 : byGroup[group];
        }

        /** Best listings from the matching groups, best first. Popularity orders listings inside a group. */
        int[] best(int k, BitSet hidden) {
            TopK top = new TopK(k);
            for (int group : touched) {
                if (group == 0) {
                    continue;
                }
                float score = byGroup[group];
                for (int at = start[group]; at < start[group + 1]; at++) {
                    int place = members[at];
                    if (!hidden.get(place)) {
                        top.offer(place, score + popularityWeight * items.popularity()[place]);
                    }
                }
            }
            return top.drain();
        }
    }

    Match match(KnownHistory history) {
        return new Match(history);
    }

    float weight(KnownHistory history, int i) {
        int strength = Math.min(history.strength(i), actionWeights.length - 1);
        return (float) (Math.log1p(actionWeights[strength]) * Math.pow(recencyDecay, i));
    }

    /** How strongly one history entry alone points at a listing. */
    float contribution(KnownHistory history, int i, int place) {
        int from = items.group()[history.place(i)];
        int to = items.group()[place];
        if (from == 0 || to == 0) {
            return 0;
        }
        if (from == to) {
            return weight(history, i);
        }
        for (int at = (int) related.pointer()[from]; at < related.pointer()[from + 1]; at++) {
            if (related.index()[at] == to) {
                return weight(history, i) * related.score()[at];
            }
        }
        return 0;
    }

    private static int[] append(int[] values, int count, int value) {
        int[] out = count < values.length ? values : Arrays.copyOf(values, values.length * 2);
        out[count] = value;
        return out;
    }
}
