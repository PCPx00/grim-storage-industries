package com.xtri6.grimstorage.storage;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

/**
 * Works out the full crafting tree for a request against a snapshot of the network: uses what is stored
 * first, crafts what is missing (recursively), and reports anything that can neither be found nor crafted.
 * Steps come out bottom-up, so running them in order always makes ingredients before they are needed.
 */
public final class CraftingPlanner {
    private static final int MAX_DEPTH = 32;

    public record Step(Pattern pattern, long times) {}

    public static final class Plan {
        private final List<Step> steps = new ArrayList<>();
        private final Map<ItemKey, Long> missing = new LinkedHashMap<>();
        private final Map<ItemKey, Long> used = new LinkedHashMap<>();
        private final Map<BulkKey, Long> missingBulk = new LinkedHashMap<>();

        /** Fluids and chemicals a machine step needs that storage doesn't have enough of. */
        public Map<BulkKey, Long> missingBulk() {
            return missingBulk;
        }
        private boolean loop;

        /** What the plan takes out of storage. */
        public Map<ItemKey, Long> used() {
            return used;
        }

        public List<Step> steps() {
            return steps;
        }

        public Map<ItemKey, Long> missing() {
            return missing;
        }

        public boolean loop() {
            return loop;
        }

        public boolean ok() {
            return missing.isEmpty() && missingBulk.isEmpty() && !loop && !steps.isEmpty();
        }
    }

    private final StorageNetwork network;
    /** When the usual plan runs short: start with another of the ways to make each thing, so what two of them share goes further. */
    private int turn;
    private final Map<ItemKey, Long> stored;
    /** What the plan has changed so far: items whose amount is no longer what storage holds. */
    private final Map<ItemKey, Long> available = new HashMap<>();
    /** Crafting table recipes, and what they can make from what is stored. Null: cards and machines only. */
    private final TableRecipes table;
    private final TableRecipes.Reach reach;
    /** Ways tried so far. */
    private int tries;
    /** Crafting table recipes in the current path. */
    private int inTable;
    /** Fluids and chemicals in storage, used up as the plan takes them. */
    private final Map<BulkKey, Long> availableBulk = new HashMap<>();
    private final Deque<Object> path = new ArrayDeque<>();
    private final Plan plan = new Plan();

    private CraftingPlanner(StorageNetwork network, boolean useTable) {
        this.network = network;
        this.stored = network.contents();
        this.table = useTable ? network.tableRecipes() : null;
        this.reach = table == null ? null : network.reach(table);
    }

    private long available(ItemKey key) {
        Long changed = available.get(key);
        return changed != null ? changed : stored.getOrDefault(key, 0L);
    }

    /** Plans crafting exactly {@code amount} of {@code key} (stock of that item itself is not used). */
    public static Plan plan(StorageNetwork network, ItemKey key, long amount) {
        Plan whole = plan(network, key, amount, true);
        if (whole.ok()) {
            return whole;
        }
        long stop = System.nanoTime() + extraNanos;
        for (int turn = 0; turn < 2; turn++) {
            CraftingPlanner one = new CraftingPlanner(network, true);
            one.turn = turn;
            one.craft(key, 1);
            if (!one.plan.ok()) {
                // not even one this way
                continue;
            }
            if (amount == 1) {
                return one.finish();
            }
            if (System.nanoTime() > stop) {
                break;
            }
            if (turn > 0) {
                CraftingPlanner other = new CraftingPlanner(network, true);
                other.turn = turn;
                other.craft(key, amount);
                if (other.plan.ok()) {
                    return other.finish();
                }
            }
            Plan parts = inParts(network, key, amount, turn, stop);
            if (parts != null) {
                return parts;
            }
        }
        return whole;
    }

    /** Most parts tried, and most ways tried in all of them, before an order counts as impossible. */
    private static final int MAX_PARTS = 48;
    private static final int MAX_PART_TRIES = 400;
    /** The longest an order that looks impossible is looked at again. Not final for the check. */
    public static long extraNanos = 30_000_000;

