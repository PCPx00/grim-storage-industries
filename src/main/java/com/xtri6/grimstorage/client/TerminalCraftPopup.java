package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.client.ui.GrimButton;
import com.xtri6.grimstorage.client.ui.Theme;
import com.xtri6.grimstorage.client.ui.Ui;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.net.Payloads;
import com.xtri6.grimstorage.util.Fmt;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import org.lwjgl.glfw.GLFW;

/** The terminal's "How many?" window: the amount, the whole plan, and the Craft button. */
final class TerminalCraftPopup {
    private final TerminalScreen screen;
    private final TerminalMenu menu;
    private final Font font = Minecraft.getInstance().font;
    /** What is being ordered, or null while the window is closed. */
    @Nullable
    private TerminalMenu.Entry item;
    private final EditBox amount;
    private final GrimButton go;
    private final GrimButton cancel;
    /** +1 to +100 and Max, then the same down. */
    private final List<GrimButton> steps = new ArrayList<>();
    private static final int[] STEPS = {1, 5, 10, 20, 50, 100};
    /** Max was pressed before the answer was there. */
    private boolean wantsMax;
    private int askedMax;

    TerminalCraftPopup(TerminalScreen screen) {
        this.screen = screen;
        this.menu = screen.getMenu();
        amount = new EditBox(font, 0, 0, 100, 9, Component.translatable("gui.grimstorage.craft.amount"));
        amount.setMaxLength(7);
        amount.setBordered(false);
        amount.setFilter(s -> s.matches("\\d{0,7}"));
        go = new GrimButton(0, 0, 60, 16, Component.translatable("gui.grimstorage.craft.go"), b -> confirm(), true);
        cancel = new GrimButton(0, 0, 60, 16, Component.translatable("gui.cancel"), b -> close());
        for (int sign : new int[] {1, -1}) {
            for (int n : STEPS) {
                steps.add(new GrimButton(0, 0, 28, 13, Component.literal((sign > 0 ? "+" : "-") + n), b -> change(sign * n)));
            }
            steps.add(sign > 0 ? new GrimButton(0, 0, 32, 13, Component.translatable("gui.grimstorage.craft.max"), b -> {
                wantsMax = true;
                takeMax();
            }, true) : new GrimButton(0, 0, 32, 13, Component.translatable("gui.grimstorage.craft.min"), b -> set(1)));
        }
    }

    /** The most that can be made right now, or -1 while the server is still working it out. */
    private int max() {
        return item != null && item.key().equals(menu.clientMaxOf) ? menu.clientMax : -1;
    }

    private void set(int n) {
        wantsMax = false;
        String v = String.valueOf(Math.max(1, Math.min(com.xtri6.grimstorage.storage.MaxSearch.LIMIT, n)));
        if (!v.equals(amount.getValue())) {
            amount.setValue(v);
        }
        amount.moveCursorToEnd(false);
        // no need to wait for more typing
        amountChangedAt = ticks - 2;
    }

    private void change(int by) {
        int now = typedAmount();
        int max = max();
        // from the 1 it opens with, +10 means 10
        int next = now <= 1 && by > 1 ? by : now + by;
        if (by > 0 && max > 0 && now <= max) {
            next = Math.min(next, max);
        }
        set(next);
    }

    private void takeMax() {
        if (wantsMax && max() >= 0) {
            set(max());
        }
    }

    boolean isOpen() {
        return item != null;
    }

    void mouseClicked(double mx, double my, int button) {
        if (amount.mouseClicked(mx, my, button)) {
            amount.setFocused(true);
            return;
        }
        for (GrimButton b : steps) {
            if (b.mouseClicked(mx, my, button)) {
                return;
            }
        }
        go.mouseClicked(mx, my, button);
        cancel.mouseClicked(mx, my, button);
    }

    void mouseScrolled(double sy) {
        previewScroll = Math.max(0, previewScroll - (int) Math.signum(sy));
    }

