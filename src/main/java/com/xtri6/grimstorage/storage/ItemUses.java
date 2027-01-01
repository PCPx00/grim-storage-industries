package com.xtri6.grimstorage.storage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import net.minecraft.world.level.Level;

/** "What can this become?": every recipe on a network that takes an item, and orders for one exact recipe. */
public final class ItemUses {
    /** Most runs one order can have. */
    public static final long MAX_RUNS = 1_000_000;
    /** How many recipes short of another ingredient are checked for whether the network can make it. */
    private static final int MAX_CHECKS = 40;
    /** Most crafting table recipes looked at (iron goes into thousands in a big pack); the ones that can be made come first. */
    private static final int MAX_TABLE = 400;

    private ItemUses() {}

    /**
     * One way to use an item.
     *
     * @param root    the recipe as the network knows it
     * @param pattern the same recipe with the item in it (and the best stocked choice of every other ingredient)
     * @param perRun  how many of the item one run takes
     * @param runs    how many runs storage covers right now
     * @param ready   it can be started: storage covers a run, or the network can make what is short
     */
    public record Use(Pattern root, Pattern pattern, long perRun, long runs, boolean ready) {}

    /** How many of an item are free to use: what is stored, less what running jobs still take. */
    public static long free(StorageNetwork net, ItemKey key) {
        return Math.max(0, net.count(key) - net.pendingUse(key));
    }

    /** Every recipe on the network that takes {@code key}, those that can start now first. */
    public static List<Use> find(StorageNetwork net, ItemKey key) {
        Set<Pattern> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<Object> shown = new HashSet<>();
        List<Use> uses = new ArrayList<>();
        long free = free(net, key);
        List<List<Pattern>> known = net.allPatterns();
        TableRecipes table = net.tableRecipes();
        if (table != null) {
            known.add(table.using(key.item(), net.reach(table), MAX_TABLE));
        }
        for (List<Pattern> list : known) {
            for (Pattern p : list) {
                if (!takes(p, key) || !seen.add(p)) {
                    continue;
                }
                Pattern with = with(net, p, key);
                // a card's "any planks" recipe is on the network once per kind of planks: show it once
                if (with == null || !shown.add(with.recipeId())) {
                    continue;
                }
                long per = Math.max(1, with.inputs().getOrDefault(key, 1L));
                long runs = stocked(net, with, key, free);
                uses.add(new Use(p, with, per, runs, runs > 0));
            }
        }
        int checks = 0;
        for (int i = 0; i < uses.size() && checks < MAX_CHECKS; i++) {
            Use u = uses.get(i);
            if (!u.ready && free >= u.perRun) {
                checks++;
                if (CraftingPlanner.plan(net, u.pattern, 1).ok()) {
                    uses.set(i, new Use(u.root, u.pattern, u.perRun, 0, true));
                }
            }
        }
        uses.sort(Comparator.comparing((Use u) -> !u.ready)
                .thenComparing(u -> u.pattern.inputs().size() + u.pattern.bulkInputs().size())
                .thenComparing(u -> Pattern.nameOf(u.pattern.primaryKey()).getString()));
        return uses;
    }