    /**
     * The same order planned a part at a time. In one go a way of making an ingredient is picked for the whole amount and
     * may run short; here every part picks again from what the parts before it left. Null if that doesn't work either.
     */
    @Nullable
    private static Plan inParts(StorageNetwork network, ItemKey key, long amount, int turn, long stop) {
        CraftingPlanner planner = new CraftingPlanner(network, true);
        planner.turn = turn;
        long part = Math.max(1, amount / 2);
        long left = amount;
        int spent = 0;
        for (int i = 0; i < MAX_PARTS && left > 0 && spent <= MAX_PART_TRIES && System.nanoTime() < stop; i++) {
            Saved saved = planner.new Saved();
            planner.tries = 0;
            boolean ok = planner.craft(key, part) && saved.nothingNewMissing();
            spent += planner.tries;
            if (ok) {
                left -= part;
                part = left;
                continue;
            }
            planner.restore(saved);
            if (part <= 1) {
                return null;
            } else {
                part /= 2;
            }
        }
        return left <= 0 ? planner.finish() : null;
    }

    private void restore(Saved saved) {
        saved.restore();
    }

    /** {@code table}: may also use crafting table recipes nobody made a card for. */
    public static Plan plan(StorageNetwork network, ItemKey key, long amount, boolean table) {
        CraftingPlanner planner = new CraftingPlanner(network, table);
        planner.craft(key, amount);
        return planner.finish();
    }

    /** Plans {@code times} runs of one exact recipe, whatever other ways there are to make the same thing. */
    public static Plan plan(StorageNetwork network, Pattern pattern, long times) {
        CraftingPlanner planner = new CraftingPlanner(network, true);
        planner.run(pattern, pattern.primaryKey(), times, pattern.primaryAmount() * times);
        return planner.finish();
    }

    private Plan finish() {
        available.forEach((k, left) -> {
            long had = stored.getOrDefault(k, 0L);
            if (left < had) {
                plan.used.put(k, had - left);
            }
        });
        return plan;
    }

    /**
     * Fluids and chemicals come from storage first; what is missing is made by machines that make it (a Chemical
     * Washer making clean slurry, say), so long chains of machines plan in one go.
     */
    private boolean needBulk(BulkKey key, long amount) {
        long have = availableBulk.computeIfAbsent(key, network::countBulk);
        long take = Math.min(have, amount);
        availableBulk.put(key, have - take);
        long rest = amount - take;
        if (rest <= 0) {
            return true;
        }
        if (network.patternsFor(key).isEmpty()) {
            plan.missingBulk.merge(key, rest, Long::sum);
            return false;
        }
        return craft(key, rest);
    }

    private boolean need(ItemKey key, long amount) {
        long have = available(key);
        long take = Math.min(have, amount);
        if (take > 0) {
            available.put(key, have - take);
        }
        long rest = amount - take;
        return rest <= 0 || craft(key, rest);
    }

