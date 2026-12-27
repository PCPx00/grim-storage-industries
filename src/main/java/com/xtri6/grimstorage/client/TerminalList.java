package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.ClientConfig;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.storage.BulkKind;
import com.xtri6.grimstorage.storage.ItemKey;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/** What the terminal lists: the network's contents after the search, tab and sort. */
final class TerminalList {
    List<TerminalMenu.Entry> view = new ArrayList<>();
    List<TerminalMenu.BulkEntry> bulkView = new ArrayList<>();
    /** Item types in each tab, in tab order. */
    final int[] categoryCounts = new int[ItemCategories.Category.values().length];
    int storedTypes;

    /** Item order from the last refresh, kept while shift is held. */
    @Nullable
    private List<ItemKey> frozen;
    /** When each item last had stock: an item a craft just used up stays listed for a few seconds, so it does not flicker. */
    private final java.util.Map<ItemKey, Long> lastStocked = new java.util.HashMap<>();
    private static final long STOCK_GRACE_MS = 4000;

    private boolean recentlyStocked(ItemKey key, long now) {
        Long t = lastStocked.get(key);
        return t != null && now - t < STOCK_GRACE_MS;
    }

    /** True when one of the stack's enchantments (on an enchanted book or an enchanted item) contains the search text. */
    private boolean enchantmentsMatch(ItemStack s, String needle) {
        ItemEnchantments ench = s.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (ench.isEmpty()) {
            ench = s.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        }
        for (Holder<Enchantment> h : ench.keySet()) {
            if (SearchMatch.matches(h.value().description().getString().toLowerCase(Locale.ROOT), needle)) {
                return true;
            }
        }
        return false;
    }