    /** The most runs that can be started now, making other ingredients that are short if the network can. */
    public static long most(StorageNetwork net, Use use, ItemKey key) {
        long top = Math.min(MAX_RUNS, free(net, key) / use.perRun);
        if (top <= 0 || CraftingPlanner.plan(net, use.pattern, top).ok()) {
            return top;
        }
        long low = 0;
        long high = top;
        while (high - low > 1) {
            long mid = (low + high) >>> 1;
            if (CraftingPlanner.plan(net, use.pattern, mid).ok()) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return low;
    }

    /** What to show for a job making this recipe's main output. Fluids and chemicals show as a named container. */
    public static ItemKey target(Pattern p) {
        if (p.primaryKey() instanceof ItemKey k) {
            return k;
        }
        // the name also keeps it apart from a real bucket, so nothing counts it as buckets being crafted
        net.minecraft.world.item.ItemStack icon = p.icon();
        icon.set(net.minecraft.core.component.DataComponents.ITEM_NAME, Pattern.nameOf(p.primaryKey()));
        return ItemKey.of(icon);
    }

    private static boolean takes(Pattern p, ItemKey key) {
        if (p.inputs().containsKey(key)) {
            return true;
        }
        for (List<ItemKey> alts : p.alternatives().values()) {
            if (alts.contains(key)) {
                return true;
            }
        }
        return false;
    }

    /** The recipe with {@code key} wherever it fits, and whatever is stocked most for the other ingredients. */
    @Nullable
    private static Pattern with(StorageNetwork net, Pattern p, ItemKey key) {
        boolean direct = p.inputs().containsKey(key);
        Map<ItemKey, ItemKey> swaps = new LinkedHashMap<>();
        Map<ItemKey, ItemKey> fit = null;
        long free = free(net, key);
        for (ItemKey in : p.inputs().keySet()) {
            // the item in each place it fits, until storage covers the rest
            if (fit == null && (in.equals(key) || p.alternatives().getOrDefault(in, List.of()).contains(key)) && free >= p.inputs().get(in)) {
                fit = Choices.fit(p, Map.of(in, key), k -> k.equals(key) ? free : net.count(k));
            }
        }
        if (fit != null) {
            fit.forEach((in, used) -> {
                if (!in.equals(used)) {
                    swaps.put(in, used);
                }
            });
        }
        for (ItemKey in : fit != null ? java.util.Set.<ItemKey>of() : p.inputs().keySet()) {
            List<ItemKey> alts = p.alternatives().getOrDefault(in, List.of());
            if (in.equals(key) || alts.isEmpty()) {
                continue;
            }
            if (!direct && alts.contains(key)) {
                swaps.put(in, key);
                continue;
            }
            ItemKey best = in;
            long most = net.count(in);
            for (ItemKey a : alts) {
                long n = a.equals(key) ? 0 : net.count(a);
                if (n > most) {
                    best = a;
                    most = n;
                }
            }
            if (most <= 0 && net.patternsFor(in).isEmpty()) {
                // none stored: one the network can make
                for (ItemKey a : alts) {
                    if (!a.equals(key) && !net.patternsFor(a).isEmpty()) {
                        best = a;
                        break;
                    }
                }
            }
            if (!best.equals(in)) {
                swaps.put(in, best);
            }
        }
        Map<BulkKey, BulkKey> bulkSwaps = new LinkedHashMap<>();
        p.bulkAlternatives().forEach((in, alts) -> {
            BulkKey best = in;
            long most = net.countBulk(in);
            for (BulkKey a : alts) {
                long n = net.countBulk(a);
                if (n > most || most <= 0 && net.patternsFor(best).isEmpty() && !net.patternsFor(a).isEmpty()) {
                    best = a;
                    most = n;
                }
            }
            if (!best.equals(in)) {
                bulkSwaps.put(in, best);
            }
        });
        if (swaps.isEmpty() && bulkSwaps.isEmpty()) {
            return p;
        }
        Level level = net.server() == null ? null : net.server().overworld();
        return p.substitute(swaps, bulkSwaps, level);
    }

    private static long stocked(StorageNetwork net, Pattern p, ItemKey key, long free) {
        long runs = MAX_RUNS;
        for (Map.Entry<ItemKey, Long> in : p.inputs().entrySet()) {
            long have = in.getKey().equals(key) ? free : net.count(in.getKey());
            runs = Math.min(runs, have / Math.max(1, in.getValue()));
        }
        for (Map.Entry<BulkKey, Long> in : p.bulkInputs().entrySet()) {
            runs = Math.min(runs, net.countBulk(in.getKey()) / Math.max(1, in.getValue()));
        }
        return runs;
    }
}