    /** Makes {@code amount} of an item ({@link ItemKey}) or a fluid / chemical ({@link BulkKey}). */
    private boolean craft(Object key, long amount) {
        List<Pattern> options = key instanceof BulkKey b ? network.patternsFor(b) : network.patternsFor((ItemKey) key);
        // cards and machines go first; then what a crafting table can do
        List<Pattern> fromTable = key instanceof ItemKey k ? tableOptions(k, amount) : List.of();
        if (options.isEmpty() && fromTable.isEmpty()) {
            if (table != null && path.isEmpty() && key instanceof ItemKey k) {
                // it was asked for, but something it takes can't be had: show what
                Pattern closest = table.making(k).stream().max(java.util.Comparator.comparingDouble(o -> inStock(o, key, amount))).orElse(null);
                if (closest != null) {
                    return tryOption(closest, key, amount);
                }
            }
            missing(key, amount);
            return false;
        }
        if (path.contains(key) || path.size() >= MAX_DEPTH) {
            // going round between table recipes (ingot, block, ingot) only means it is missing
            plan.loop |= inTable == 0;
            missing(key, amount);
            return false;
        }
        // Several ways to make it (a furnace and a crafting recipe, say): use the first one that works with what is
        // in storage, and only report missing items if none of them do.
        if (options.size() + fromTable.size() > 1) {
            // try first the ways whose ingredients are already in storage ("any planks": the planks you have), so
            // the first try usually works and big trees stay quick to plan
            List<Pattern> ordered = new java.util.ArrayList<>(options);
            if (ordered.size() > 1) {
                ordered.sort(java.util.Comparator.comparingDouble(o -> -inStock(o, key, amount)));
            }
            ordered.addAll(fromTable);
            java.util.Collections.rotate(ordered, -turn);
            for (Pattern option : ordered) {
                tries++;
                Saved saved = new Saved();
                if (tryOption(option, key, amount) && saved.nothingNewMissing()) {
                    return true;
                }
                saved.restore();
            }
            if (together(ordered, key, amount)) {
                return true;
            }
        }
        if (options.isEmpty() && !path.isEmpty() && fromTable.size() > 1) {
            // none of the ways works out: this is what's missing, not the parts of one way picked at random
            missing(key, amount);
            return false;
        }
        return tryOption(options.isEmpty() ? fromTable.get(0) : options.get(0), key, amount);
    }

    /** After this many tries the plan sticks to cards, machines and storage. */
    private static final int MAX_TABLE_TRIES = 2000;
    /** Most ways to make one item on a crafting table that are tried. */
    private static final int MAX_TABLE_OPTIONS = 6;

    /** Crafting table recipes for an item that can work out: everything they take is stored or can be made. Best stocked first. */
    private List<Pattern> tableOptions(ItemKey key, long amount) {
        if (table == null || tries > MAX_TABLE_TRIES || path.contains(key)) {
            return List.of();
        }
        List<Pattern> all = table.making(key, reach);
        all.removeIf(p -> {
            for (ItemKey in : p.inputs().keySet()) {
                // undoing the step that asked for it (nuggets from the ingot the nuggets are for)
                if (path.contains(in) && available(in) <= 0) {
                    return true;
                }
            }
            return false;
        });
        if (all.size() > 1) {
            Map<Pattern, Double> have = new java.util.IdentityHashMap<>();
            all.forEach(p -> have.put(p, inStock(p, key, amount)));
            all.sort(java.util.Comparator.comparingDouble(p -> -have.get(p)));
        }
        return all.size() > MAX_TABLE_OPTIONS ? all.subList(0, MAX_TABLE_OPTIONS) : all;
    }

    private void missing(Object key, long amount) {
        if (key instanceof BulkKey b) {
            plan.missingBulk.merge(b, amount, Long::sum);
        } else {
            plan.missing.merge((ItemKey) key, amount, Long::sum);
        }
    }

    /** 0..1: how much of this way's ingredients for {@code amount} are in storage right now. */
    private double inStock(Pattern p, Object key, long amount) {
        long per = Math.max(1, p.amountOf(key));
        long times = (amount + per - 1) / per;
        double have = 0, need = 0;
        for (Map.Entry<ItemKey, Long> in : p.inputs().entrySet()) {
            long n = in.getValue() * times;
            need += n;
            long stock = available(in.getKey());
            for (ItemKey alt : p.alternatives().getOrDefault(in.getKey(), List.of())) {
                stock += available(alt);
            }
            have += Math.min(n, stock);
        }
        for (Map.Entry<BulkKey, Long> in : p.bulkInputs().entrySet()) {
            long n = in.getValue() * times;
            need += n;
            long stock = availableBulk(in.getKey());
            for (BulkKey alt : p.bulkAlternatives().getOrDefault(in.getKey(), List.of())) {
                stock = Math.max(stock, availableBulk(alt));
            }
            have += Math.min(n, stock);
        }
        return need <= 0 ? 0 : have / need;
    }