    void keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            close();
        } else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            confirm();
        } else {
            amount.keyPressed(key, scan, mods);
        }
    }

    boolean charTyped(char c, int mods) {
        return amount.charTyped(c, mods);
    }

    private static final int CW = 228;
    private static final int CH = 196;
    private static final int PREVIEW_ROWS = 7;
    private int previewScroll;
    private int sentAmount = -1;
    private int amountChangedAt;
    private int ticks;

    private int craftX() {
        return screen.getGuiLeft() + (screen.getXSize() - CW) / 2;
    }

    private int craftY() {
        return screen.getGuiTop() + 14;
    }

    private int typedAmount() {
        try {
            return Math.max(0, Integer.parseInt(amount.getValue()));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    /** Asks the server what the craft would do, a moment after the amount stops changing. */
    void tick() {
        ticks++;
        if (item == null) {
            return;
        }
        takeMax();
        if (ticks - askedMax >= 20) {
            askedMax = ticks;
            PacketDistributor.sendToServer(new Payloads.MaxRequest(menu.containerId, item.key().stack()));
        }
        int n = typedAmount();
        if (n != sentAmount && n > 0 && ticks - amountChangedAt >= 4) {
            sentAmount = n;
            PacketDistributor.sendToServer(new Payloads.PreviewRequest(menu.containerId, item.key().stack(), n));
        }
    }

    /** One preview line: a small icon, the amount and name, and what makes it. */
    private record PreviewRow(@Nullable Payloads.PreviewLine line, @Nullable Component header, int color) {}

    private List<PreviewRow> previewRows(Theme t) {
        List<PreviewRow> rows = new ArrayList<>();
        Payloads.Preview p = menu.clientPreview;
        if (p == null || p.amount() != typedAmount()) {
            return rows;
        }
        if (!p.missing().isEmpty()) {
            rows.add(new PreviewRow(null, Component.translatable("gui.grimstorage.preview.missing"), t.danger()));
            p.missing().forEach(l -> rows.add(new PreviewRow(l, null, l.amount() < 0 ? t.textDim() : t.danger())));
        }
        if (!p.steps().isEmpty()) {
            rows.add(new PreviewRow(null, Component.translatable("gui.grimstorage.preview.steps"), t.accent()));
            p.steps().forEach(l -> rows.add(new PreviewRow(l, null, t.text())));
        }
        if (!p.used().isEmpty()) {
            rows.add(new PreviewRow(null, Component.translatable("gui.grimstorage.preview.used"), t.textDim()));
            p.used().forEach(l -> rows.add(new PreviewRow(l, null, t.textDim())));
        }
        return rows;
    }

    void render(GuiGraphics g, Theme t, int mouseX, int mouseY, float pt) {
        int w = CW, h = CH;
        int x = craftX(), y = craftY();
        g.pose().pushPose();
        g.pose().translate(0, 0, 400);
        g.fill(screen.getGuiLeft(), screen.getGuiTop(), screen.getGuiLeft() + screen.getXSize(), screen.getGuiTop() + screen.getYSize(), 0x80000000);
        Ui.panel(g, t, x, y, w, h);
        g.fill(x + 1, y + 2, x + w - 1, y + h - 1, Theme.withAlpha(t.panelTop(), 0xF0));
        g.pose().translate(0, 0, 10);
        Ui.slot(g, t, x + 9, y + 9);
        g.renderItem(item.key().stack(), x + 9, y + 9);
        Component title = Component.translatable("gui.grimstorage.craft.title");
        g.drawString(font, title, x + 32, y + 9, t.text(), false);
        int most = max();
        int tx = x + 38 + font.width(title);
        String can = (most < 0 ? Component.translatable("gui.grimstorage.craft.max_wait") : Component.translatable("gui.grimstorage.craft.max_is", Fmt.big(most)))
                .getString();
        TerminalScreen.small(g, Ui.fit(font, can, (int) ((x + w - 68 - tx) / 0.75f)), tx, y + 10, most < 0 ? t.textFaint() : most == 0 ? t.danger() : t.ok());
        String name = item.key().stack().getHoverName().getString();
        g.drawString(font, Ui.fit(font, name, w - 100), x + 32, y + 19, t.accent(), false);
        // amount box, top right
        Ui.field(g, t, x + w - 64, y + 9, 56, 14, true);
        amount.setPosition(x + w - 60, y + 12);
        amount.setWidth(50);
        Ui.textBox(amount, t);
        amount.render(g, mouseX, mouseY, pt);
        Ui.rule(g, t, x + 8, y + 30, w - 16);
        // the plan
        for (int i = 0; i < steps.size(); i++) {
            GrimButton b = steps.get(i);
            b.setPosition(x + 8 + i % 7 * 30, y + 35 + i / 7 * 15);
            b.render(g, mouseX, mouseY, pt);
        }
        int listY = y + 69, listH = PREVIEW_ROWS * 12;
        g.fill(x + 8, listY - 1, x + w - 8, listY + listH + 1, t.slot());
        List<PreviewRow> rows = previewRows(t);
        Payloads.Preview p = menu.clientPreview;
        boolean fresh = p != null && p.amount() == typedAmount();
        int max = Math.max(0, rows.size() - PREVIEW_ROWS);
        previewScroll = Math.max(0, Math.min(previewScroll, max));
        if (!fresh) {
            TerminalScreen.small(g, Component.translatable("gui.grimstorage.preview.working").getString(), x + 12, listY + 4, t.textFaint());
        }
        for (int i = 0; i < PREVIEW_ROWS && i + previewScroll < rows.size(); i++) {
            PreviewRow r = rows.get(i + previewScroll);
            int ry = listY + i * 12;
            if (r.header() != null) {
                TerminalScreen.small(g, r.header().getString(), x + 11, ry + 3, r.color());
                continue;
            }
            Payloads.PreviewLine l = r.line();
            if (l.amount() < 0) {
                // why the item above is missing, wrapped onto a second row only if it has to be cut
                TerminalScreen.small(g, Ui.fit(font, "\u21b3 " + l.by().getString(), (int) ((w - 30) / 0.75f)), x + 18, ry + 3, r.color());
                continue;
            }
            g.pose().pushPose();
            g.pose().translate(x + 13, ry + 2, 0);
            g.pose().scale(0.5f, 0.5f, 1f);
            g.renderItem(l.item(), 0, 0);
            g.pose().popPose();
            String text = Fmt.compact(l.amount()) + "x " + l.item().getHoverName().getString();
            if (l.item().isEmpty()) {
                // a fluid or chemical: the name is in "by"
                text = Fmt.compact(l.amount()) + " " + l.by().getString();
            } else if (!l.by().getString().isEmpty()) {
                text += "  \u00b7  " + l.by().getString();
            }
            TerminalScreen.small(g, Ui.fit(font, text, (int) ((w - 36) / 0.75f)), x + 24, ry + 3, r.color());
        }
        if (max > 0) {
            int barH = Math.max(8, listH * PREVIEW_ROWS / rows.size());
            int barY = listY + (listH - barH) * previewScroll / max;
            g.fill(x + w - 11, barY, x + w - 9, barY + barH, t.accentDim());
        }
        // summary and buttons
        int fy = listY + listH + 6;
        if (fresh) {
            Component summary = !p.ok()
                    ? Component.translatable(p.missing().isEmpty() ? "gui.grimstorage.preview.cant" : "gui.grimstorage.preview.short",
                            p.missing().stream().filter(l -> l.amount() >= 0).count())
                    : Component.translatable("gui.grimstorage.preview.time", Fmt.duration(p.seconds()));
            TerminalScreen.small(g, summary.getString(), x + 10, fy, p.ok() ? t.ok() : t.danger());
        }
        go.active = fresh && p.ok();
        go.setPosition(x + 8, y + h - 24);
        cancel.setPosition(x + w - 68, y + h - 24);
        go.render(g, mouseX, mouseY, pt);
        cancel.render(g, mouseX, mouseY, pt);
        g.pose().popPose();
    }

    void open(TerminalMenu.Entry e, int count) {
        item = e;
        amount.setValue(String.valueOf(count));
        menu.clientPreview = null;
        sentAmount = -1;
        previewScroll = 0;
        wantsMax = false;
        askedMax = ticks - 100;
        amountChangedAt = ticks - 10;
        amount.setResponder(v -> amountChangedAt = ticks);
        amount.setFocused(true);
        amount.moveCursorToEnd(false);
        amount.setHighlightPos(0);
        screen.setFocused(amount);
    }

    void close() {
        item = null;
        amount.setFocused(false);
        screen.setFocused(null);
    }

    void confirm() {
        if (item == null) {
            return;
        }
        int n;
        try {
            n = Integer.parseInt(amount.getValue());
        } catch (NumberFormatException ex) {
            n = 0;
        }
        if (n > 0) {
            screen.ghosts.ordered(item.key());
            PacketDistributor.sendToServer(new Payloads.TerminalCraft(menu.containerId, item.key().stack(), n));
        }
        close();
    }
}
