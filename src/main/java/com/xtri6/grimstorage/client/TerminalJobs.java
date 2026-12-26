package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.client.ui.Theme;
import com.xtri6.grimstorage.client.ui.Ui;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.net.Payloads;
import com.xtri6.grimstorage.storage.StorageNetwork;
import com.xtri6.grimstorage.util.Fmt;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** The terminal's crafting jobs tab: each running job with its steps, and buttons to cancel, pause or move it. */
final class TerminalJobs {
    private final TerminalScreen screen;
    private final TerminalMenu menu;
    private final Font font = Minecraft.getInstance().font;

    TerminalJobs(TerminalScreen screen) {
        this.screen = screen;
        this.menu = screen.getMenu();
    }

    /** How far the list can scroll, in lines. */
    int maxScroll() {
        return Math.max(0, jobLines().size() - screen.rows() * 18 / LINE);
    }

    /** Height of one line in the jobs list; a job's header takes two lines, each of its steps one. */
    private static final int LINE = 10;

    /** One line of the jobs list: a job's header (part 0 and 1) or one of its steps. */
    record JobLine(Payloads.JobView job, @Nullable Payloads.StepView step, int part) {}

    List<JobLine> jobLines() {
        List<JobLine> out = new ArrayList<>();
        String q = screen.searchText().toLowerCase(Locale.ROOT).trim();
        for (Payloads.JobView job : menu.clientJobs) {
            if (!q.isEmpty() && !q.startsWith("@") && !job.info().icon().getHoverName().getString().toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            out.add(new JobLine(job, null, 0));
            out.add(new JobLine(job, null, 1));
            for (Payloads.StepView st : job.steps()) {
                out.add(new JobLine(job, st, 0));
            }
        }
        return out;
    }

    private int jobsLeft() {
        return screen.getGuiLeft() + TerminalScreen.GX - 1;
    }

    private int jobsRight() {
        return screen.getGuiLeft() + TerminalScreen.GX + TerminalScreen.COLS * 18 - 1;
    }

    /** Controls on a job's header, right to left: cancel, pause / resume, move down, move up. */
    private static final StorageNetwork.JobAction[] CONTROLS = {StorageNetwork.JobAction.CANCEL, StorageNetwork.JobAction.PAUSE,
            StorageNetwork.JobAction.DOWN, StorageNetwork.JobAction.UP};
    private static final int CONTROL_W = 10;

    /** Which control of the job whose header starts at {@code y} the mouse is on, or -1. */
    private int controlAt(double mx, double my, int y) {
        if (my < y + 1 || my >= y + 11) {
            return -1;
        }
        for (int c = 0; c < CONTROLS.length; c++) {
            int right = jobsRight() - 1 - c * CONTROL_W;
            if (mx >= right - CONTROL_W + 1 && mx < right) {
                return c;
            }
        }
        return -1;
    }

    record JobControl(Payloads.JobView job, StorageNetwork.JobAction action) {}

    /** The job control under the mouse, or null. */
    @Nullable
    JobControl controlUnder(double mx, double my, int scroll) {
        List<JobLine> lines = jobLines();
        int top = screen.getGuiTop() + TerminalScreen.GY - 1;
        for (int i = Math.max(0, scroll - 1); i < lines.size() && i - scroll < screen.rows() * 18 / LINE; i++) {
            JobLine l = lines.get(i);
            if (l.step() == null && l.part() == 0) {
                int c = controlAt(mx, my, top + (i - scroll) * LINE);
                if (c >= 0) {
                    return new JobControl(l.job(), CONTROLS[c]);
                }
            }
        }
        return null;
    }

    private void drawControl(GuiGraphics g, Theme t, StorageNetwork.JobAction a, boolean paused, int x, int y, boolean hot) {
        int c = hot ? (a == StorageNetwork.JobAction.CANCEL ? t.danger() : t.accent()) : t.textFaint();
        int cx = x + CONTROL_W / 2;
        switch (a) {
            case CANCEL -> g.drawString(font, "\u00d7", cx - 3, y + 2, c, false);
            case PAUSE -> {
                if (paused) {
                    // play: a small triangle pointing right
                    for (int i = 0; i < 4; i++) {
                        g.fill(cx - 2 + i, y + 3 + i, cx - 1 + i, y + 10 - i, c);
                    }
                } else {
                    g.fill(cx - 3, y + 3, cx - 1, y + 9, c);
                    g.fill(cx + 1, y + 3, cx + 3, y + 9, c);
                }
            }
            case UP -> {
                for (int i = 0; i < 4; i++) {
                    g.fill(cx - i, y + 4 + i, cx + i + 1, y + 5 + i, c);
                }
            }
            case DOWN -> {
                for (int i = 0; i < 4; i++) {
                    g.fill(cx - 3 + i, y + 4 + i, cx + 4 - i, y + 5 + i, c);
                }
            }
            default -> {}
        }
    }

    /** Draws the running jobs; returns a tooltip for what the mouse is over. */
    @Nullable
    List<Component> draw(GuiGraphics g, Theme t, int mouseX, int mouseY, int scroll) {
        int x0 = jobsLeft(), x1 = jobsRight(), y0 = screen.getGuiTop() + TerminalScreen.GY - 1, y1 = y0 + screen.rows() * 18;
        List<JobLine> lines = jobLines();
        if (lines.isEmpty()) {
            Component none = Component.translatable(menu.clientJobs.isEmpty() ? "gui.grimstorage.jobs.empty" : "gui.grimstorage.jobs.no_match");
            g.drawString(font, none, x0 + (x1 - x0 - font.width(none)) / 2, y0 + 40, t.textDim(), false);
            if (menu.clientJobs.isEmpty()) {
                for (int i = 0; i < 2; i++) {
                    String hint = Component.translatable("gui.grimstorage.jobs.empty_hint" + (i + 1)).getString();
                    TerminalScreen.small(g, hint, x0 + (x1 - x0 - (int) (font.width(hint) * 0.75f)) / 2, y0 + 54 + i * 8, t.textFaint());
                }
            }
            return null;
        }
        List<Component> tip = null;
        g.enableScissor(x0, y0, x1, y1);
        int visible = screen.rows() * 18 / LINE;
        for (int i = Math.max(0, scroll - 1); i < lines.size() && i - scroll <= visible; i++) {
            JobLine l = lines.get(i);
            int y = y0 + (i - scroll) * LINE;
            Payloads.JobInfo info = l.job().info();
            if (l.step() == null) {
                if (l.part() != 0) {
                    continue;
                }
                // header: icon, amount and name, status, progress bar, cancel cross
                g.fill(x0, y, x1, y + 2 * LINE - 1, Theme.withAlpha(t.panelTop() & 0xFFFFFF, 0xC0));
                g.renderItem(info.icon(), x0 + 2, y + 2);
                if (info.paused()) {
                    g.fill(x0, y, x0 + 2, y + 2 * LINE - 1, t.warn());
                }
                String name = Fmt.compact(info.amount()) + "x " + info.icon().getHoverName().getString();
                g.drawString(font, Ui.fit(font, name, x1 - x0 - 24 - CONTROLS.length * CONTROL_W), x0 + 21, y + 2,
                        info.paused() ? t.textDim() : t.text(), false);
                TerminalScreen.small(g, Ui.fit(font, info.status().getString(), (int) ((x1 - x0 - 50) / 0.75f)), x0 + 21, y + 10, t.textDim());
                String pct = Math.round(info.progress() * 100) + "%";
                TerminalScreen.small(g, pct, x1 - 3 - (int) (font.width(pct) * 0.75f), y + 10, t.accent());
                Ui.bar(g, t, x0 + 21, y + 16, x1 - x0 - 24, 3, info.progress(), t.accent());
                int hotControl = mouseY >= y0 && mouseY < y1 ? controlAt(mouseX, mouseY, y) : -1;
                for (int c = 0; c < CONTROLS.length; c++) {
                    drawControl(g, t, CONTROLS[c], info.paused(), x1 - 1 - (c + 1) * CONTROL_W, y, c == hotControl);
                }
                if (hotControl >= 0) {
                    String key = switch (CONTROLS[hotControl]) {
                        case CANCEL -> "gui.grimstorage.jobs.cancel";
                        case PAUSE -> info.paused() ? "gui.grimstorage.jobs.resume" : "gui.grimstorage.jobs.pause";
                        case UP -> "gui.grimstorage.jobs.up";
                        case DOWN -> "gui.grimstorage.jobs.down";
                        default -> "gui.grimstorage.jobs.top";
                    };
                    tip = new ArrayList<>(List.of(Component.translatable(key)));
                    if (CONTROLS[hotControl] == StorageNetwork.JobAction.UP) {
                        tip.add(Component.translatable("gui.grimstorage.jobs.up_hint").withStyle(ChatFormatting.GRAY));
                    }
                } else if (mouseX >= x0 && mouseX < x1 && mouseY >= Math.max(y, y0) && mouseY < Math.min(y + 2 * LINE, y1)) {
                    tip = List.of(info.icon().getHoverName(), Component.literal(info.status().getString()).withStyle(ChatFormatting.GRAY),
                            Component.translatable("gui.grimstorage.jobs.ordered_by", info.source()).withStyle(ChatFormatting.DARK_GRAY));
                }
            } else {
                Payloads.StepView st = l.step();
                boolean done = st.finished() >= st.total();
                boolean busy = st.inMachines() > 0;
                g.pose().pushPose();
                g.pose().translate(x0 + 6, y + 1, 0);
                g.pose().scale(0.5f, 0.5f, 1f);
                g.renderItem(st.output(), 0, 0);
                g.pose().popPose();
                String text = Fmt.compact(st.finished()) + "/" + Fmt.compact(st.total()) + " \u00b7 " + st.machine().getString();
                if (busy) {
                    text += " \u00b7 " + Component.translatable("gui.grimstorage.jobs.in_machines", st.inMachines()).getString();
                }
                int color = done ? t.textFaint() : busy ? t.purple() : t.textDim();
                TerminalScreen.small(g, Ui.fit(font, done ? "\u2714 " + text : text, (int) ((x1 - x0 - 20) / 0.75f)), x0 + 17, y + 2, color);
                if (mouseX >= x0 && mouseX < x1 && mouseY >= Math.max(y, y0) && mouseY < Math.min(y + LINE, y1)) {
                    List<Component> lines2 = new ArrayList<>();
                    lines2.add(st.output().getHoverName());
                    lines2.add(Component.translatable(st.processing() ? "gui.grimstorage.jobs.step_machine" : "gui.grimstorage.jobs.step_craft",
                            st.machine()).withStyle(ChatFormatting.GRAY));
                    lines2.add(Component.translatable("gui.grimstorage.jobs.done", st.finished(), st.total()).withStyle(ChatFormatting.GRAY));
                    if (busy) {
                        lines2.add(Component.translatable("gui.grimstorage.jobs.in_machines", st.inMachines()).withStyle(ChatFormatting.LIGHT_PURPLE));
                    }
                    tip = lines2;
                }
            }
        }
        g.disableScissor();
        return tip;
    }
}