    /** The plan as it is now, to go back to when a way doesn't work out. */
    private final class Saved {
        private final Map<ItemKey, Long> items = new HashMap<>(available);
        private final Map<BulkKey, Long> bulk = new HashMap<>(availableBulk);
        private final Map<ItemKey, Long> missing = new LinkedHashMap<>(plan.missing);
        private final Map<BulkKey, Long> missingBulk = new LinkedHashMap<>(plan.missingBulk);
        private final int steps = plan.steps.size();
        private final boolean loop = plan.loop;

        boolean nothingNewMissing() {
            return !plan.loop && plan.missing.equals(missing) && plan.missingBulk.equals(missingBulk);
        }

        void restore() {
            available.clear();
            available.putAll(items);
            availableBulk.clear();
            availableBulk.putAll(bulk);
            plan.missing.clear();
            plan.missing.putAll(missing);
            plan.missingBulk.clear();
            plan.missingBulk.putAll(missingBulk);
            while (plan.steps.size() > steps) {
                plan.steps.remove(plan.steps.size() - 1);
            }
            plan.loop = loop;
        }
    }

    /** Working out a split between recipes: what it needs isn't split again. */
    private boolean splitting;
    /** After this many tries nothing is split between recipes any more, so a hopeless order is answered quickly. */
    private static final int MAX_SPLIT_TRIES = 150;

    /**
     * No single recipe covers the whole amount: as much as each of them can make, one after another (some alloys from
     * dust, the rest from enriched diamonds). False, with the plan as it was, if that isn't enough either.
     */
    private boolean together(List<Pattern> ways, Object key, long amount) {
        if (splitting || tries > MAX_SPLIT_TRIES) {
            return false;
        }
        Saved before = new Saved();
        splitting = true;
        long left = amount;
        for (Pattern way : ways) {
            long per = Math.max(1, way.amountOf(key));
            long low = 0;
            long high = (left + per - 1) / per;
            if (high <= 0 || tries > MAX_SPLIT_TRIES || !works(way, key, Math.min(left, per))) {
                continue;
            }
            low = 1;
            // most of it, by halves
            while (high - low > 0 && tries <= MAX_SPLIT_TRIES) {
                long mid = low + (high - low + 1) / 2;
                if (works(way, key, Math.min(left, per * mid))) {
                    low = mid;
                } else {
                    high = mid - 1;
                }
            }
            long part = Math.min(left, per * low);
            tryOption(way, key, part);
            left -= part;
            if (left <= 0) {
                break;
            }
        }
        splitting = false;
        if (left <= 0 && before.nothingNewMissing()) {
            return true;
        }
        before.restore();
        return false;
    }

    private boolean works(Pattern way, Object key, long amount) {
        tries++;
        Saved saved = new Saved();
        boolean ok = tryOption(way, key, amount) && saved.nothingNewMissing();
        saved.restore();
        return ok;
    }

    /** Most pieces one step is split into when no single variant of its ingredients covers it. */
    private static final int MAX_SPLITS = 32;
    /** Most different choices tried for ingredients that have to be made first. */
    private static final int MAX_CHOICES = 5;

    private boolean tryOption(Pattern pattern, Object key, long amount) {
        // choices that had to be guessed (none stored, several could be made): if a guess fails, try the next one
        java.util.Set<Object> avoid = new java.util.HashSet<>();
        for (int i = 0; i < MAX_CHOICES; i++) {
            Saved saved = new Saved();
            java.util.Set<Object> guessed = new java.util.HashSet<>();
            boolean ok = tryChoices(pattern, key, amount, avoid, guessed);
            if (ok && saved.nothingNewMissing() || i == 0 && guessed.isEmpty() || tries > MAX_TABLE_TRIES) {
                return ok;
            }
            saved.restore();
            if (guessed.isEmpty()) {
                break;
            }
            tries++;
            avoid.addAll(guessed);
        }
        return tryChoices(pattern, key, amount, java.util.Set.of(), new java.util.HashSet<>());
    }

