package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.client.ui.Theme;
import com.xtri6.grimstorage.compat.Stock;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.net.Payloads;
import com.xtri6.grimstorage.storage.ItemKey;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The faded items in the terminal's crafting grid: what a recipe filled in from JEI, EMI or REI still needs. They can be
 * ordered from the network, and the grid fills itself in as they arrive.
 */
final class TerminalGhosts {
    /** Ticks to wait for the server's fill before showing what is missing, so nothing flashes red for a moment. */
    private static final int SETTLE = 6;
    /** Until then the grid may still hold the last recipe, so other items in it don't mean the player changed it. */
    private static final int TRUST_AFTER = 40;
    private static final int TOP_UP_EVERY = 10;
    /** Ticks before an item that was ordered can be ordered again. */
    private static final int ORDER_AGAIN = 200;

    private final TerminalScreen screen;
    private final TerminalMenu menu;
    /** What each empty slot still needs, or null. */
    private final TerminalMenu.Entry[] ghosts = new TerminalMenu.Entry[9];
    private final Map<ItemKey, Integer> ordered = new HashMap<>();
    private Map<ItemKey, TerminalMenu.Entry> stored = Map.of();
    private int storedRevision = -1;
    @Nullable
    private List<List<ItemStack>> plan;
    private int age;
    private int ticks;
    private int lastTopUp;
    private int topUpRevision = -1;

    TerminalGhosts(TerminalScreen screen) {
        this.screen = screen;
        this.menu = screen.getMenu();
    }

    private Slot slot(int i) {
        return menu.slots.get(menu.gridStart + i);
    }

    void clear() {
        menu.clientWanted = null;
        plan = null;
        java.util.Arrays.fill(ghosts, null);
        ordered.clear();
    }

    void tick() {
        ticks++;
        if (menu.clientWanted == null) {
            if (plan != null) {
                clear();
            }
            return;
        }
        if (plan != menu.clientWanted) {
            List<List<ItemStack>> next = menu.clientWanted;
            clear();
            menu.clientWanted = next;
            plan = next;
            age = 0;
        }
        age++;
        if (age < SETTLE) {
            return;
        }
        if (storedRevision != menu.clientRevision) {
            storedRevision = menu.clientRevision;
            stored = new HashMap<>();
            for (TerminalMenu.Entry e : menu.clientEntries) {
                stored.put(e.key(), TableList.mark(e));
            }
        }
        boolean arrived = false;
        for (int i = 0; i < 9; i++) {
            List<ItemStack> options = i < plan.size() ? plan.get(i) : List.of();
            ItemStack in = slot(i).getItem();
            if (!in.isEmpty()) {
                ghosts[i] = null;
                if (age > TRUST_AFTER && options.stream().noneMatch(o -> ItemStack.isSameItemSameComponents(o, in))) {
                    // something else was put in: the player is making something different now
                    clear();
                    return;
                }
                continue;
            }
            ghosts[i] = options.isEmpty() ? null : best(options);
            arrived |= ghosts[i] != null && ghosts[i].count() > 0;
        }
        if (arrived && topUpRevision != menu.clientRevision && ticks - lastTopUp >= TOP_UP_EVERY) {
            topUp();
        }
    }

    /** The option to show: one that is in storage by now, else one the network can make, else the first. */
    private TerminalMenu.Entry best(List<ItemStack> options) {
        TerminalMenu.Entry craftable = null;
        for (ItemStack o : options) {
            ItemKey key = ItemKey.of(o);
            TerminalMenu.Entry e = stored.get(key);
            if (e == null && key != null && TableList.makes(key)) {
                e = new TerminalMenu.Entry(key, 0, true, true);
            }
            if (e != null && e.count() > 0) {
                return e;
            }
            if (craftable == null && e != null && e.craftable()) {
                craftable = e;
            }
        }
        return craftable != null ? craftable : new TerminalMenu.Entry(ItemKey.of(options.get(0)), 0, false, false, 0);
    }

    /** Asks the server to fill only the empty slots, from storage. */
    private void topUp() {
        lastTopUp = ticks;
        topUpRevision = menu.clientRevision;
        Map<ItemKey, Long> stock = new HashMap<>();
        stored.forEach((k, e) -> stock.put(k, e.count()));
        List<List<ItemStack>> options = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            options.add(ghosts[i] == null ? List.of() : Stock.first(plan.get(i), stock));
        }
        PacketDistributor.sendToServer(new Payloads.FillGrid(menu.containerId, true, options));
    }

    /** Missing items the network can make and that weren't just ordered, with how many the grid needs. */
    private Map<TerminalMenu.Entry, Integer> craftable() {
        Map<TerminalMenu.Entry, Integer> out = new LinkedHashMap<>();
        for (TerminalMenu.Entry e : ghosts) {
            if (e != null && e.craftable() && e.count() == 0 && ticks - ordered.getOrDefault(e.key(), -ORDER_AGAIN) >= ORDER_AGAIN) {
                out.merge(e, 1, Integer::sum);
            }
        }
        return out;
    }

    /** An item was ordered from the popup, so the hammer doesn't order it a second time. */
    void ordered(ItemKey key) {
        ordered.put(key, ticks);
    }

    int craftableCount() {
        return craftable().values().stream().mapToInt(Integer::intValue).sum();
    }

    void craftAll() {
        craftable().forEach((e, n) -> {
            ordered.put(e.key(), ticks);
            PacketDistributor.sendToServer(new Payloads.TerminalCraft(menu.containerId, e.key().stack(), n));
        });
    }

    /** How many of this item the grid is missing. */
    int needed(TerminalMenu.Entry entry) {
        int n = 0;
        for (TerminalMenu.Entry e : ghosts) {
            n += e != null && e.key().equals(entry.key()) ? 1 : 0;
        }
        return Math.max(1, n);
    }

    private int slotAt(double mx, double my) {
        for (int i = 0; i < 9; i++) {
            int x = screen.getGuiLeft() + slot(i).x, y = screen.getGuiTop() + slot(i).y;
            if (mx >= x - 1 && mx < x + 17 && my >= y - 1 && my < y + 17) {
                return i;
            }
        }
        return -1;
    }

    @Nullable
    TerminalMenu.Entry at(double mx, double my) {
        int i = slotAt(mx, my);
        return i < 0 || !slot(i).getItem().isEmpty() ? null : ghosts[i];
    }

    /** Taking an item out of the grid by hand ends the recipe, or it would be pulled straight back in. */
    void clicked(double mx, double my) {
        int i = slotAt(mx, my);
        if (plan != null && i >= 0 && !slot(i).getItem().isEmpty()) {
            clear();
        }
    }

    void draw(GuiGraphics g, Theme t) {
        for (int i = 0; i < 9; i++) {
            TerminalMenu.Entry e = ghosts[i];
            if (e == null || !slot(i).getItem().isEmpty()) {
                continue;
            }
            int x = screen.getGuiLeft() + slot(i).x, y = screen.getGuiTop() + slot(i).y;
            g.renderItem(e.key().stack(), x, y);
            g.pose().pushPose();
            g.pose().translate(0, 0, 200);
            g.fill(x, y, x + 16, y + 16, Theme.withAlpha(t.panelBottom(), 0x90));
            g.fill(x, y, x + 16, y + 16, Theme.withAlpha(e.craftable() ? t.accent() : t.danger(), 0x38));
            g.pose().popPose();
        }
    }
}
