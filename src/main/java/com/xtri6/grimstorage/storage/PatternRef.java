package com.xtri6.grimstorage.storage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

/**
 * A saved description of a recipe in a crafting job: what goes in and what comes out (and which ingredients were
 * swapped for stand-ins). Patterns themselves live only while the network is loaded, so after a world load each job
 * step finds its recipe again by this description.
 */
final class PatternRef {
    private PatternRef() {}

    static CompoundTag save(Pattern pattern, HolderLookup.Provider registries) {
        Pattern root = pattern.root();
        CompoundTag tag = new CompoundTag();
        tag.putString("kind", root.kind().name());
        tag.put("in", items(root.inputs(), registries));
        tag.put("out", items(root.outputs(), registries));
        tag.put("bulkIn", bulk(root.bulkInputs(), registries));
        tag.put("bulkOut", bulk(root.bulkOutputs(), registries));
        ListTag swaps = new ListTag();
        pattern.swaps().forEach((from, to) -> {
            CompoundTag t = new CompoundTag();
            t.put("from", from.stack().save(registries));
            t.put("to", to.stack().save(registries));
            swaps.add(t);
        });
        tag.put("swaps", swaps);
        ListTag bulkSwaps = new ListTag();
        pattern.bulkSwaps().forEach((from, to) -> {
            CompoundTag t = new CompoundTag();
            t.put("from", bulk(Map.of(from, 1L), registries));
            t.put("to", bulk(Map.of(to, 1L), registries));
            bulkSwaps.add(t);
        });
        tag.put("bulkSwaps", bulkSwaps);
        return tag;
    }

    /** The recipe on the network that matches, or null if it isn't there (yet). */
    @Nullable
    static Pattern find(StorageNetwork network, CompoundTag tag) {
        if (network.server() == null) {
            return null;
        }
        HolderLookup.Provider registries = network.server().registryAccess();
        Map<ItemKey, Long> in = readItems(tag.getList("in", Tag.TAG_COMPOUND), registries);
        Map<ItemKey, Long> out = readItems(tag.getList("out", Tag.TAG_COMPOUND), registries);
        Map<BulkKey, Long> bulkIn = readBulk(tag.getList("bulkIn", Tag.TAG_COMPOUND), registries);
        Map<BulkKey, Long> bulkOut = readBulk(tag.getList("bulkOut", Tag.TAG_COMPOUND), registries);
        if (in == null || out == null || bulkIn == null || bulkOut == null) {
            return null;
        }
        List<Pattern> candidates;
        if (!out.isEmpty()) {
            ItemKey made = out.keySet().iterator().next();
            candidates = new java.util.ArrayList<>(network.patternsFor(made));
            TableRecipes table = tag.getString("kind").equals(Pattern.Kind.CRAFTING.name()) ? network.tableRecipes() : null;
            if (table != null) {
                candidates.addAll(table.making(made));
            }
        } else if (!bulkOut.isEmpty()) {
            candidates = network.patternsFor(bulkOut.keySet().iterator().next());
        } else {
            return null;
        }
        String kind = tag.getString("kind");
        Map<BulkKey, BulkKey> bulkSwaps = new LinkedHashMap<>();
        for (Tag t : tag.getList("bulkSwaps", Tag.TAG_COMPOUND)) {
            Map<BulkKey, Long> from = readBulk(((CompoundTag) t).getList("from", Tag.TAG_COMPOUND), registries);
            Map<BulkKey, Long> to = readBulk(((CompoundTag) t).getList("to", Tag.TAG_COMPOUND), registries);
            if (from == null || to == null || from.size() != 1 || to.size() != 1) {
                return null;
            }
            bulkSwaps.put(from.keySet().iterator().next(), to.keySet().iterator().next());
        }
        for (Pattern p : candidates) {
            if (p.kind().name().equals(kind) && p.inputs().equals(in) && p.outputs().equals(out)
                    && p.bulkInputs().equals(bulkIn) && p.bulkOutputs().equals(bulkOut)) {
                Map<ItemKey, ItemKey> swaps = new LinkedHashMap<>();
                for (Tag t : tag.getList("swaps", Tag.TAG_COMPOUND)) {
                    CompoundTag c = (CompoundTag) t;
                    ItemKey from = key(c.getCompound("from"), registries);
                    ItemKey to = key(c.getCompound("to"), registries);
                    if (from == null || to == null) {
                        return null;
                    }
                    swaps.put(from, to);
                }
                return swaps.isEmpty() && bulkSwaps.isEmpty() ? p : p.substitute(swaps, bulkSwaps, network.server().overworld());
            }
        }
        return kind.equals(Pattern.Kind.PROCESSING.name()) ? findByChoice(candidates, tag, in, out, bulkIn, bulkOut, bulkSwaps, registries) : null;
    }