    /** Works the lists out again. {@code keepOrder}: items stay where they are, even if their amounts changed. */
    void refresh(TerminalMenu menu, String search, ItemCategories.Category category, @Nullable BulkKind mode, boolean all, int sort, boolean keepOrder,
                 @Nullable TerminalMenu.Machine machine) {
        String q = search.toLowerCase(Locale.ROOT).trim();
        boolean byMod = q.startsWith("@");
        String needle = byMod ? q.substring(1) : q;
        Arrays.fill(categoryCounts, 0);
        List<TerminalMenu.Entry> out = new ArrayList<>();
        storedTypes = 0;
        long now = System.currentTimeMillis();
        for (TerminalMenu.Entry e : menu.clientEntries) {
            if (e.count() > 0) {
                lastStocked.put(e.key(), now);
            }
        }
        for (TerminalMenu.Entry e : menu.clientEntries) {
            boolean hiddenLearned = e.count() == 0 && e.learned() && !recentlyStocked(e.key(), now);
            if (e.count() > 0) {
                storedTypes++;
            }
            for (ItemCategories.Category c : ItemCategories.Category.values()) {
                if (c == ItemCategories.Category.CRAFTABLE ? e.craftable() : !hiddenLearned && ItemCategories.matches(c, e.key().stack())) {
                    categoryCounts[c.ordinal()]++;
                }
            }
            boolean craftTab = !all && category == ItemCategories.Category.CRAFTABLE;
            if (craftTab) {
                if (!e.craftable() || machine != null && !machine.items().contains(e.key())) {
                    continue;
                }
            } else {
                if (!all && !ItemCategories.matches(category, e.key().stack())) {
                    continue;
                }
                // a furnace's whole recipe book would flood the list: learned recipes only show in the Craftable tab
                if (e.count() == 0 && e.learned() && !recentlyStocked(e.key(), now)) {
                    continue;
                }
            }
            if (!needle.isEmpty()) {
                ItemStack s = e.key().stack();
                String hay = byMod ? BuiltInRegistries.ITEM.getKey(s.getItem()).getNamespace() : s.getHoverName().getString().toLowerCase(Locale.ROOT);
                if (!SearchMatch.matches(hay, needle) && (byMod || !enchantmentsMatch(s, needle))) {
                    continue;
                }
            }
            out.add(e);
        }
        Comparator<TerminalMenu.Entry> byName = Comparator.comparing(e -> e.key().stack().getHoverName().getString());
        Comparator<TerminalMenu.Entry> cmp = switch (sort) {
            case 1 -> byName;
            case 2 -> Comparator.<TerminalMenu.Entry, String>comparing(e -> BuiltInRegistries.ITEM.getKey(e.key().item()).toString());
            case 3 -> Comparator.comparingLong(TerminalMenu.Entry::added).reversed().thenComparing(byName);
            default -> Comparator.comparingLong(TerminalMenu.Entry::count).reversed().thenComparing(byName);
        };
        // pinned items (Alt-click) always come first, in the order they were pinned
        java.util.List<String> pins = ClientConfig.pinned();
        cmp = Comparator.<TerminalMenu.Entry>comparingInt(e -> {
            int i = pins.indexOf(BuiltInRegistries.ITEM.getKey(e.key().item()).toString());
            return i < 0 ? Integer.MAX_VALUE : i;
        }).thenComparing(cmp);
        out.sort(cmp);
        // Holding shift keeps every item where it is, so the same spot can be shift-clicked again and again.
        if (keepOrder && frozen != null) {
            java.util.Map<ItemKey, TerminalMenu.Entry> byKey = new java.util.LinkedHashMap<>();
            for (TerminalMenu.Entry e : out) {
                byKey.put(e.key(), e);
            }
            List<TerminalMenu.Entry> kept = new ArrayList<>(Math.max(frozen.size(), out.size()));
            for (ItemKey k : frozen) {
                TerminalMenu.Entry e = byKey.remove(k);
                // gone for now: keep its spot, shown faded
                kept.add(e != null ? e : new TerminalMenu.Entry(k, 0, false, false));
            }
            kept.addAll(byKey.values());
            out = kept;
        }
        frozen = new ArrayList<>(out.size());
        for (TerminalMenu.Entry e : out) {
            frozen.add(e.key());
        }
        view = out;
        List<TerminalMenu.BulkEntry> bulk = new ArrayList<>();
        if (mode != null || all) {
            for (TerminalMenu.BulkEntry e : menu.clientBulk) {
                if (!all && e.key().kind() != mode) {
                    continue;
                }
                if (all && !e.key().kind().available()) {
                    continue;
                }
                if (!needle.isEmpty() && !BulkRender.name(e.key()).getString().toLowerCase(Locale.ROOT).contains(needle)) {
                    continue;
                }
                bulk.add(e);
            }
            Comparator<TerminalMenu.BulkEntry> bulkByName = Comparator.comparing(e -> BulkRender.name(e.key()).getString());
            Comparator<TerminalMenu.BulkEntry> bulkCmp = sort == 0
                    ? Comparator.comparingLong(TerminalMenu.BulkEntry::amount).reversed().thenComparing(bulkByName) : bulkByName;
            // In the Everything tab, resources come first, grouped by kind (fluids, chemicals, energy, Source, XP).
            bulk.sort(all ? Comparator.<TerminalMenu.BulkEntry>comparingInt(e -> e.key().kind().ordinal()).thenComparing(bulkCmp) : bulkCmp);
        }
        if (machine != null && mode == null && !all && category == ItemCategories.Category.CRAFTABLE) {
            // the fluids and chemicals it makes, with how much of each is stored
            java.util.Map<com.xtri6.grimstorage.storage.BulkKey, Long> stored = new java.util.HashMap<>();
            menu.clientBulk.forEach(b -> stored.put(b.key(), b.amount()));
            for (com.xtri6.grimstorage.storage.BulkKey k : machine.bulk()) {
                String name = BulkRender.name(k).getString();
                if (needle.isEmpty() || !byMod && name.toLowerCase(Locale.ROOT).contains(needle)) {
                    bulk.add(new TerminalMenu.BulkEntry(k, stored.getOrDefault(k, 0L)));
                }
            }
            bulk.sort(Comparator.comparing(e -> BulkRender.name(e.key()).getString()));
        }
        bulkView = bulk;
    }
}
