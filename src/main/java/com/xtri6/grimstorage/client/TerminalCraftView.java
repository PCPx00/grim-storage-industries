package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.ClientConfig;
import com.xtri6.grimstorage.client.ItemCategories.Category;
import com.xtri6.grimstorage.client.ui.Theme;
import com.xtri6.grimstorage.client.ui.Ui;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.storage.ItemKey;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

/**
 * The Craftable tab: what the network can make, in sections that fold open and shut. Kinds of items come first, then a
 * section for each mod with the rest of its items. Everything starts shut, so the tab opens as a short list.
 */
final class TerminalCraftView {
    private static final int COLS = TerminalScreen.COLS;
    /** This few items need no folding. */
    private static final int ALWAYS_OPEN = 3 * COLS;
    /** A mod with fewer items than this is listed under Misc. */
    private static final int MIN_MOD = 4;
    /** The order of the sections; an item goes in the first it fits. */
    private static final Category[] ORDER = {Category.TOOLS, Category.ARMOR, Category.FOOD, Category.INGOTS, Category.ORES, Category.BUILDING,
            Category.FARMING, Category.MOB_DROPS, Category.MISC};

    private static final class Section {
        final String id;
        final Component name;
        @Nullable
        final Category icon;
        final List<TerminalMenu.Entry> items = new ArrayList<>();
        final List<TerminalMenu.BulkEntry> bulk = new ArrayList<>();
        int can;
        int cannot;
        boolean open;

        Section(String id, Component name, @Nullable Category icon) {
            this.id = id;
            this.name = name;
            this.icon = icon;
        }
    }

    /** One line of the tab, 18 pixels high: a section's heading, or up to nine of its items. */
    private record Line(Section section, int from) {
        boolean heading() {
            return from < 0;
        }
    }

    /** What the player folded open or shut; kept while the game runs. */
    private static final Map<String, Boolean> FOLDED = new HashMap<>();
    /** The same while searching, where everything starts open. */
    private final Set<String> shutInSearch = new HashSet<>();
    private String search = "";

    private final TerminalScreen screen;
    private final Font font = Minecraft.getInstance().font;
    private List<Section> sections = List.of();
    private List<Line> lines = List.of();
    private Set<ItemKey> away = Set.of();
    private Set<ItemKey> shown = Set.of();

    TerminalCraftView(TerminalScreen screen) {
        this.screen = screen;
    }

    /** Only what can be made now, as the button says. A search looks through everything. */
    private boolean onlyReady() {
        return ClientConfig.onlyCanMake() && search.isEmpty();
    }

