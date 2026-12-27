package com.xtri6.grimstorage.storage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * A machine on the network and everything it can make. Machines of the same kind that make the same things are one
 * entry; two of a kind with different cards are two.
 */
public record MachineKind(ItemStack icon, Component name, int count, List<BlockPos> where, Set<ItemKey> items, Set<BulkKey> bulk) {
    private record Same(Item machine, Set<ItemKey> items, Set<BulkKey> bulk) {}

    /** Adds the machines behind {@code byLink} to {@code first}, sorted by name. */
    static List<MachineKind> group(List<MachineKind> first, Map<MachineLink, List<Pattern>> byLink) {
        Map<Same, MachineKind> kinds = new HashMap<>();
        byLink.forEach((link, patterns) -> {
            Set<ItemKey> items = new HashSet<>();
            Set<BulkKey> bulk = new HashSet<>();
            for (Pattern p : patterns) {
                items.addAll(p.outputs().keySet());
                bulk.addAll(p.bulkOutputs().keySet());
            }
            ItemStack icon = link.machineIcon();
            if (icon.isEmpty() && link instanceof BlockEntity be) {
                icon = new ItemStack(be.getBlockState().getBlock());
            }
            if (icon.isEmpty()) {
                return;
            }
            Component name = link.machineName() == null ? icon.getHoverName() : link.machineName();
            List<BlockPos> where = new ArrayList<>();
            if (link instanceof BlockEntity be) {
                where.add(be.getBlockPos());
            }
            kinds.merge(new Same(icon.getItem(), items, bulk), new MachineKind(icon, name, 1, where, items, bulk), (a, b) -> {
                a.where.addAll(b.where);
                return new MachineKind(a.icon, a.name, a.count + 1, a.where, a.items, a.bulk);
            });
        });
        List<MachineKind> rest = new ArrayList<>(kinds.values());
        rest.sort(Comparator.<MachineKind, String>comparing(k -> k.name.getString()).thenComparing(k -> -k.items.size())
                .thenComparing(k -> k.where.isEmpty() ? BlockPos.ZERO : k.where.get(0)));
        List<MachineKind> out = new ArrayList<>(first);
        out.addAll(rest);
        return List.copyOf(out);
    }
}
