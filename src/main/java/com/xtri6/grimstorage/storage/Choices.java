package com.xtri6.grimstorage.storage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

import javax.annotation.Nullable;

/**
 * Picks a stored item for every ingredient that takes several. Two ingredients can take some of the same items (seeds
 * and crops, say), so the first may have to leave an item to the second.
 */
final class Choices {
    /** A stop for a recipe with many overlapping ingredients. */
    private static final int MAX_STEPS = 2000;

    private final Pattern pattern;
    private final ToLongFunction<ItemKey> have;
    private final List<ItemKey> open = new ArrayList<>();
    private final Map<ItemKey, ItemKey> picked = new LinkedHashMap<>();
    private final Map<ItemKey, Long> perRun = new HashMap<>();
    private int steps;

    private Choices(Pattern pattern, ToLongFunction<ItemKey> have) {
        this.pattern = pattern;
        this.have = have;
    }

    /**
     * For each ingredient with a choice, the stored item to use (best stocked first), so that one run is covered.
     * Null if storage can't cover a run. {@code pinned}: picks that are already made.
     */
    @Nullable
    static Map<ItemKey, ItemKey> fit(Pattern pattern, Map<ItemKey, ItemKey> pinned, ToLongFunction<ItemKey> have) {
        Choices c = new Choices(pattern, have);
        for (Map.Entry<ItemKey, Long> in : pattern.inputs().entrySet()) {
            ItemKey pin = pinned.get(in.getKey());
            if (pin != null) {
                c.picked.put(in.getKey(), pin);
                c.perRun.merge(pin, in.getValue(), Long::sum);
            } else if (pattern.alternatives().containsKey(in.getKey())) {
                c.open.add(in.getKey());
            } else {
                // no choice: may have to be made first, but what is stored is spoken for
                c.perRun.merge(in.getKey(), in.getValue(), Long::sum);
            }
        }
        return c.pick(0) ? c.picked : null;
    }

    private boolean pick(int i) {
        if (i >= open.size()) {
            return true;
        }
        ItemKey in = open.get(i);
        long need = pattern.inputs().get(in);
        record Option(ItemKey key, long left) {}
        List<Option> options = new ArrayList<>();
        long own = have.applyAsLong(in) - perRun.getOrDefault(in, 0L);
        if (own >= need) {
            options.add(new Option(in, own));
        }
        for (ItemKey a : pattern.alternatives().get(in)) {
            long left = have.applyAsLong(a) - perRun.getOrDefault(a, 0L);
            if (left >= need) {
                options.add(new Option(a, left));
            }
        }
        options.sort(Comparator.comparingLong(o -> -o.left()));
        for (Option o : options) {
            if (++steps > MAX_STEPS) {
                return false;
            }
            picked.put(in, o.key());
            perRun.merge(o.key(), need, Long::sum);
            if (pick(i + 1)) {
                return true;
            }
            perRun.merge(o.key(), -need, Long::sum);
            picked.remove(in);
        }
        return false;
    }
}