    /**
     * Sorts the list into sections. {@code away}: what can't be made right now. {@code keep}: something that was listed
     * stays, even if it just ran out of ingredients.
     */
    void build(TerminalList list, String typed, boolean keep) {
        String q = typed.trim();
        if (!q.equals(search)) {
            search = q;
            shutInSearch.clear();
        }
        away = list.away;
        Set<String> pins = new HashSet<>(ClientConfig.pinned());
        Section pinned = new Section("pinned", Component.translatable("gui.grimstorage.sections.pinned"), null);
        Map<Category, Section> kinds = new EnumMap<>(Category.class);
        for (Category c : ORDER) {
            kinds.put(c, new Section(c.name(), Component.translatable(c.langKey()), c));
        }
        Map<String, Section> mods = new HashMap<>();
        Set<ItemKey> now = new HashSet<>();
        boolean only = onlyReady();
        for (TerminalMenu.Entry e : list.view) {
            net.minecraft.resources.ResourceLocation id = BuiltInRegistries.ITEM.getKey(e.key().item());
            Section s;
            if (pins.contains(id.toString())) {
                s = pinned;
            } else {
                int mask = ItemCategories.mask(e.key().stack());
                s = null;
                for (Category c : ORDER) {
                    if ((mask & 1 << c.ordinal()) != 0) {
                        s = kinds.get(c);
                        break;
                    }
                }
                if (s == null) {
                    s = id.getNamespace().equals("minecraft") ? kinds.get(Category.MISC)
                            : mods.computeIfAbsent(id.getNamespace(), m -> new Section("mod:" + m, Component.literal(modName(m)), null));
                }
            }
            boolean can = can(e);
            if (can) {
                s.can++;
            } else {
                s.cannot++;
            }
            if (!only || can || s == pinned || keep && shown.contains(e.key())) {
                s.items.add(e);
                now.add(e.key());
            }
        }
        shown = now;
        Section misc = kinds.get(Category.MISC);
        Map<String, Section> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Section s : mods.values()) {
            if (s.can + s.cannot < MIN_MOD) {
                misc.items.addAll(s.items);
                misc.can += s.can;
                misc.cannot += s.cannot;
            } else {
                byName.put(s.name.getString() + "\u0000" + s.id, s);
            }
        }
        Section fluids = new Section("fluids", Component.translatable("gui.grimstorage.sections.fluids"), null);
        fluids.bulk.addAll(list.bulkView);
        List<Section> all = new ArrayList<>();
        all.add(pinned);
        all.add(fluids);
        for (Category c : ORDER) {
            if (c != Category.MISC) {
                all.add(kinds.get(c));
            }
        }
        all.addAll(byName.values());
        all.add(misc);
        all.removeIf(s -> s.items.isEmpty() && s.bulk.isEmpty());
        sections = all;
        layout();
    }

    private void layout() {
        int total = 0;
        for (Section s : sections) {
            total += s.items.size() + s.bulk.size();
        }
        List<Line> out = new ArrayList<>();
        for (Section s : sections) {
            s.open = !search.isEmpty() ? !shutInSearch.contains(s.id)
                    : FOLDED.getOrDefault(s.id, s.id.equals("pinned") || total <= ALWAYS_OPEN || sections.size() == 1);
            out.add(new Line(s, -1));
            for (int i = 0; s.open && i < s.items.size() + s.bulk.size(); i += COLS) {
                out.add(new Line(s, i));
            }
        }
        lines = out;
    }

    private static String modName(String id) {
        return ModList.get().getModContainerById(id).map(m -> m.getModInfo().getDisplayName()).orElse(id);
    }

    /** Every ingredient is stored or can be made. */
    boolean can(TerminalMenu.Entry e) {
        return e.craftable() && !away.contains(e.key());
    }

    int maxScroll() {
        return Math.max(0, lines.size() - screen.rows());
    }

    @Nullable
    private Line line(int i) {
        return i >= 0 && i < lines.size() ? lines.get(i) : null;
    }

    /** This line holds items, not a heading. */
    boolean itemLine(int i) {
        Line l = line(i);
        return l != null && !l.heading();
    }

    @Nullable
    TerminalMenu.BulkEntry bulk(int line, int col) {
        Line l = line(line);
        return l == null || l.heading() || l.from + col >= l.section.bulk.size() ? null : l.section.bulk.get(l.from + col);
    }

    @Nullable
    TerminalMenu.Entry item(int line, int col) {
        Line l = line(line);
        int i = l == null || l.heading() ? -1 : l.from + col - l.section.bulk.size();
        return i < 0 || i >= l.section.items.size() ? null : l.section.items.get(i);
    }

    /** Folds the section whose heading is on this line. False if it is no heading. */
    boolean click(int i) {
        Line l = line(i);
        if (l == null || !l.heading()) {
            return false;
        }
        if (!search.isEmpty()) {
            if (!shutInSearch.remove(l.section.id)) {
                shutInSearch.add(l.section.id);
            }
        } else {
            FOLDED.put(l.section.id, !l.section.open);
        }
        layout();
        return true;
    }

    /** Folds every section, or opens them all. For the check. */
    void foldAll(boolean open) {
        for (Section s : sections) {
            FOLDED.put(s.id, open);
        }
        layout();
    }

    /** Names of the sections, for the check. */
    Collection<String> names() {
        return sections.stream().map(s -> s.name.getString()).toList();
    }

    /** Draws the headings. {@code hot}: the line under the mouse, or -1. */
    void draw(GuiGraphics g, Theme t, int x0, int y0, int scroll, int hot) {
        int x1 = x0 + COLS * 18;
        if (lines.isEmpty()) {
            Component none = Component.translatable(!search.isEmpty() ? "gui.grimstorage.sections.no_match"
                    : onlyReady() && !away.isEmpty() ? "gui.grimstorage.sections.none_ready" : "gui.grimstorage.sections.none");
            int y = y0 + 36;
            for (var part : font.split(none, COLS * 18 - 16)) {
                g.drawString(font, part, x0 + (x1 - x0 - font.width(part)) / 2, y, t.textFaint(), false);
                y += 10;
            }
            return;
        }
        for (int row = 0; row < screen.rows(); row++) {
            Line l = line(scroll + row);
            if (l == null) {
                break;
            }
            if (!l.heading()) {
                continue;
            }
            Section s = l.section;
            int y = y0 + row * 18;
            g.fill(x0, y, x1, y + 17, scroll + row == hot ? t.buttonHover() : Theme.withAlpha(t.panelTop() & 0xFFFFFF, 0xC0));
            if (s.open) {
                g.fill(x0, y, x0 + 2, y + 17, t.accent());
            }
            if (s.icon != null) {
                com.mojang.blaze3d.systems.RenderSystem.enableBlend();
                g.blit(TerminalScreen.TAB_ICONS, x0 + 4, y + 1, s.icon.ordinal() * 16, 0, 16, 16, 176, 16);
            } else if (!s.bulk.isEmpty()) {
                BulkRender.draw(g, s.bulk.get(0).key(), x0 + 4, y + 1);
            } else {
                ItemStack icon = s.items.get(0).key().stack();
                g.renderItem(icon, x0 + 4, y + 1);
            }
            arrow(g, x1 - 12, y + 5, s.open, s.open ? t.accent() : t.textDim());
            g.drawString(font, Ui.fit(font, s.name.getString(), x1 - x0 - 42), x0 + 24, y + 1, s.open ? t.accent() : t.text(), false);
            TerminalScreen.small(g, count(s).getString(), x0 + 24, y + 10, t.textDim());
        }
    }

    private Component count(Section s) {
        if (!s.bulk.isEmpty()) {
            return Component.literal(String.valueOf(s.bulk.size()));
        }
        return s.cannot == 0 || onlyReady() ? Component.translatable("gui.grimstorage.sections.can", s.can)
                : Component.translatable("gui.grimstorage.sections.can_of", s.can, s.can + s.cannot);
    }

    /** A small triangle: down for open, right for shut. */
    private static void arrow(GuiGraphics g, int x, int y, boolean open, int color) {
        for (int i = 0; i < 4; i++) {
            if (open) {
                g.fill(x + i, y + 2 + i, x + 7 - i, y + 3 + i, color);
            } else {
                g.fill(x + 2 + i, y + i, x + 3 + i, y + 7 - i, color);
            }
        }
    }
}