    private boolean tryChoices(Pattern pattern, Object key, long amount, java.util.Set<Object> avoid, java.util.Set<Object> guessed) {
        long per = Math.max(1, pattern.amountOf(key));
        long times = (amount + per - 1) / per;
        if (pattern.alternatives().isEmpty() && pattern.bulkAlternatives().isEmpty()) {
            return run(pattern, key, times, amount);
        }
        // Ingredients with stand-ins (any mod's copper, any planks): use whichever is in storage. If no single one
        // covers every run, the step is split: so many runs with birch, the rest with oak.
        net.minecraft.world.level.Level level = network.server() == null ? null : network.server().overworld();
        // one fluid or chemical for all runs: a second kind would be stuck behind the first in the machine's tank
        Map<BulkKey, BulkKey> bulkSwaps = bulkChoices(pattern, times, avoid, guessed);
        boolean ok = true;
        long leftTimes = times;
        long leftAmount = amount;
        for (int round = 0; leftTimes > 0; round++) {
            Map<ItemKey, ItemKey> swaps = new LinkedHashMap<>();
            // what one run takes so far, so two ingredients don't both count on the same few items
            Map<ItemKey, Long> perRun = new HashMap<>();
            for (Map.Entry<ItemKey, Long> in : pattern.inputs().entrySet()) {
                List<ItemKey> alts = pattern.alternatives().get(in.getKey());
                if (alts == null) {
                    perRun.merge(in.getKey(), in.getValue(), Long::sum);
                }
            }
            Map<ItemKey, ItemKey> fit = pattern.alternatives().isEmpty() ? null : Choices.fit(pattern, Map.of(), this::available);
            for (Map.Entry<ItemKey, Long> in : pattern.inputs().entrySet()) {
                List<ItemKey> alts = pattern.alternatives().get(in.getKey());
                if (alts == null) {
                    continue;
                }
                if (fit != null) {
                    ItemKey use = fit.get(in.getKey());
                    if (!use.equals(in.getKey())) {
                        swaps.put(in.getKey(), use);
                    }
                    perRun.merge(use, in.getValue(), Long::sum);
                    continue;
                }
                ItemKey best = in.getKey();
                long bestHave = available(best) - perRun.getOrDefault(best, 0L);
                for (ItemKey a : alts) {
                    long h = available(a) - perRun.getOrDefault(a, 0L);
                    if (h > bestHave) {
                        best = a;
                        bestHave = h;
                    }
                }
                if (bestHave < in.getValue()) {
                    // not enough of any for a single run: the one that is easiest to make (birch planks, if there are birch logs)
                    best = easiest(in.getKey(), alts, best, in.getValue() * leftTimes, avoid, guessed);
                }
                if (!best.equals(in.getKey())) {
                    swaps.put(in.getKey(), best);
                }
                perRun.merge(best, in.getValue(), Long::sum);
            }
            long chunk = leftTimes;
            for (ItemKey in : pattern.alternatives().keySet()) {
                ItemKey used = swaps.getOrDefault(in, in);
                chunk = Math.min(chunk, available(used) / Math.max(1, perRun.getOrDefault(used, 1L)));
            }
            if (chunk <= 0 || round >= MAX_SPLITS - 1) {
                // nothing (or not enough) of any of them: the rest is made with the most-stocked choice, crafting
                // what is short, so what's missing shows as the recipe's own item when nothing is there at all
                chunk = leftTimes;
            }
            Pattern use = swaps.isEmpty() && bulkSwaps.isEmpty() ? pattern : pattern.substitute(swaps, bulkSwaps, level);
            if (use == null) {
                use = pattern;
            }
            long chunkAmount = Math.min(leftAmount, per * chunk);
            ok &= run(use, key, chunk, chunkAmount);
            leftTimes -= chunk;
            leftAmount -= chunkAmount;
        }
        return ok;
    }

    private long availableBulk(BulkKey key) {
        return availableBulk.computeIfAbsent(key, network::countBulk);
    }

