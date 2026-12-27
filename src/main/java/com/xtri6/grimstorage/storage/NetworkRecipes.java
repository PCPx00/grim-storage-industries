package com.xtri6.grimstorage.storage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.xtri6.grimstorage.block.entity.AssemblerBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;

/** What a network can make: recipes by the item, fluid or chemical they give. */
final class NetworkRecipes {
    private Map<ItemKey, List<Pattern>> items = Map.of();
    /** Machine recipes by the fluid or chemical they make. */
    private Map<BulkKey, List<Pattern>> bulk = Map.of();
    private Set<ItemKey> explicit = Set.of();
    private List<MachineKind> machines = List.of();

    /** Every machine that makes something, identical ones together. */
    List<MachineKind> machines() {
        return machines;
    }

    Map<ItemKey, List<Pattern>> items() {
        return items;
    }

    Map<BulkKey, List<Pattern>> bulk() {
        return bulk;
    }

    /** Things made from Recipe Cards or Processing Cards (not only learned machine recipes). */
    Set<ItemKey> explicit() {
        return explicit;
    }

    /** Reads every card and learned recipe on the network again. */
    void rebuild(List<AssemblerBlockEntity> assemblers, List<MachineLink> processors) {
        Map<ItemKey, List<Pattern>> map = new HashMap<>();
        List<MachineKind> kinds = new ArrayList<>();
        for (AssemblerBlockEntity a : assemblers) {
            for (ItemStack card : a.cards()) {
                for (Pattern p : Pattern.craftingVariants(a.getLevel(), card)) {
                    map.computeIfAbsent(p.primary(), k -> new ArrayList<>()).add(p);
                }
            }
        }
        if (!assemblers.isEmpty() && !map.isEmpty()) {
            List<BlockPos> where = assemblers.stream().filter(a -> !a.cards().isEmpty()).map(a -> a.getBlockPos()).toList();
            ItemStack icon = new ItemStack(com.xtri6.grimstorage.Registration.ASSEMBLER.get());
            kinds.add(new MachineKind(icon, icon.getHoverName(), where.size(), where, new HashSet<>(map.keySet()), Set.of()));
        }
        Map<MachineLink, List<Pattern>> byLink = new java.util.LinkedHashMap<>();
        // Machine recipes: cards first, then what Machine Buses learned. The same recipe on several machines is one
        // pattern backed by all of them, so big jobs are shared out.
        List<Pattern> machine = new ArrayList<>();
        for (MachineLink proc : processors) {
            for (ItemStack card : proc.cards()) {
                Pattern p = Pattern.processing(card, proc);
                if (p != null) {
                    byLink.computeIfAbsent(proc, k -> new ArrayList<>()).add(p);
                    addMachinePattern(machine, p);
                }
            }
        }
        for (MachineLink proc : processors) {
            for (Pattern p : proc.learnedPatterns()) {
                byLink.computeIfAbsent(proc, k -> new ArrayList<>()).add(p);
                addMachinePattern(machine, p);
            }
        }
        Set<ItemKey> explicit = new HashSet<>(map.keySet());
        Map<BulkKey, List<Pattern>> bulk = new HashMap<>();
        for (Pattern p : machine) {
            for (ItemKey out : p.outputs().keySet()) {
                map.computeIfAbsent(out, k -> new ArrayList<>()).add(p);
                if (!p.learned()) {
                    explicit.add(out);
                }
            }
            for (BulkKey out : p.bulkOutputs().keySet()) {
                bulk.computeIfAbsent(out, k -> new ArrayList<>()).add(p);
            }
        }
        this.machines = MachineKind.group(kinds, byLink);
        this.items = map;
        this.bulk = bulk;
        this.explicit = explicit;
    }

    private static void addMachinePattern(List<Pattern> list, Pattern p) {
        for (Pattern q : list) {
            if (q.sameRecipe(p)) {
                q.addMachines(p);
                return;
            }
        }
        list.add(p);
    }
}
