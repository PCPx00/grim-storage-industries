package com.xtri6.grimstorage.compat;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.storage.ItemKey;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** What a player has to hand when a recipe viewer fills in a recipe, shared by the JEI, EMI and REI plugins. */
public final class Stock {
    private Stock() {}

    /** What the player can use here: their inventory and, in a terminal, the network and the crafting grid. */
    public static Map<ItemKey, Long> of(Player player, @Nullable TerminalMenu terminal) {
        Map<ItemKey, Long> stock = new HashMap<>();
        for (ItemStack s : player.getInventory().items) {
            count(stock, s);
        }
        if (terminal != null) {
            for (TerminalMenu.Entry e : terminal.clientEntries) {
                stock.merge(e.key(), e.count(), Long::sum);
            }
            // filling the grid puts what's in it back first, so that counts too
            for (int i = 0; i < 9; i++) {
                count(stock, terminal.slots.get(terminal.gridStart + i).getItem());
            }
        }
        return stock;
    }

    private static void count(Map<ItemKey, Long> stock, ItemStack s) {
        ItemKey k = ItemKey.of(s);
        if (k != null) {
            stock.merge(k, (long) s.getCount(), Long::sum);
        }
    }

    /**
     * The items a slot accepts, the ones we have most of first. A tag can match hundreds of items (Mekanism's plates,
     * for one) and the packet allows 64 a slot, so the rest are cut after sorting.
     */
    public static List<ItemStack> first(List<ItemStack> options, Map<ItemKey, Long> stock) {
        record Option(ItemStack stack, long have) {}
        return options.stream().map(s -> new Option(s, stock.getOrDefault(ItemKey.of(s), 0L)))
                .sorted(Comparator.comparingLong(Option::have).reversed()).limit(64).map(Option::stack).toList();
    }
}