    /** For each fluid or chemical with others that do as well: the one there is enough of, or else one that can be made. */
    private Map<BulkKey, BulkKey> bulkChoices(Pattern pattern, long times, java.util.Set<Object> avoid, java.util.Set<Object> guessed) {
        Map<BulkKey, BulkKey> swaps = new LinkedHashMap<>();
        pattern.bulkAlternatives().forEach((own, alts) -> {
            long need = pattern.bulkInputs().getOrDefault(own, 0L) * times;
            List<BulkKey> all = new ArrayList<>(alts.size() + 1);
            all.add(own);
            all.addAll(alts);
            BulkKey best = own;
            for (BulkKey k : all) {
                if (availableBulk(k) > availableBulk(best)) {
                    best = k;
                }
            }
            if (availableBulk(best) < need) {
                List<BulkKey> made = all.stream().filter(k -> !avoid.contains(k) && !path.contains(k) && !network.patternsFor(k).isEmpty())
                        .sorted(java.util.Comparator.comparingLong(k -> -availableBulk(k))).toList();
                if (!made.isEmpty()) {
                    best = made.get(0);
                    if (made.size() > 1) {
                        guessed.add(best);
                    }
                }
            }
            if (!best.equals(own)) {
                swaps.put(own, best);
            }
        });
        return swaps;
    }

    /** Of an ingredient's choices, the one whose own ingredients are best stocked. */
    private ItemKey easiest(ItemKey own, List<ItemKey> alts, ItemKey fallback, long amount, java.util.Set<Object> avoid, java.util.Set<Object> guessed) {
        ItemKey best = fallback;
        double most = 0;
        int could = 0;
        for (int i = -1; i < alts.size(); i++) {
            ItemKey k = i < 0 ? own : alts.get(i);
            if (reach != null && !reach.has(k.item()) || path.contains(k) || avoid.contains(k)) {
                continue;
            }
            List<Pattern> ways = new ArrayList<>(network.patternsFor(k));
            if (table != null) {
                ways.addAll(table.making(k, reach));
            }
            double top = 0;
            for (Pattern p : ways) {
                // can be made at all counts a little, even when its own parts have to be made first
                top = Math.max(top, 0.01 + inStock(p, k, amount));
                if (top > 1) {
                    break;
                }
            }
            could += top > 0 ? 1 : 0;
            if (top > most) {
                most = top;
                best = k;
            }
        }
        if (could > 1) {
            guessed.add(best);
        }
        return best;
    }

    /** Plans {@code times} runs of one exact pattern making {@code amount} of {@code key}. */
    private boolean run(Pattern pattern, Object key, long times, long amount) {
        path.push(key);
        inTable += pattern.isTable() ? 1 : 0;
        boolean ok = true;
        for (Map.Entry<ItemKey, Long> in : pattern.inputs().entrySet()) {
            ok &= need(in.getKey(), in.getValue() * times);
        }
        for (Map.Entry<BulkKey, Long> in : pattern.bulkInputs().entrySet()) {
            ok &= needBulk(in.getKey(), in.getValue() * times);
        }
        path.pop();
        inTable -= pattern.isTable() ? 1 : 0;

        plan.steps.add(new Step(pattern, times));
        // Anything made beyond what was asked (and any by-products) is available to later steps.
        for (Map.Entry<ItemKey, Long> out : pattern.outputs().entrySet()) {
            long made = out.getValue() * times - (out.getKey().equals(key) ? amount : 0);
            if (made > 0) {
                available.put(out.getKey(), available(out.getKey()) + made);
            }
        }
        for (Map.Entry<BulkKey, Long> out : pattern.bulkOutputs().entrySet()) {
            long made = out.getValue() * times - (out.getKey().equals(key) ? amount : 0);
            if (made > 0) {
                availableBulk.computeIfAbsent(out.getKey(), network::countBulk);
                availableBulk.merge(out.getKey(), made, Long::sum);
            }
        }
        return ok;
    }
}
