package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.client.ui.GrimButton;
import com.xtri6.grimstorage.client.ui.Theme;
import com.xtri6.grimstorage.client.ui.Ui;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.net.Payloads;
import com.xtri6.grimstorage.storage.ItemKey;
import com.xtri6.grimstorage.util.Fmt;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.neoforged.neoforge.network.PacketDistributor;

import org.lwjgl.glfw.GLFW;

/**
 * The terminal's "What can it make?" window: every recipe on the network that takes an item. Click one to run it with
 * the amount typed at the top, or press "Add all" to use up everything there is.
 */
final class TerminalUsesPopup {
    private static final int CW = 256;
    private static final int ROWS = 6;
    private static final int ROW_H = 22;
    private static final int LIST_Y = 36;
    private static final int LIST_H = ROWS * ROW_H;
    private static final int CH = LIST_Y + LIST_H + 32;

    private final TerminalScreen screen;
    private final TerminalMenu menu;
    private final Font font = Minecraft.getInstance().font;
    /** The item asked about, or null while the window is closed. */
    @Nullable
    private ItemKey item;
    private final EditBox amount;
    private final GrimButton cancel;
    private int scroll;

    TerminalUsesPopup(TerminalScreen screen) {
        this.screen = screen;
        this.menu = screen.getMenu();
        amount = new EditBox(font, 0, 0, 50, 9, Component.translatable("gui.grimstorage.uses.amount"));
        amount.setMaxLength(7);
        amount.setBordered(false);
        amount.setFilter(s -> s.matches("\\d{0,7}"));
        cancel = new GrimButton(0, 0, 60, 16, Component.translatable("gui.cancel"), b -> close());
    }

    boolean isOpen() {
        return item != null;
    }

    void open(TerminalMenu.Entry e) {
        item = e.key();
        menu.clientUses = null;
        scroll = 0;
        amount.setValue(String.valueOf(Math.max(1, Math.min(e.key().stack().getMaxStackSize(), e.count()))));
        amount.setFocused(true);
        amount.moveCursorToEnd(false);
        amount.setHighlightPos(0);
        screen.setFocused(amount);
        PacketDistributor.sendToServer(new Payloads.UsesRequest(menu.containerId, item.stack()));
    }

    void close() {
        item = null;
        amount.setFocused(false);
        screen.setFocused(null);
    }

    private int x() {
        return screen.getGuiLeft() + (screen.getXSize() - CW) / 2;
    }

    private int y() {
        return screen.getGuiTop() + 10;
    }

    private int typed() {
        try {
            return Math.max(0, Integer.parseInt(amount.getValue()));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private List<Payloads.UseView> lines() {
        return menu.clientUses == null ? List.of() : menu.clientUses.uses();
    }

    private int maxScroll() {
        return Math.max(0, lines().size() - ROWS);
    }

    /** The recipe under the mouse, or -1. */
    private int lineAt(double mx, double my) {
        int top = y() + LIST_Y;
        if (mx < x() + 8 || mx >= x() + CW - 12 || my < top || my >= top + LIST_H) {
            return -1;
        }
        int i = (int) ((my - top) / ROW_H) + scroll;
        return i < lines().size() ? i : -1;
    }

    private int allWidth() {
        return Math.min(80, font.width(Component.translatable("gui.grimstorage.uses.all")) + 10);
    }

    private boolean onAll(double mx) {
        return mx >= x() + CW - 14 - allWidth();
    }

    private boolean enough(Payloads.UseView u) {
        return menu.clientUses != null && menu.clientUses.free() >= u.perRun();
    }

    void mouseClicked(double mx, double my, int button) {
        if (amount.mouseClicked(mx, my, button)) {
            amount.setFocused(true);
            return;
        }
        if (cancel.mouseClicked(mx, my, button)) {
            return;
        }
        int i = lineAt(mx, my);
        if (i < 0 || button != 0 || !lines().get(i).ready() || !enough(lines().get(i))) {
            return;
        }
        int use = onAll(mx) ? 0 : typed();
        if (use == 0 && !onAll(mx)) {
            return;
        }
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f));
        PacketDistributor.sendToServer(new Payloads.UseCraft(menu.containerId, menu.clientUses.list(), i, use));
        close();
    }

    void mouseScrolled(double sy) {
        scroll = Math.max(0, Math.min(maxScroll(), scroll - (int) Math.signum(sy)));
    }

