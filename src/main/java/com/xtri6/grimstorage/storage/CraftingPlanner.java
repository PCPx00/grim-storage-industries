package com.xtri6.grimstorage.storage;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        return plan(network, key, amount, true);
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
            for (Pattern option : ordered) {
                tries++;
                Map<ItemKey, Long> savedAvailable = new HashMap<>(available);
                Map<ItemKey, Long> savedMissing = new LinkedHashMap<>(plan.missing);
                Map<BulkKey, Long> savedBulk = new HashMap<>(availableBulk);
                Map<BulkKey, Long> savedMissingBulk = new LinkedHashMap<>(plan.missingBulk);
                int savedSteps = plan.steps.size();
                boolean savedLoop = plan.loop;
                if (tryOption(option, key, amount) && plan.missing.equals(savedMissing) && plan.missingBulk.equals(savedMissingBulk) && !plan.loop) {
                    return true;
                }
                availableBulk.clear();
                availableBulk.putAll(savedBulk);
                plan.missingBulk.clear();
                plan.missingBulk.putAll(savedMissingBulk);
                available.clear();
                available.putAll(savedAvailable);
                plan.missing.clear();
                plan.missing.putAll(savedMissing);
                while (plan.steps.size() > savedSteps) {
                    plan.steps.remove(plan.steps.size() - 1);
                }
                plan.loop = savedLoop;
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
            have += Math.min(n, availableBulk.computeIfAbsent(in.getKey(), network::countBulk));
        }
        return need <= 0 ? 0 : have / need;
    }

    /** Most pieces one step is split into when no single variant of its ingredients covers it. */
    private static final int MAX_SPLITS = 8;

    private boolean tryOption(Pattern pattern, Object key, long amount) {
        long per = Math.max(1, pattern.amountOf(key));
        long times = (amount + per - 1) / per;
        if (pattern.alternatives().isEmpty()) {
            return run(pattern, key, times, amount);
        }
        // Ingredients with stand-ins (any mod's copper, any planks): use whichever is in storage. If no single one
        // covers every run, the step is split: so many runs with birch, the rest with oak.
        net.minecraft.world.level.Level level = network.server() == null ? null : network.server().overworld();
        boolean ok = true;
        long leftTimes = times;
        long leftAmount = amount;
        for (int round = 0; leftTimes > 0; round++) {
            Map<ItemKey, ItemKey> swaps = new LinkedHashMap<>();
            long chunk = leftTimes;
            for (Map.Entry<ItemKey, Long> in : pattern.inputs().entrySet()) {
                List<ItemKey> alts = pattern.alternatives().get(in.getKey());
                if (alts == null) {
                    continue;
                }
                ItemKey best = in.getKey();
                long bestHave = available(best);
                for (ItemKey a : alts) {
                    long h = available(a);
                    if (h > bestHave) {
                        best = a;
                        bestHave = h;
                    }
                }
                if (table != null && bestHave < in.getValue()) {
                    // not enough of any for a single run: the one that is easiest to make (birch planks, if there are birch logs)
                    best = easiest(in.getKey(), alts, best, in.getValue() * leftTimes);
                }
                if (!best.equals(in.getKey())) {
                    swaps.put(in.getKey(), best);
                }
                chunk = Math.min(chunk, bestHave / Math.max(1, in.getValue()));
            }
            if (chunk <= 0 || round >= MAX_SPLITS - 1) {
                // nothing (or not enough) of any of them: the rest is made with the most-stocked choice, crafting
                // what is short, so what's missing shows as the recipe's own item when nothing is there at all
                chunk = leftTimes;
            }
            Pattern use = swaps.isEmpty() ? pattern : pattern.substitute(swaps, level);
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

    private ItemKey easiest(ItemKey own, List<ItemKey> alts, ItemKey fallback, long amount) {
        ItemKey best = fallback;
        double most = 0;
        for (int i = -1; i < alts.size(); i++) {
            ItemKey k = i < 0 ? own : alts.get(i);
            if (!reach.has(k.item()) || path.contains(k)) {
                continue;
            }
            List<Pattern> ways = new ArrayList<>(network.patternsFor(k));
            ways.addAll(table.making(k, reach));
            for (Pattern p : ways) {
                // can be made at all counts a little, even when its own parts have to be made first
                double have = 0.01 + inStock(p, k, amount);
                if (have > most) {
                    most = have;
                    best = k;
                }
            }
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
