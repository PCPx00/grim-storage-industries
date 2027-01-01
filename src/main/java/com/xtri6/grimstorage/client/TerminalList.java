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
    /** In the Craftable tab: what is missing an ingredient that can't be made either. */
    java.util.Set<ItemKey> away = java.util.Set.of();

    /** Item order from the last refresh, kept while shift is held. */
    @Nullable
    private List<ItemKey> frozen;
    /** An item a craft just used up stays listed for a few seconds, so it does not flicker. */
    private static final long STOCK_GRACE_MS = 4000;

    /** What sorting and searching need to know about an item. Worked out once: names are slow to look up. */
    private static final class Info {
        final String name;
        final String lower;
        final String id;
        final String mod;
        final int categories;
        /** Places in the lists sorted by name and by id; comparing numbers is far quicker than names. */
        int nameRank;
        int idRank;
        long stocked = Long.MIN_VALUE / 2;
        /** The last search tried on it, and whether it matched. */
        @Nullable
        String searched;
        boolean matches;

        Info(ItemStack s) {
            net.minecraft.resources.ResourceLocation rl = BuiltInRegistries.ITEM.getKey(s.getItem());
            name = s.getHoverName().getString();
            lower = name.toLowerCase(Locale.ROOT);
            id = rl.toString();
            mod = rl.getNamespace();
            categories = ItemCategories.mask(s);
        }

        boolean in(ItemCategories.Category c) {
            return c == ItemCategories.Category.ALL || c != ItemCategories.Category.CRAFTABLE
                    && (c == ItemCategories.Category.MISC ? categories == 0 : (categories & 1 << c.ordinal()) != 0);
        }
    }

    /** {@code away}: 1 for something that can't be made right now, listed after what can. */
    private record Row(TerminalMenu.Entry entry, Info info, int pin, int away) {}

    /** Kept between openings: a big pack has 30,000 of them. */
    private static final java.util.Map<ItemKey, Info> infos = new java.util.HashMap<>();
    /** Tags changed, so an item may belong in another tab. May be set from any thread. */
    static volatile boolean stale = true;
    private static String language = "";

    /** The terminal opens: forgets names and tabs if they may have changed since last time. */
    static void freshen() {
        String now = net.minecraft.client.Minecraft.getInstance().getLanguageManager().getSelected();
        if (stale || !now.equals(language)) {
            stale = false;
            language = now;
            infos.clear();
            ranked = -1;
            ItemCategories.reset();
        }
    }

    /** How many of them are ranked. */
    private static int ranked = -1;

    private static void rank() {
        List<Info> all = new ArrayList<>(infos.values());
        all.sort(Comparator.comparing(i -> i.name));
        for (int i = 0; i < all.size(); i++) {
            all.get(i).nameRank = i > 0 && all.get(i).name.equals(all.get(i - 1).name) ? all.get(i - 1).nameRank : i;
        }
        all.sort(Comparator.comparing(i -> i.id));
        for (int i = 0; i < all.size(); i++) {
            all.get(i).idRank = i > 0 && all.get(i).id.equals(all.get(i - 1).id) ? all.get(i - 1).idRank : i;
        }
        ranked = infos.size();
    }

    /** What is stored right now, for the Craftable tab: it looks amounts up here instead of listing everything again. */
    private java.util.Map<ItemKey, TerminalMenu.Entry> live = java.util.Map.of();
    private long craftables;

    /** Takes in new amounts. False if what can be crafted changed too, and everything has to be listed again. */
    boolean recount(TerminalMenu menu) {
        java.util.Map<ItemKey, TerminalMenu.Entry> now = new java.util.HashMap<>(menu.clientEntries.size() * 2);
        long sum = 0;
        int types = 0;
        for (TerminalMenu.Entry e : menu.clientEntries) {
            now.put(e.key(), e);
            types += e.count() > 0 ? 1 : 0;
            if (e.craftable()) {
                sum += e.key().hashCode() * 0x9E3779B97F4A7C15L | 1;
            }
        }
        live = now;
        storedTypes = types;
        boolean same = sum == craftables;
        craftables = sum;
        return same;
    }

    TerminalMenu.Entry live(TerminalMenu.Entry e) {
        TerminalMenu.Entry now = live.get(e.key());
        long count = now == null ? 0 : now.count();
        return count == e.count() ? e : new TerminalMenu.Entry(e.key(), count, e.craftable(), e.learned(), e.added());
    }

    private boolean found(ItemKey key, Info info, String query, String needle, boolean byMod) {
        if (!query.equals(info.searched)) {
            info.searched = query;
            info.matches = SearchMatch.matches(byMod ? info.mod : info.lower, needle) || !byMod && enchantmentsMatch(key.stack(), needle);
        }
        return info.matches;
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
        List<Row> rows = new ArrayList<>();
        storedTypes = 0;
        long now = System.currentTimeMillis();
        if (infos.size() > 1000 && infos.size() > (menu.clientEntries.size() + TableList.items().size()) * 2) {
            infos.clear();
            ranked = -1;
        }
        // pinned items (Alt-click) always come first, in the order they were pinned
        java.util.Map<String, Integer> pins = new java.util.HashMap<>();
        for (String pin : ClientConfig.pinned()) {
            pins.putIfAbsent(pin, pins.size());
        }
        ItemCategories.Category[] tabs = ItemCategories.Category.values();
        boolean craftTab = !all && category == ItemCategories.Category.CRAFTABLE;
        com.xtri6.grimstorage.storage.TableRecipes.Reach reach = craftTab ? menu.clientCanMake == null ? TableList.reach(menu) : null : null;
        java.util.Set<ItemKey> listed = craftTab ? new java.util.HashSet<>() : java.util.Set.of();
        int tableOnly = TableList.items().size();
        for (TerminalMenu.Entry sent : menu.clientEntries) {
            TerminalMenu.Entry e = TableList.mark(sent);
            if (TableList.makes(e.key())) {
                tableOnly--;
            }
            if (craftTab) {
                listed.add(e.key());
            }
            Info info = infos.computeIfAbsent(e.key(), k -> new Info(k.stack()));
            if (e.count() > 0) {
                info.stocked = now;
                storedTypes++;
            }
            // a furnace's whole recipe book would flood the list: learned recipes only show in the Craftable tab
            boolean hiddenLearned = e.count() == 0 && e.learned() && now - info.stocked >= STOCK_GRACE_MS;
            for (ItemCategories.Category c : tabs) {
                if (c == ItemCategories.Category.CRAFTABLE ? e.craftable() : !hiddenLearned && info.in(c)) {
                    categoryCounts[c.ordinal()]++;
                }
            }
            if (craftTab ? !e.craftable() || machine != null && !machine.items().contains(e.key()) : hiddenLearned || !all && !info.in(category)) {
                continue;
            }
            if (needle.isEmpty() || found(e.key(), info, q, needle, byMod)) {
                rows.add(new Row(e, info, pins.isEmpty() ? 0 : pins.getOrDefault(info.id, Integer.MAX_VALUE), !craftTab || can(menu, reach, e.key(), sent.craftable()) ? 0 : 1));
            }
        }
        categoryCounts[ItemCategories.Category.CRAFTABLE.ordinal()] += tableOnly;
        if (craftTab) {
            // what a crafting table makes and the network has none of
            for (ItemKey k : TableList.items()) {
                if (listed.contains(k) || machine != null && !machine.items().contains(k)) {
                    continue;
                }
                Info info = infos.computeIfAbsent(k, key -> new Info(key.stack()));
                if (needle.isEmpty() || found(k, info, q, needle, byMod)) {
                    rows.add(new Row(new TerminalMenu.Entry(k, 0, true, true), info, pins.isEmpty() ? 0 : pins.getOrDefault(info.id, Integer.MAX_VALUE),
                            can(menu, reach, k, false) ? 0 : 1));
                }
            }
        }
        if (infos.size() != ranked) {
            rank();
        }
        Comparator<Row> byName = Comparator.comparingInt(r -> r.info().nameRank);
        Comparator<Row> cmp = switch (sort) {
            case 1 -> byName;
            case 2 -> Comparator.<Row>comparingInt(r -> r.info().idRank);
            case 3 -> Comparator.<Row>comparingLong(r -> r.entry().added()).reversed().thenComparing(byName);
            default -> Comparator.<Row>comparingLong(r -> r.entry().count()).reversed().thenComparingInt(Row::away).thenComparing(byName);
        };
        if (craftTab) {
            cmp = Comparator.comparingInt(Row::away).thenComparing(cmp);
        }
        rows.sort(Comparator.comparingInt(Row::pin).thenComparing(cmp));
        away = new java.util.HashSet<>();
        for (Row r : rows) {
            if (menu.clientCanMake != null) {
                break;
            }
            if (r.away() > 0) {
                away.add(r.entry().key());
            }
        }
        List<TerminalMenu.Entry> out = new ArrayList<>(rows.size());
        rows.forEach(r -> out.add(r.entry()));
        list(out, keepOrder);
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

    /** As the server worked it out; a guess from the crafting table's recipes until it has. */
    private static boolean can(TerminalMenu menu, @Nullable com.xtri6.grimstorage.storage.TableRecipes.Reach reach, ItemKey key, boolean machine) {
        return menu.clientCanMake != null ? menu.clientCan(key.item()) : machine || reach == null || reach.has(key.item());
    }

    /** Takes the sorted items as the new list. */
    private void list(List<TerminalMenu.Entry> out, boolean keepOrder) {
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
    }
}