    void keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            close();
        } else {
            amount.keyPressed(key, scan, mods);
        }
    }

    boolean charTyped(char c, int mods) {
        return amount.charTyped(c, mods);
    }

    void render(GuiGraphics g, Theme t, int mouseX, int mouseY, float pt) {
        int x = x(), y = y();
        g.pose().pushPose();
        g.pose().translate(0, 0, 400);
        g.fill(screen.getGuiLeft(), screen.getGuiTop(), screen.getGuiLeft() + screen.getXSize(), screen.getGuiTop() + screen.getYSize(), 0x80000000);
        Ui.panel(g, t, x, y, CW, CH);
        g.fill(x + 1, y + 2, x + CW - 1, y + CH - 1, Theme.withAlpha(t.panelTop(), 0xF0));
        g.pose().translate(0, 0, 10);
        Ui.slot(g, t, x + 9, y + 9);
        g.renderItem(item.stack(), x + 9, y + 9);
        String use = Component.translatable("gui.grimstorage.uses.amount").getString();
        int useW = (int) (font.width(use) * 0.75f);
        int room = CW - 32 - 72 - useW;
        g.drawString(font, Ui.fit(font, Component.translatable("gui.grimstorage.uses.title").getString(), room), x + 32, y + 9, t.text(), false);
        String name = item.stack().getHoverName().getString();
        if (menu.clientUses != null) {
            name = Fmt.compact(menu.clientUses.free()) + "x " + name;
        }
        g.drawString(font, Ui.fit(font, name, room), x + 32, y + 19, t.accent(), false);
        TerminalScreen.small(g, use, x + CW - 68 - useW, y + 13, t.textDim());
        Ui.field(g, t, x + CW - 64, y + 9, 56, 14, true);
        amount.setPosition(x + CW - 60, y + 12);
        amount.setWidth(50);
        Ui.textBox(amount, t);
        amount.render(g, mouseX, mouseY, pt);
        Ui.rule(g, t, x + 8, y + 30, CW - 16);

        int top = y + LIST_Y;
        g.fill(x + 8, top - 1, x + CW - 8, top + LIST_H + 1, t.slot());
        List<Payloads.UseView> lines = lines();
        scroll = Math.max(0, Math.min(scroll, maxScroll()));
        if (lines.isEmpty()) {
            Component none = Component.translatable(menu.clientUses == null ? "gui.grimstorage.preview.working" : "gui.grimstorage.uses.empty");
            int ly = top + 4;
            for (var part : font.split(none, (int) ((CW - 26) / 0.75f))) {
                g.pose().pushPose();
                g.pose().translate(x + 12, ly, 0);
                g.pose().scale(0.75f, 0.75f, 1f);
                g.drawString(font, part, 0, 0, t.textFaint(), false);
                g.pose().popPose();
                ly += 9;
            }
        }
        int hot = lineAt(mouseX, mouseY);
        int allW = allWidth();
        for (int i = 0; i < ROWS && i + scroll < lines.size(); i++) {
            line(g, t, lines.get(i + scroll), x + 8, top + i * ROW_H, allW, hot == i + scroll, hot == i + scroll && onAll(mouseX));
        }
        if (maxScroll() > 0) {
            int barH = Math.max(8, LIST_H * ROWS / lines.size());
            int barY = top + (LIST_H - barH) * scroll / maxScroll();
            g.fill(x + CW - 11, barY, x + CW - 9, barY + barH, t.accentDim());
        }
        // hint and button
        int fy = top + LIST_H + 5;
        if (!lines.isEmpty()) {
            int more = menu.clientUses.total() - lines.size();
            Component hint = more > 0 ? Component.translatable("gui.grimstorage.machines.more", more) : Component.translatable("gui.grimstorage.uses.hint");
            int hy = fy;
            for (var part : font.split(hint, (int) ((CW - 88) / 0.75f))) {
                g.pose().pushPose();
                g.pose().translate(x + 10, hy, 0);
                g.pose().scale(0.75f, 0.75f, 1f);
                g.drawString(font, part, 0, 0, t.textDim(), false);
                g.pose().popPose();
                hy += 8;
            }
        }
        cancel.setPosition(x + CW - 68, y + CH - 24);
        cancel.render(g, mouseX, mouseY, pt);
        if (hot >= 0) {
            g.renderComponentTooltip(font, tooltip(lines.get(hot), onAll(mouseX)), mouseX, mouseY);
        }
        g.pose().popPose();
    }

    private void line(GuiGraphics g, Theme t, Payloads.UseView u, int x, int y, int allW, boolean hot, boolean hotAll) {
        boolean can = u.ready() && enough(u);
        int w = CW - 20;
        if (hot && can && !hotAll) {
            g.fill(x, y, x + w - allW - 4, y + ROW_H - 1, t.hover());
        }
        Payloads.PreviewLine made = u.made().get(0);
        g.renderItem(made.item(), x + 3, y + 2);
        int room = w - allW - 30;
        String text = nameOf(made);
        if (made.amount() > 1) {
            text = Fmt.compact(made.amount()) + "x " + text;
        }
        g.drawString(font, Ui.fit(font, text, room), x + 23, y + 3, can ? t.text() : t.textFaint(), false);
        // what makes it, then whatever else it takes
        g.pose().pushPose();
        g.pose().translate(x + 23, y + 12, 0);
        g.pose().scale(0.5f, 0.5f, 1f);
        g.renderItem(u.machineIcon(), 0, 0);
        g.pose().popPose();
        String by = u.machine().getString() + (u.machines() > 1 ? " \u00d7" + u.machines() : "");
        StringBuilder takes = new StringBuilder();
        for (Payloads.PreviewLine o : u.other()) {
            takes.append("  + ").append(Fmt.compact(o.amount())).append(' ').append(nameOf(o));
        }
        if (u.perRun() > 1) {
            takes.append("  \u00b7  ").append(Component.translatable("gui.grimstorage.uses.takes", Fmt.compact(u.perRun())).getString());
        }
        // what else it takes tells two recipes with the same result apart, so a long machine name gives way first
        int wide = (int) ((room - 10) / 0.75f);
        by = Ui.fit(font, by, Math.max(wide * 2 / 5, wide - font.width(takes.toString())));
        TerminalScreen.small(g, Ui.fit(font, by + takes, wide), x + 33, y + 13, can ? t.textDim() : t.danger());
        // add all
        int bx = x + w - allW - 2, by0 = y + 3, bh = ROW_H - 7;
        g.fill(bx, by0, bx + allW, by0 + bh, hotAll && can ? t.accent() : t.border());
        g.fill(bx + 1, by0 + 1, bx + allW - 1, by0 + bh - 1, can ? hotAll ? t.accent() : t.accentDim() : t.slot());
        String all = Ui.fit(font, Component.translatable("gui.grimstorage.uses.all").getString(), allW - 4);
        g.drawString(font, all, bx + (allW - font.width(all)) / 2, by0 + (bh - 8) / 2 + 1,
                !can ? t.textFaint() : t.dark() ? 0xFF061016 : hotAll ? 0xFFFFFFFF : t.text(), false);
    }

    /** An item's name, or the name of a fluid or chemical. */
    private static String nameOf(Payloads.PreviewLine l) {
        String by = l.by().getString();
        return by.isEmpty() ? l.item().getHoverName().getString() : by;
    }

    private List<Component> tooltip(Payloads.UseView u, boolean all) {
        List<Component> lines = new ArrayList<>();
        for (Payloads.PreviewLine m : u.made()) {
            lines.add(Component.literal(Fmt.big(m.amount()) + "x " + nameOf(m)));
        }
        lines.add(Component.literal(u.machine().getString() + (u.machines() > 1 ? " \u00d7" + u.machines() : "")).withStyle(ChatFormatting.DARK_AQUA));
        lines.add(Component.translatable("gui.grimstorage.uses.each").withStyle(ChatFormatting.GRAY));
        lines.add(Component.literal("  " + Fmt.big(u.perRun()) + "x " + item.stack().getHoverName().getString()).withStyle(ChatFormatting.GRAY));
        for (Payloads.PreviewLine o : u.other()) {
            lines.add(Component.literal("  " + Fmt.big(o.amount()) + "x " + nameOf(o)).withStyle(ChatFormatting.GRAY));
        }
        if (!enough(u)) {
            lines.add(Component.translatable("gui.grimstorage.uses.too_few", Fmt.big(u.perRun())).withStyle(ChatFormatting.RED));
        } else if (!u.ready()) {
            lines.add(Component.translatable("gui.grimstorage.uses.short").withStyle(ChatFormatting.RED));
        } else if (all) {
            // more than storage covers by itself is worked out when it is ordered
            lines.add((u.runs() > 0 ? Component.translatable("gui.grimstorage.uses.all_now", Fmt.big(u.runs() * u.made().get(0).amount()))
                    : Component.translatable("gui.grimstorage.uses.makes_rest")).withStyle(ChatFormatting.AQUA));
        } else {
            long runs = Math.max(1, Math.min(typed(), menu.clientUses.free()) / u.perRun());
            lines.add(Component.translatable("gui.grimstorage.uses.click", Fmt.big(runs * u.made().get(0).amount())).withStyle(ChatFormatting.AQUA));
        }
        return lines;
    }
}