    /**
     * A machine recipe whose ingredient is now listed under another of its choices (a mod was added, or this mod was
     * updated): the job goes on with the items it was planned with.
     */
    @Nullable
    private static Pattern findByChoice(List<Pattern> candidates, CompoundTag tag, Map<ItemKey, Long> in, Map<ItemKey, Long> out,
                                        Map<BulkKey, Long> bulkIn, Map<BulkKey, Long> bulkOut, Map<BulkKey, BulkKey> wasSwapped,
                                        HolderLookup.Provider registries) {
        Map<ItemKey, Long> planned = new LinkedHashMap<>(in);
        for (Tag t : tag.getList("swaps", Tag.TAG_COMPOUND)) {
            ItemKey from = key(((CompoundTag) t).getCompound("from"), registries);
            ItemKey to = key(((CompoundTag) t).getCompound("to"), registries);
            Long n = from == null ? null : planned.remove(from);
            if (to == null || n == null) {
                return null;
            }
            planned.merge(to, n, Long::sum);
        }
        Map<BulkKey, Long> plannedBulk = new LinkedHashMap<>();
        bulkIn.forEach((k, n) -> plannedBulk.merge(wasSwapped.getOrDefault(k, k), n, Long::sum));
        for (Pattern p : candidates) {
            if (p.kind() != Pattern.Kind.PROCESSING || p.inputs().size() != planned.size() || !p.outputs().equals(out)
                    || p.bulkInputs().size() != plannedBulk.size() || !p.bulkOutputs().equals(bulkOut)) {
                continue;
            }
            Map<BulkKey, BulkKey> bulkSwaps = new LinkedHashMap<>();
            if (!match(p.bulkInputs(), p.bulkAlternatives(), plannedBulk, bulkSwaps)) {
                continue;
            }
            Map<ItemKey, ItemKey> swaps = new LinkedHashMap<>();
            if (match(p.inputs(), p.alternatives(), planned, swaps)) {
                return swaps.isEmpty() && bulkSwaps.isEmpty() ? p : p.substitute(swaps, bulkSwaps, null);
            }
        }
        return null;
    }

    /** Whether {@code wanted} is what these inputs take, each as itself or as one of its choices ({@code swaps} gets which). */
    private static <K> boolean match(Map<K, Long> inputs, Map<K, List<K>> choices, Map<K, Long> wanted, Map<K, K> swaps) {
        Map<K, Long> rest = new LinkedHashMap<>(wanted);
        for (Map.Entry<K, Long> in : inputs.entrySet()) {
            if (rest.remove(in.getKey(), in.getValue())) {
                continue;
            }
            K used = null;
            for (K a : choices.getOrDefault(in.getKey(), List.of())) {
                if (rest.remove(a, in.getValue())) {
                    used = a;
                    break;
                }
            }
            if (used == null) {
                return false;
            }
            swaps.put(in.getKey(), used);
        }
        return rest.isEmpty();
    }

    private static ListTag items(Map<ItemKey, Long> map, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        map.forEach((k, n) -> {
            CompoundTag t = new CompoundTag();
            t.put("item", k.stack().save(registries));
            t.putLong("n", n);
            list.add(t);
        });
        return list;
    }

    private static ListTag bulk(Map<BulkKey, Long> map, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        map.forEach((k, n) -> {
            CompoundTag t = k.save(registries);
            t.putString("kind", k.kind().name());
            t.putLong("n", n);
            list.add(t);
        });
        return list;
    }

    @Nullable
    private static ItemKey key(CompoundTag tag, HolderLookup.Provider registries) {
        return ItemKey.of(ItemStack.parse(registries, tag).orElse(ItemStack.EMPTY));
    }

    @Nullable
    private static Map<ItemKey, Long> readItems(ListTag list, HolderLookup.Provider registries) {
        Map<ItemKey, Long> out = new LinkedHashMap<>();
        for (Tag t : list) {
            CompoundTag c = (CompoundTag) t;
            ItemKey k = key(c.getCompound("item"), registries);
            if (k == null) {
                // an item from a mod that's gone
                return null;
            }
            out.merge(k, c.getLong("n"), Long::sum);
        }
        return out;
    }

    @Nullable
    private static Map<BulkKey, Long> readBulk(ListTag list, HolderLookup.Provider registries) {
        Map<BulkKey, Long> out = new LinkedHashMap<>();
        for (Tag t : list) {
            CompoundTag c = (CompoundTag) t;
            BulkKind kind;
            try {
                kind = BulkKind.valueOf(c.getString("kind"));
            } catch (IllegalArgumentException e) {
                return null;
            }
            BulkKey k = BulkKey.load(kind, c, registries);
            if (k == null) {
                return null;
            }
            out.merge(k, c.getLong("n"), Long::sum);
        }
        return out;
    }
}
