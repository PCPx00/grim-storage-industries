package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.BalanceConfig;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.storage.ItemKey;
import com.xtri6.grimstorage.storage.TableRecipes;

import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** The crafting table's recipes as the terminal shows them, read from the recipes this client already has. */
final class TableList {
    /** The crafting table as an entry in the machine list; null while it is still being read or is switched off. */
    @Nullable
    private static TerminalMenu.Machine machine;
    /** Its items by name, so a long list is sorted once. */
    private static List<ItemKey> byName = List.of();
    @Nullable
    private static TableRecipes source;
    /** Goes up when the recipes change, so an open terminal lists them again. */
    static int revision;

    private TableList() {}

    /** Every client tick: reads some recipes. */
    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        TableRecipes all = mc.level == null || !BalanceConfig.tableCrafting() ? null : TableRecipes.of(mc.level);
        if (all == source) {
            return;
        }
        if (all != null && !all.read(4_000_000)) {
            return;
        }
        source = all;
        revision++;
        if (all == null || all.items().isEmpty()) {
            machine = null;
            byName = List.of();
            return;
        }
        ItemStack icon = new ItemStack(Items.CRAFTING_TABLE);
        machine = new TerminalMenu.Machine(icon, icon.getHoverName(), 1, List.of(), all.items(), Set.of());
        record Named(ItemKey key, String name) {}
        List<Named> named = new ArrayList<>();
        all.items().forEach(k -> named.add(new Named(k, k.stack().getHoverName().getString())));
        named.sort(Comparator.comparing(Named::name));
        byName = named.stream().map(Named::key).toList();
    }

    static List<ItemKey> items() {
        return byName;
    }

    static boolean makes(ItemKey key) {
        return machine != null && machine.items().contains(key);
    }

    /** The entry, marked craftable if a crafting table makes it. */
    static TerminalMenu.Entry mark(TerminalMenu.Entry e) {
        return e.craftable() || !makes(e.key()) ? e : new TerminalMenu.Entry(e.key(), e.count(), true, true, e.added());
    }

    /** The network's machines with the crafting table on top. */
    static List<TerminalMenu.Machine> machines(TerminalMenu menu) {
        if (machine == null) {
            return menu.clientMachines;
        }
        List<TerminalMenu.Machine> out = new ArrayList<>(menu.clientMachines.size() + 1);
        out.add(machine);
        out.addAll(menu.clientMachines);
        return out;
    }

    /** What can be made from what is stored (or made by the network's cards and machines), to list it first. */
    @Nullable
    static TableRecipes.Reach reach(TerminalMenu menu) {
        if (source == null) {
            return null;
        }
        Set<ItemKey> have = new HashSet<>();
        for (TerminalMenu.Entry e : menu.clientEntries) {
            if (e.count() > 0) {
                have.add(e.key());
            }
        }
        return source.reach(have, List.of());
    }
}
