package com.xtri6.grimstorage.storage;

/**
 * Finds the most of an item a network can make right now, by planning ever bigger orders until one fails and then
 * closing in on the last that works. Each try is a full plan, so the number is exactly what the order window accepts;
 * the tries are spread over ticks.
 */
public final class MaxSearch {
    /** The most one order can be. */
    public static final int LIMIT = 1_000_000;

    private final ItemKey key;
    /** The biggest amount that worked, and the smallest that did not. */
    private int good;
    private int bad = LIMIT + 1;
    private int guess;
    private int step = 1;

    /** {@code guess}: where to start, the last answer if there was one. */
    public MaxSearch(ItemKey key, int guess) {
        this.key = key;
        this.guess = Math.max(1, Math.min(LIMIT, guess));
    }

    public ItemKey key() {
        return key;
    }

    public int max() {
        return good;
    }

    /** Tries amounts for about this long. True once {@link #max} is the answer. */
    public boolean run(StorageNetwork network, long nanos) {
        long start = System.nanoTime();
        while (bad - good > 1) {
            if (CraftingPlanner.plan(network, key, guess).ok()) {
                good = guess;
                // nothing failed yet: take bigger and bigger steps up
                guess = bad > LIMIT ? (int) Math.min(LIMIT, (long) good + step) : good + (bad - good) / 2;
            } else {
                bad = guess;
                // nothing worked yet: the same on the way down
                guess = good == 0 ? Math.max(1, bad - step) : good + (bad - good) / 2;
            }
            step = Math.min(LIMIT, step * 2);
            if (System.nanoTime() - start > nanos) {
                return bad - good <= 1;
            }
        }
        return true;
    }
}
