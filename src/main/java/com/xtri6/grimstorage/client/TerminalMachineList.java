package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.client.ui.Theme;
import com.xtri6.grimstorage.client.ui.Ui;
import com.xtri6.grimstorage.menu.TerminalMenu;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/**
 * The Craftable tab's machine list: every machine on the network. Picking one shows only what it can make. The list
 * takes the place of the item grid while it is open.
 */
final class TerminalMachineList {
    /** The machine picked, by {@link TerminalMenu.Machine#id()}; kept while the game runs. Null shows every machine. */
    @Nullable
    private static String picked;

    private final TerminalScreen screen;
    private final TerminalMenu menu;
    private final Font font = Minecraft.getInstance().font;
    boolean open;

    TerminalMachineList(TerminalScreen screen) {
        this.screen = screen;
        this.menu = screen.getMenu();
    }

    /** The machine whose recipes are shown, or null for all (also when it has left the network). */
    @Nullable
    TerminalMenu.Machine selected() {
        if (picked == null) {
            return null;
        }
        for (TerminalMenu.Machine m : TableList.machines(menu)) {
            if (m.id().equals(picked)) {
                return m;
            }
        }
        return null;
    }

    void pick(@Nullable TerminalMenu.Machine m) {
        picked = m == null ? null : m.id();
    }

    /** Next or previous machine, with "all machines" between the last and the first. */
    void cycle(int step) {
        List<TerminalMenu.Machine> all = TableList.machines(menu);
        TerminalMenu.Machine now = selected();
        int i = Math.floorMod((now == null ? 0 : all.indexOf(now) + 1) + step, all.size() + 1);
        pick(i == 0 ? null : all.get(i - 1));
    }

    /** The rows: null is "all machines". The search box filters them by name. */
    private List<TerminalMenu.Machine> lines() {
        String q = screen.searchText().toLowerCase(Locale.ROOT).trim();
        List<TerminalMenu.Machine> out = new ArrayList<>();
        if (q.isEmpty() || q.startsWith("@")) {
            out.add(null);
        }
        for (TerminalMenu.Machine m : TableList.machines(menu)) {
            if (q.isEmpty() || q.startsWith("@") || m.name().getString().toLowerCase(Locale.ROOT).contains(q)) {
                out.add(m);
            }
        }
        return out;
    }

    int maxScroll() {
        return Math.max(0, lines().size() - screen.rows());
    }

    private int left() {
        return screen.getGuiLeft() + TerminalScreen.GX - 1;
    }

    private int top() {
        return screen.getGuiTop() + TerminalScreen.GY - 1;
    }

    private int rowAt(double mx, double my) {
        int w = TerminalScreen.COLS * 18;
        return mx >= left() && mx < left() + w && my >= top() && my < top() + screen.rows() * 18 ? (int) ((my - top()) / 18) : -1;
    }

    /** Picks the machine under the mouse and closes the list. False if there is none there. */
    boolean click(double mx, double my, int scroll) {
        int row = rowAt(mx, my);
        List<TerminalMenu.Machine> lines = lines();
        if (row < 0 || row + scroll >= lines.size()) {
            return false;
        }
        pick(lines.get(row + scroll));
        open = false;
        return true;
    }

    /** Draws the list; returns a tooltip for the row under the mouse. */
    @Nullable
    List<Component> draw(GuiGraphics g, Theme t, int mouseX, int mouseY, int scroll, int craftable) {
        List<TerminalMenu.Machine> lines = lines();
        int x0 = left(), x1 = x0 + TerminalScreen.COLS * 18;
        if (lines.isEmpty()) {
            Component none = Component.translatable("gui.grimstorage.machines.no_match");
            g.drawString(font, none, x0 + (x1 - x0 - font.width(none)) / 2, top() + 46, t.textFaint(), false);
            return null;
        }
        List<Component> tip = null;
        int hot = rowAt(mouseX, mouseY);
        TerminalMenu.Machine selected = selected();
        for (int row = 0; row < screen.rows() && row + scroll < lines.size(); row++) {
            TerminalMenu.Machine m = lines.get(row + scroll);
            int y = top() + row * 18;
            boolean on = m == selected;
            g.fill(x0, y, x1, y + 17, row == hot ? t.buttonHover() : Theme.withAlpha(t.panelTop() & 0xFFFFFF, 0xC0));
            if (on) {
                g.fill(x0, y, x0 + 2, y + 17, t.accent());
            }
            g.renderItem(m == null ? new net.minecraft.world.item.ItemStack(com.xtri6.grimstorage.Registration.CONTROLLER.get()) : m.icon(), x0 + 4, y + 1);
            String count = m == null || m.count() < 2 ? "" : "\u00d7" + m.count();
            int right = x1 - 4 - font.width(count);
            g.drawString(font, count, right, y + 5, t.accent(), false);
            String name = (m == null ? Component.translatable("gui.grimstorage.machines.all") : m.name()).getString();
            g.drawString(font, Ui.fit(font, name, right - x0 - 28), x0 + 24, y + 1, on ? t.accent() : t.text(), false);
            TerminalScreen.small(g, makes(m, craftable).getString(), x0 + 24, y + 10, t.textDim());
            if (row == hot) {
                tip = m == null ? List.of(Component.translatable("gui.grimstorage.machines.all")) : tooltip(m);
            }
        }
        return tip;
    }

    private static Component makes(@Nullable TerminalMenu.Machine m, int craftable) {
        if (m != null && m.items().isEmpty()) {
            return Component.translatable("gui.grimstorage.machines.fluids", m.bulk().size());
        }
        int n = m == null ? craftable : m.items().size();
        return n == 1 ? Component.translatable("gui.grimstorage.machines.makes_one") : Component.translatable("gui.grimstorage.machines.makes", n);
    }

    private List<Component> tooltip(TerminalMenu.Machine m) {
        List<Component> out = new ArrayList<>();
        out.add(m.name());
        out.add(makes(m, 0).copy().withStyle(ChatFormatting.GRAY));
        if (!m.items().isEmpty() && !m.bulk().isEmpty()) {
            out.add(Component.translatable("gui.grimstorage.machines.fluids", m.bulk().size()).withStyle(ChatFormatting.GRAY));
        }
        for (BlockPos p : m.where()) {
            out.add(Component.literal(p.getX() + ", " + p.getY() + ", " + p.getZ()).withStyle(ChatFormatting.DARK_GRAY));
        }
        if (m.count() > m.where().size() && !m.where().isEmpty()) {
            out.add(Component.translatable("gui.grimstorage.machines.more", m.count() - m.where().size()).withStyle(ChatFormatting.DARK_GRAY));
        }
        out.add(Component.translatable("gui.grimstorage.machines.click").withStyle(ChatFormatting.AQUA));
        return out;
    }
}
