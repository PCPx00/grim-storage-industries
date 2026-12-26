package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.xtri6.grimstorage.ClientConfig;
import com.xtri6.grimstorage.client.ui.GrimButton;
import com.xtri6.grimstorage.client.ui.Theme;
import com.xtri6.grimstorage.client.ui.Ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** The terminal's settings window, behind the gear. */
final class TerminalSettings {
    private final TerminalScreen screen;
    private final Font font = Minecraft.getInstance().font;
    private final List<GrimButton> buttons = new ArrayList<>();

    TerminalSettings(TerminalScreen screen) {
        this.screen = screen;
        build();
    }

    /** Clicks one of the buttons. False if the click was outside the window, which closes it. */
    boolean mouseClicked(double mx, double my, int button) {
        for (GrimButton b : new ArrayList<>(buttons)) {
            if (b.mouseClicked(mx, my, button)) {
                return true;
            }
        }
        return mx >= x() && mx < x() + 166 && my >= y() && my < y() + H;
    }

    private static Component onOff(String key, boolean on) {
        return Component.translatable(key, Component.translatable(on ? "gui.grimstorage.on" : "gui.grimstorage.off"));
    }

    private void build() {
        buttons.clear();
        boolean jei = RecipeViewerSearch.available();
        GrimButton sync = new GrimButton(0, 0, 150, 16, onOff("gui.grimstorage.settings.jei", jei && ClientConfig.jeiSync()), b -> {
            ClientConfig.set(ClientConfig.JEI_SYNC, !ClientConfig.jeiSync());
            if (TerminalScreen.syncing()) {
                screen.shareSearch();
            }
            b.setMessage(onOff("gui.grimstorage.settings.jei", ClientConfig.jeiSync()));
        });
        sync.active = jei;
        sync.setTooltip(Tooltip.create(Component.translatable(jei ? "gui.grimstorage.settings.jei.tooltip" : "gui.grimstorage.settings.jei.missing")));
        GrimButton focus = new GrimButton(0, 0, 150, 16, onOff("gui.grimstorage.settings.focus", ClientConfig.focusSearch()), b -> {
            ClientConfig.set(ClientConfig.FOCUS_SEARCH, !ClientConfig.focusSearch());
            b.setMessage(onOff("gui.grimstorage.settings.focus", ClientConfig.focusSearch()));
        });
        focus.setTooltip(Tooltip.create(Component.translatable("gui.grimstorage.settings.focus.tooltip")));
        GrimButton keep = new GrimButton(0, 0, 150, 16, onOff("gui.grimstorage.settings.keep", ClientConfig.keepSearch()), b -> {
            ClientConfig.set(ClientConfig.KEEP_SEARCH, !ClientConfig.keepSearch());
            b.setMessage(onOff("gui.grimstorage.settings.keep", ClientConfig.keepSearch()));
        });
        keep.setTooltip(Tooltip.create(Component.translatable("gui.grimstorage.settings.keep.tooltip")));
        GrimButton alerts = new GrimButton(0, 0, 150, 16, onOff("gui.grimstorage.settings.alerts", ClientConfig.craftAlerts()), b -> {
            ClientConfig.set(ClientConfig.CRAFT_ALERTS, !ClientConfig.craftAlerts());
            b.setMessage(onOff("gui.grimstorage.settings.alerts", ClientConfig.craftAlerts()));
        });
        alerts.setTooltip(Tooltip.create(Component.translatable("gui.grimstorage.settings.alerts.tooltip")));
        ClientConfig.TerminalSize now = ClientConfig.terminalSize();
        GrimButton size = new GrimButton(0, 0, 150, 16, Component.translatable("gui.grimstorage.settings.size",
                Component.translatable("gui.grimstorage.size." + now.name().toLowerCase(Locale.ROOT))), b -> {
            ClientConfig.TerminalSize[] all = ClientConfig.TerminalSize.values();
            ClientConfig.setTerminalSize(all[(now.ordinal() + 1) % all.length]);
            screen.resized();
        });
        size.setTooltip(Tooltip.create(Component.translatable("gui.grimstorage.settings.size.tooltip", screen.rows(), screen.rowsThatFit())));
        GrimButton done = new GrimButton(0, 0, 150, 16, Component.translatable("gui.done"), b -> screen.closeSettings(), true);
        buttons.addAll(List.of(sync, focus, keep, alerts, size, done));
    }

    private int x() {
        return screen.getGuiLeft() + (screen.getXSize() - 166) / 2;
    }

    private int y() {
        return screen.getGuiTop() + 10;
    }

    private static final int H = 26 + 6 * 20;

    void render(GuiGraphics g, Theme t, int mouseX, int mouseY, float pt) {
        int w = 166, x = x(), y = y();
        g.pose().pushPose();
        g.pose().translate(0, 0, 400);
        g.fill(screen.getGuiLeft(), screen.getGuiTop(), screen.getGuiLeft() + screen.getXSize(), screen.getGuiTop() + screen.getYSize(), 0x80000000);
        Ui.panel(g, t, x, y, w, H);
        g.fill(x + 1, y + 2, x + w - 1, y + H - 1, Theme.withAlpha(t.panelTop(), 0xF0));
        g.pose().translate(0, 0, 10);
        g.drawString(font, Component.translatable("gui.grimstorage.settings"), x + 8, y + 8, t.text(), false);
        Ui.rule(g, t, x + 8, y + 18, w - 16);
        for (int i = 0; i < buttons.size(); i++) {
            GrimButton b = buttons.get(i);
            b.setPosition(x + 8, y + 24 + i * 20 + (i == buttons.size() - 1 ? 2 : 0));
            b.render(g, mouseX, mouseY, pt);
        }
        g.pose().popPose();
    }
}
