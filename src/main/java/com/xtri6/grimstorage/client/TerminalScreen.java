package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.ClientConfig;
import com.xtri6.grimstorage.client.ui.GrimButton;
import com.xtri6.grimstorage.client.ui.Theme;
import com.xtri6.grimstorage.client.ui.Ui;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.net.Payloads;
import com.xtri6.grimstorage.storage.BulkKind;
import com.xtri6.grimstorage.storage.StorageNetwork;
import com.xtri6.grimstorage.util.Fmt;

import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import org.lwjgl.glfw.GLFW;

/**
 * The storage terminal (block and wireless). Left: filter tabs. Middle: the network's items, search and sort.
 * Right: a 3x3 crafting grid that refills itself from the network, plus a storage gauge. Along the top: Everything,
 * items, each resource and the crafting jobs. The gear opens settings (JEI search sync, search focus and memory, size).
 *
 * Click an item to take a stack, right-click for half, shift-click to send it to your inventory, click with
 * an item held to store it. Craftable items show "Craft": click (or ctrl-click) to order a craft.
 * Middle-click a stored item to see everything it can be made into.
 */
public class TerminalScreen extends GrimScreen<TerminalMenu> {
    private static final int W = 272;
    private static final int H = 222;
    static final int COLS = 9;
    /** Rows of items at the normal size; the terminal can be made taller in its settings. */
    private static final int BASE_ROWS = 6;
    private static final int MAX_ROWS = 16;
    static final int GX = 8;
    static final int GY = 18;
    private static final int BAR_X = 174;
    private static final int RIGHT_X = 192;
    private static final int TAB_W = 22;
    private static final int TAB_H = 18;
    private static final String[] SORTS = {"gui.grimstorage.sort.count", "gui.grimstorage.sort.name", "gui.grimstorage.sort.mod", "gui.grimstorage.sort.recent"};

    /** Remembered between openings so the terminal reopens the way you left it. */
    private static ItemCategories.Category lastCategory = ItemCategories.Category.ALL;
    private static int lastSort;

    /** Which resource the terminal shows: null = items, otherwise fluids / chemicals / energy / Source. */
    private static BulkKind lastMode;
    private static final int TOP_W = 24;
    private static final int TOP_H = 21;

    /** The "Everything" tab: items and every other resource in one grid. */
    private static boolean lastAll;

    @Nullable
    private BulkKind mode = lastMode != null && lastMode.available() ? lastMode : null;
    private boolean all = lastAll;
    private ItemCategories.Category category = lastCategory;
    private EditBox search;
    private GrimButton sortButton;
    private int sort = lastSort;
    private int scroll;
    private boolean draggingBar;
    private int seenRevision = -1;
    private String seenSearch = "";
    private final TerminalList list = new TerminalList();

    /** Item rows shown, from the size setting. */
    private int rows = BASE_ROWS;
    /** The search, remembered between openings when "keep search" is on. */
    private static String lastSearch = "";
    /** JEI's search as we last saw it, to notice when it changes. */
    @Nullable
    private String lastJei;
    private boolean opened;

    /** The crafting jobs tab (last tab along the top). */
    private static boolean lastJobs;
    private boolean jobs = lastJobs;

    private boolean settingsOpen;
    private GrimButton settingsButton;

    private final TerminalJobs jobList;
    private final TerminalMachineList machines;
    private final TerminalCraftView sections;
    private GrimButton readyButton;
    private int sinceCanMake = 1000;
    @Nullable
    private java.util.BitSet seenCanMake;
    private GrimButton machineButton;
    private TerminalCraftPopup craft;
    private TerminalUsesPopup uses;
    final TerminalGhosts ghosts;
    private GrimButton craftMissing;
    /** Only there when the items in the grid can make more than one thing. */
    private RecipeSwapButton swapRecipe;
    private TerminalSettings settings;

    public TerminalScreen(TerminalMenu menu, Inventory inv, Component title) {
        super(menu, inv, title, W, H);
        this.inventoryLabelY = 129;
        this.jobList = new TerminalJobs(this);
        this.machines = new TerminalMachineList(this);
        this.sections = new TerminalCraftView(this);
        this.ghosts = new TerminalGhosts(this);
    }

    @Override
    protected int topExtra() {
        return TOP_H - 3;
    }

    /** How many item rows fit on this screen. */
    int rowsThatFit() {
        int free = height - topExtra() - 4 - H;
        return Math.max(BASE_ROWS, Math.min(MAX_ROWS, BASE_ROWS + free / 18));
    }

    @Override
    protected void init() {
        ClientConfig.TerminalSize size = ClientConfig.terminalSize();
        int fit = rowsThatFit();
        rows = size == ClientConfig.TerminalSize.AUTO ? fit : Math.max(BASE_ROWS, Math.min(size.rows, fit));
        int extra = (rows - BASE_ROWS) * 18;
        imageHeight = H + extra;
        inventoryLabelY = 129 + extra;
        menu.movePlayerInventory(140 + extra);
        super.init();
        TerminalList.freshen();
        Theme t = t();
        if (!opened) {
            opened = true;
            seenSearch = ClientConfig.keepSearch() ? lastSearch : "";
            if (syncing()) {
                RecipeViewerSearch.set(seenSearch);
            }
            lastJei = seenSearch;
        }
        search = new EditBox(font, leftPos + 100, topPos + 6, 76, 9, Component.translatable("gui.grimstorage.search"));
        search.setMaxLength(50);
        search.setBordered(false);
        Ui.textBox(search, t);
        search.setHint(Component.translatable("gui.grimstorage.search.hint").withColor(t.textFaint()));
        search.setValue(seenSearch);
        addRenderableWidget(search);
        if (ClientConfig.focusSearch() && (craft == null || !popupOpen()) && !settingsOpen) {
            search.setFocused(true);
            setFocused(search);
        }
        settingsButton = new GrimButton(leftPos + 240, topPos + 4, 13, 12, Component.literal("\u2699"), b -> toggleSettings());
        settingsButton.setTooltip(Tooltip.create(Component.translatable("gui.grimstorage.settings")));
        addRenderableWidget(settingsButton);
        settings = new TerminalSettings(this);
        sortButton = new GrimButton(leftPos + 182, topPos + 4, 14, 12, Component.literal("⇅"), b -> {
            sort = (sort + 1) % SORTS.length;
            lastSort = sort;
            refresh();
        });
        addRenderableWidget(sortButton);
        GrimButton clear = new GrimButton(leftPos + RIGHT_X + 60, topPos + 17, 11, 10, Component.literal("x"),
                b -> {
                    ghosts.clear();
                    PacketDistributor.sendToServer(new Payloads.ClearGrid(menu.containerId));
                });
        clear.setTooltip(Tooltip.create(Component.translatable("gui.grimstorage.craft.clear")));
        addRenderableWidget(clear);
        GrimButton write = new GrimButton(leftPos + RIGHT_X + 47, topPos + 17, 11, 10, Component.literal("\u270e"),
                b -> PacketDistributor.sendToServer(new Payloads.WriteCard(menu.containerId)));
        write.setTooltip(Tooltip.create(Component.translatable("gui.grimstorage.write_card")));
        addRenderableWidget(write);

        craftMissing = new GrimButton(leftPos + TerminalMenu.RESULT_X + 23, topPos + TerminalMenu.RESULT_Y, 16, 16, Component.literal("\u2692"),
                b -> {
                    ghosts.craftAll();
                    updateCraftMissing();
                }, true);
        addRenderableWidget(craftMissing);
        updateCraftMissing();

        swapRecipe = addRenderableWidget(new RecipeSwapButton(leftPos + TerminalMenu.RESULT_X - 19, topPos + TerminalMenu.RESULT_Y, 16, 16, menu,
                menu.gridStart, menu.resultIndex));
        swapRecipe.update();

        machineButton = new GrimButton(leftPos + RIGHT_X, topPos + 184, W - RIGHT_X - 8, 14, Component.empty(), b -> toggleMachines());
        machineButton.setTooltip(Tooltip.create(Component.translatable("gui.grimstorage.machines.button")));
        addRenderableWidget(machineButton);
        readyButton = new GrimButton(leftPos + RIGHT_X, topPos + 200, W - RIGHT_X - 8, 14, Component.empty(), b -> {
            ClientConfig.setOnlyCanMake(!ClientConfig.onlyCanMake());
            scroll = 0;
            refresh();
        });
        readyButton.setTooltip(Tooltip.create(Component.translatable("gui.grimstorage.sections.button")));
        addRenderableWidget(readyButton);
        updateMachineButton();
        if (craft == null) {
            craft = new TerminalCraftPopup(this);
            uses = new TerminalUsesPopup(this);
        }
        refresh();
    }

    /** The hammer next to the result: only there while the grid misses something the network can make. */
    private void updateCraftMissing() {
        int n = ghosts.craftableCount();
        if (n > 0 && !craftMissing.visible || n != missingShown) {
            craftMissing.setTooltip(Tooltip.create(Component.translatable("gui.grimstorage.ghost.craft_all", n)));
        }
        missingShown = n;
        craftMissing.visible = n > 0;
    }

    private int missingShown = -1;

    private boolean craftTab() {
        return mode == null && !all && !jobs && category == ItemCategories.Category.CRAFTABLE;
    }

    private boolean machinesOpen() {
        return machines.open && craftTab();
    }

    private void toggleMachines() {
        machines.open = !machines.open;
        scroll = 0;
        refresh();
    }

    /** The button under the storage gauge, in the Craftable tab: the machine shown, or all of them. */
    private void updateMachineButton() {
        machineButton.visible = craftTab();
        readyButton.visible = craftTab() && !machines.open;
        readyButton.setMessage(Component.literal(Ui.fit(font, Component.translatable(ClientConfig.onlyCanMake() ? "gui.grimstorage.sections.only"
                : "gui.grimstorage.sections.all").getString(), W - RIGHT_X - 14)));
        TerminalMenu.Machine m = machines.selected();
        String name = (m == null ? Component.translatable("gui.grimstorage.machines.all") : m.name()).getString();
        String arrow = machines.open ? " \u25b4" : " \u25be";
        machineButton.setMessage(Component.literal(Ui.fit(font, name, W - RIGHT_X - 14 - font.width(arrow)) + arrow));
    }

    static boolean syncing() {
        return ClientConfig.jeiSync() && RecipeViewerSearch.available();
    }

    @Override
    public void removed() {
        super.removed();
        lastSearch = search == null ? "" : search.getValue();
    }

    // ------------------------------------------------------------------ settings

    private void toggleSettings() {
        settingsOpen = !settingsOpen;
        if (settingsOpen) {
            craft.close();
            uses.close();
            search.setFocused(false);
        }
    }

    void closeSettings() {
        settingsOpen = false;
    }

    /** The size setting changed: lay the screen out again. */
    void resized() {
        scroll = 0;
        init(minecraft, width, height);
    }

    /** Copies this search to the recipe viewer. */
    void shareSearch() {
        RecipeViewerSearch.set(search.getValue());
        lastJei = search.getValue();
    }

    String searchText() {
        return search == null ? "" : search.getValue();
    }

    int rows() {
        return rows;
    }

    /** Text at three quarters size. */
    static void small(GuiGraphics g, String text, int x, int y, int color) {
        var font = net.minecraft.client.Minecraft.getInstance().font;
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(0.75f, 0.75f, 1f);
        g.drawString(font, text, 0, 0, color, false);
        g.pose().popPose();
    }

    // ------------------------------------------------------------------ data

    private boolean held;
    private int seenTable;
    /** The item under the mouse in the grid this frame, for the R key (recipes). */
    @Nullable
    private TerminalMenu.Entry hoverEntry;

    private void refresh() {
        refresh(false);
    }

    private void refresh(boolean keepOrder) {
        seenRevision = menu.clientRevision;
        seenTable = TableList.revision;
        seenSearch = search.getValue();
        list.refresh(menu, seenSearch, category, mode, all, sort, keepOrder, machines.selected());
        if (craftTab()) {
            list.recount(menu);
            sections.build(list, seenSearch, keepOrder);
        }
        scroll = Math.max(0, Math.min(scroll, maxScroll()));
        if (sortButton != null) {
            sortButton.setTooltip(Tooltip.create(Component.translatable(SORTS[sort])));
        }
    }

    private int shownCount() {
        return all || craftTab() ? list.bulkView.size() + list.view.size() : mode == null ? list.view.size() : mode.typed() ? list.bulkView.size() : 0;
    }

    private int maxScroll() {
        if (jobs) {
            return jobList.maxScroll();
        }
        if (machinesOpen()) {
            return machines.maxScroll();
        }
        if (craftTab()) {
            return sections.maxScroll();
        }
        return Math.max(0, (shownCount() + COLS - 1) / COLS - rows);
    }

    @Nullable
    private TerminalMenu.BulkEntry bulkAt(double mx, double my) {
        int col = (int) Math.floor((mx - leftPos - GX) / 18.0);
        int row = (int) Math.floor((my - topPos - GY) / 18.0);
        if (col < 0 || col >= COLS || row < 0 || row >= rows) {
            return null;
        }
        if (craftTab()) {
            return sections.bulk(scroll + row, col);
        }
        int idx = (scroll + row) * COLS + col;
        return idx < list.bulkView.size() ? list.bulkView.get(idx) : null;
    }

    // ------------------------------------------------------------------ resource tabs (top edge)

    /** Index 0 is items; after that, every resource kind whose mod is installed. */
    private List<BulkKind> modes() {
        List<BulkKind> out = new ArrayList<>();
        out.add(null);
        for (BulkKind k : BulkKind.values()) {
            if (k.available()) {
                out.add(k);
            }
        }
        return out;
    }

    private int topX(int i) {
        return leftPos + 8 + i * (TOP_W + 2);
    }

    /** Display index of the crafting jobs tab: after every resource tab. */
    private int jobsTab() {
        return modes().size() + 1;
    }

    /**
     * Display index of the top tab under the mouse: 0 is Everything, then items, then each resource (modes() + 1),
     * and last the crafting jobs.
     */
    private int topAt(double mx, double my) {
        if (my < topPos - TOP_H + 3 || my >= topPos) {
            return -1;
        }
        List<BulkKind> modes = modes();
        for (int i = 0; i <= modes.size() + 1; i++) {
            if (mx >= topX(i) && mx < topX(i) + TOP_W) {
                return i;
            }
        }
        return -1;
    }

    private void drawTop(GuiGraphics g, Theme t, int i, @Nullable BulkKind kind, int mouseX, int mouseY) {
        boolean everything = i == 0;
        boolean jobTab = i == jobsTab();
        boolean selected = jobTab ? jobs : !jobs && (everything ? all : !all && kind == mode);
        int x = topX(i);
        int y = topPos - TOP_H + 3 - (selected ? 2 : 0);
        int bottom = topPos + 1;
        boolean hover = !selected && topAt(mouseX, mouseY) == i;
        g.fill(x, y + 1, x + TOP_W, bottom, t.border());
        g.fill(x + 1, y, x + TOP_W - 1, bottom, t.border());
        int fill = selected ? t.panelAlpha() | (t.panelTop() & 0xFFFFFF) : hover ? t.buttonHover() : Theme.withAlpha(t.panelBottom(), 0xD0);
        g.fill(x + 1, y + 1, x + TOP_W - 1, bottom, fill);
        if (selected) {
            g.fill(x + 2, y + 1, x + TOP_W - 2, y + 2, t.accent());
        }
        g.renderItem(jobTab ? new ItemStack(com.xtri6.grimstorage.Registration.ASSEMBLER.get())
                : everything ? new ItemStack(com.xtri6.grimstorage.Registration.DRIVE.get())
                : kind == null ? new ItemStack(net.minecraft.world.item.Items.CHEST) : BulkRender.icon(kind), x + 4, y + 3);
        if (jobTab && !menu.clientJobs.isEmpty()) {
            Ui.cornerText(g, font, String.valueOf(menu.clientJobs.size()), x + 21, y + 19, t.accent(), 2f / 3f);
        }
    }

    private Component topName(int display) {
        if (display == jobsTab()) {
            return Component.translatable("gui.grimstorage.kind.jobs");
        }
        return display == 0 ? Component.translatable("gui.grimstorage.kind.all") : modeName(modes().get(display - 1));
    }

    private Component modeName(@Nullable BulkKind kind) {
        return Component.translatable(kind == null ? "gui.grimstorage.kind.items" : "gui.grimstorage.kind." + kind.id());
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        craft.tick();
        ghosts.tick();
        updateCraftMissing();
        swapRecipe.update();
        updateMachineButton();
        if (craftTab() && ++sinceCanMake >= 30) {
            sinceCanMake = 0;
            PacketDistributor.sendToServer(new Payloads.CanMakeRequest(menu.containerId));
        }
        boolean shift = hasShiftDown();
        String typed = search.getValue();
        if (syncing() && typed.equals(seenSearch)) {
            // typed into JEI's search: follow it
            String j = RecipeViewerSearch.get();
            if (j != null && !j.equals(lastJei)) {
                lastJei = j;
                if (!j.equals(typed)) {
                    search.setValue(j);
                    typed = j;
                }
            }
        }
        if (!typed.equals(seenSearch)) {
            if (syncing() && !typed.equals(lastJei)) {
                RecipeViewerSearch.set(typed);
                lastJei = typed;
            }
            refresh();
        } else if (craftTab() && seenCanMake != menu.clientCanMake) {
            // the first answer puts what can be made first; later ones leave everything where it is
            boolean first = seenCanMake == null;
            seenCanMake = menu.clientCanMake;
            if (first) {
                refresh();
            } else {
                sections.build(list, seenSearch, true);
            }
        } else if (craftTab() && menu.clientRevision != seenRevision && TableList.revision == seenTable && list.recount(menu)) {
            // only amounts changed
            seenRevision = menu.clientRevision;
        } else if (menu.clientRevision != seenRevision || TableList.revision != seenTable) {
            // counts changed (a craft, a job step): keep the order, so the item under the cursor does not jump
            refresh(true);
        } else if (held && !shift) {
            // let go of shift: sort again
            refresh();
        }
        held = shift;
        Ui.textBox(search, t());
    }

    @Nullable
    private TerminalMenu.Entry entryAt(double mx, double my) {
        int col = (int) Math.floor((mx - leftPos - GX) / 18.0);
        int row = (int) Math.floor((my - topPos - GY) / 18.0);
        if (col < 0 || col >= COLS || row < 0 || row >= rows) {
            return null;
        }
        if (craftTab()) {
            return sections.item(scroll + row, col);
        }
        int idx = (scroll + row) * COLS + col - (all ? list.bulkView.size() : 0);
        return idx >= 0 && idx < list.view.size() ? list.view.get(idx) : null;
    }

    private boolean inGrid(double mx, double my) {
        return mx >= leftPos + GX - 1 && mx < leftPos + GX + COLS * 18 - 1 && my >= topPos + GY - 1 && my < topPos + GY + rows * 18 - 1;
    }

    private boolean onBar(double mx, double my) {
        return mx >= leftPos + BAR_X && mx < leftPos + BAR_X + 10 && my >= topPos + GY - 1 && my < topPos + GY + rows * 18 - 1;
    }

    // ------------------------------------------------------------------ tabs

    private int tabX() {
        return leftPos - TAB_W + 3;
    }

    private int tabY(int i) {
        return topPos + 6 + i * (TAB_H + 1);
    }

    @Nullable
    private ItemCategories.Category tabAt(double mx, double my) {
        if (jobs || mode != null || all || mx < tabX() || mx >= leftPos) {
            return null;
        }
        for (ItemCategories.Category c : ItemCategories.Category.values()) {
            int y = tabY(c.ordinal());
            if (my >= y && my < y + TAB_H) {
                return c;
            }
        }
        return null;
    }

    private void drawTab(GuiGraphics g, Theme t, ItemCategories.Category c, int mouseX, int mouseY) {
        boolean selected = c == category;
        int x = tabX() - (selected ? 2 : 0);
        int y = tabY(c.ordinal());
        int right = leftPos + 1;
        boolean hover = !selected && tabAt(mouseX, mouseY) == c;
        g.fill(x + 1, y, right, y + TAB_H, t.border());
        g.fill(x, y + 1, right, y + TAB_H - 1, t.border());
        int fill = selected ? t.panelAlpha() | (t.panelTop() & 0xFFFFFF) : hover ? t.buttonHover() : Theme.withAlpha(t.panelBottom(), 0xD0);
        g.fill(x + 1, y + 1, right, y + TAB_H - 1, fill);
        if (selected) {
            g.fill(x + 1, y + 2, x + 2, y + TAB_H - 2, t.accent());
        }
        boolean empty = c != ItemCategories.Category.ALL && list.categoryCounts[c.ordinal()] == 0;
        RenderSystem.enableBlend();
        g.setColor(1f, 1f, 1f, empty && !selected ? 0.4f : 1f);
        g.blit(TAB_ICONS, x + (selected ? 3 : 2), y + 1, c.ordinal() * 16, 0, 16, 16, 176, 16);
        g.setColor(1f, 1f, 1f, 1f);
    }

    static final ResourceLocation TAB_ICONS = ResourceLocation.fromNamespaceAndPath(com.xtri6.grimstorage.GrimStorage.MODID,
            "textures/gui/terminal_tabs.png");

    @Override
    protected boolean hasClickedOutside(double mx, double my, int guiLeft, int guiTop, int button) {
        return tabAt(mx, my) == null && topAt(mx, my) < 0 && super.hasClickedOutside(mx, my, guiLeft, guiTop, button);
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        Theme t = t();
        // buttons are drawn after this, so one that no longer belongs is gone the moment the tab changes
        machineButton.visible = craftTab();
        readyButton.visible = craftTab() && !machines.open;
        List<BulkKind> modes = modes();
        int selectedTop = jobs ? jobsTab() : all ? 0 : modes.indexOf(mode) + 1;
        for (int i = 0; i <= modes.size() + 1; i++) {
            if (i != selectedTop) {
                drawTop(g, t, i, i == 0 || i > modes.size() ? null : modes.get(i - 1), mouseX, mouseY);
            }
        }
        if (mode == null && !all && !jobs) {
            for (ItemCategories.Category c : ItemCategories.Category.values()) {
                if (c != category) {
                    drawTab(g, t, c, mouseX, mouseY);
                }
            }
        }
        super.renderBg(g, partialTick, mouseX, mouseY);
        g.pose().pushPose();
        g.pose().translate(0, 0, 50);
        if (mode == null && !all && !jobs) {
            drawTab(g, t, category, mouseX, mouseY);
        }
        drawTop(g, t, selectedTop, all || jobs ? null : mode, mouseX, mouseY);
        g.pose().popPose();
    }

    @Override
    protected void drawExtraBg(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = t();
        if (jobs || machinesOpen()) {
            g.fill(leftPos + GX - 1, topPos + GY - 1, leftPos + GX + COLS * 18 - 1, topPos + GY + rows * 18 - 1, t.slot());
        } else {
            for (int r = 0; r < rows; r++) {
                if (craftTab() && !sections.itemLine(scroll + r)) {
                    g.fill(leftPos + GX - 1, topPos + GY - 1 + r * 18, leftPos + GX + COLS * 18 - 1, topPos + GY + 17 + r * 18, t.slot());
                    continue;
                }
                for (int c = 0; c < COLS; c++) {
                    Ui.slot(g, t, leftPos + GX + c * 18, topPos + GY + r * 18);
                }
            }
        }
        ghosts.draw(g, t);
        Ui.field(g, t, leftPos + 97, topPos + 4, 82, 12, search.isFocused());
        int max = maxScroll();
        Ui.scrollbar(g, t, leftPos + BAR_X, topPos + GY - 1, 10, rows * 18, max == 0 ? 0 : scroll / (float) max, max > 0,
                draggingBar || onBar(mouseX, mouseY));
        // right column divider and crafting arrow
        g.fill(leftPos + RIGHT_X - 4, topPos + 18, leftPos + RIGHT_X - 3, topPos + imageHeight - 8, Theme.withAlpha(t.border() & 0xFFFFFF, 0x90));
        Ui.arrow(g, t, leftPos + TerminalMenu.RESULT_X + 3, topPos + 86, 0, true);
        // storage gauge
        long used = mode == null ? menu.clientUsed : menu.clientBulkStats[mode.ordinal() * 2];
        long cap = mode == null ? menu.clientCapacity : menu.clientBulkStats[mode.ordinal() * 2 + 1];
        float fill = cap <= 0 ? 0 : (float) used / cap;
        boolean endless = mode != null && Fmt.endless(mode, used);
        int color = endless ? t.accent() : fill > 0.95f ? t.danger() : fill > 0.8f ? t.warn() : t.accent();
        Ui.bar(g, t, leftPos + RIGHT_X, topPos + 152, W - RIGHT_X - 8, 6, fill, color);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        Theme t = t();
        String name = Ui.fit(font, title.getString(), 86);
        g.drawString(font, name, 8, 6, t.text(), false);
        g.drawString(font, playerInventoryTitle, 8, inventoryLabelY, t.textDim(), false);
        g.drawString(font, Component.translatable("gui.grimstorage.crafting"), RIGHT_X, 18, t.textDim(), false);
        g.drawString(font, Component.translatable("gui.grimstorage.storage"), RIGHT_X, 141, t.textDim(), false);
        if (mode == null) {
            String used = Fmt.compact(menu.clientUsed) + " / " + Fmt.compact(menu.clientCapacity);
            g.drawString(font, used, RIGHT_X, 162, t.text(), false);
            g.drawString(font, Component.translatable("gui.grimstorage.types", list.storedTypes), RIGHT_X, 172, t.textFaint(), false);
            if (!jobs && !craftTab()) {
                g.drawString(font, Ui.fit(font, (all ? Component.translatable("gui.grimstorage.kind.all")
                        : Component.translatable(category.langKey())).getString(), W - RIGHT_X - 8), RIGHT_X, 190, t.accent(), false);
            }
        } else {
            long used = menu.clientBulkStats[mode.ordinal() * 2];
            long cap = menu.clientBulkStats[mode.ordinal() * 2 + 1];
            g.drawString(font, Fmt.amount(mode, used), RIGHT_X, 162, t.text(), false);
            if (!Fmt.endless(mode, used)) {
                g.drawString(font, Component.translatable("gui.grimstorage.of", Fmt.amount(mode, cap)), RIGHT_X, 172, t.textFaint(), false);
            }
            if (!jobs) {
                g.drawString(font, modeName(mode), RIGHT_X, 190, t.accent(), false);
            }
        }
        if (jobs) {
            g.drawString(font, Ui.fit(font, Component.translatable("gui.grimstorage.kind.jobs").getString(), W - RIGHT_X - 8),
                    RIGHT_X, 190, t.accent(), false);
            g.drawString(font, Component.translatable("gui.grimstorage.jobs.running", menu.clientJobs.size()), RIGHT_X, 200, t.textFaint(), false);
        } else if (!craftTab() && (mode == null || mode.typed()) || machinesOpen()) {
            g.drawString(font, machinesOpen() ? Component.translatable("gui.grimstorage.machines.count", TableList.machines(menu).size())
                    : Component.translatable("gui.grimstorage.showing", shownCount()), RIGHT_X, 200, t.textFaint(), false);
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        Theme t = t();
        TerminalMenu.Entry hovered = null;
        TerminalMenu.BulkEntry bulkHovered = null;
        List<Component> jobTip = null;
        if (jobs) {
            scroll = Math.max(0, Math.min(scroll, maxScroll()));
            jobTip = jobList.draw(g, t, mouseX, mouseY, scroll);
        } else if (machinesOpen()) {
            scroll = Math.max(0, Math.min(scroll, maxScroll()));
            jobTip = machines.draw(g, t, mouseX, mouseY, scroll, list.categoryCounts[ItemCategories.Category.CRAFTABLE.ordinal()]);
        } else if (all || craftTab() || (mode != null && mode.typed())) {
            if (craftTab()) {
                scroll = Math.max(0, Math.min(scroll, maxScroll()));
                sections.draw(g, t, leftPos + GX - 1, topPos + GY - 1, scroll,
                        !popupOpen() && inGrid(mouseX, mouseY) ? scroll + (mouseY - topPos - GY + 1) / 18 : -1);
            }
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < COLS; c++) {
                    int idx = (scroll + r) * COLS + c;
                    TerminalMenu.BulkEntry e = craftTab() ? sections.bulk(scroll + r, c) : idx < list.bulkView.size() ? list.bulkView.get(idx) : null;
                    if (e == null) {
                        break;
                    }
                    int x = leftPos + GX + c * 18;
                    int y = topPos + GY + r * 18;
                    BulkRender.draw(g, e.key(), x, y);
                    Ui.cornerText(g, font, Fmt.shortAmount(e.key().kind(), e.amount()), x + 17, y + 16, 0xFFFFFFFF, 2f / 3f);
                    if (mouseX >= x - 1 && mouseX < x + 17 && mouseY >= y - 1 && mouseY < y + 17) {
                        bulkHovered = e;
                        g.pose().pushPose();
                        g.pose().translate(0, 0, 310);
                        g.fill(x, y, x + 16, y + 16, t.hover());
                        g.pose().popPose();
                    }
                }
            }
            if (!all && mode != null && list.bulkView.isEmpty() && menu.clientOnline) {
                Component none = Component.translatable("gui.grimstorage.bulk.empty", modeName(mode));
                g.drawString(font, none, leftPos + GX + (COLS * 18 - font.width(none)) / 2, topPos + GY + 46, t.textFaint(), false);
            }
        } else if (mode != null) {
            drawPool(g, t, mode);
        }
        boolean crafts = craftTab();
        int offset = all ? list.bulkView.size() : 0;
        java.util.List<String> pins = ClientConfig.pinned();
        for (int r = 0; r < rows && mode == null && !jobs && !machinesOpen(); r++) {
            for (int c = 0; c < COLS; c++) {
                int idx = (scroll + r) * COLS + c - offset;
                if (idx < 0) {
                    continue;
                }
                TerminalMenu.Entry e = crafts ? sections.item(scroll + r, c) : idx < list.view.size() ? list.view.get(idx) : null;
                if (e == null) {
                    if (crafts) {
                        continue;
                    }
                    break;
                }
                int x = leftPos + GX + c * 18;
                int y = topPos + GY + r * 18;
                g.renderItem(e.key().stack(), x, y);
                if (!pins.isEmpty() && pins.contains(BuiltInRegistries.ITEM.getKey(e.key().item()).toString())) {
                    g.pose().pushPose();
                    g.pose().translate(0, 0, 300);
                    g.fill(x - 1, y - 1, x + 3, y + 3, t.accent());
                    g.pose().popPose();
                }
                boolean ghost = crafts ? !sections.can(e) : e.count() == 0 && !e.craftable();
                if (ghost) {
                    // ran out while shift is held: its spot stays, faded, until shift is let go
                    g.pose().pushPose();
                    g.pose().translate(0, 0, 300);
                    g.fill(x, y, x + 16, y + 16, Theme.withAlpha(t.panelBottom() & 0xFFFFFF, 0xB0));
                    g.pose().popPose();
                }
                if (e.count() > 0) {
                    Ui.cornerText(g, font, Fmt.compact(e.count()), x + 17, y + 16, 0xFFFFFFFF, 2f / 3f);
                } else if (!ghost && !crafts) {
                    Ui.cornerText(g, font, Component.translatable("gui.grimstorage.craft.short").getString(), x + 17, y + 16, t.accent(), 0.5f);
                }
                if (!popupOpen() && mouseX >= x - 1 && mouseX < x + 17 && mouseY >= y - 1 && mouseY < y + 17) {
                    hovered = e;
                    g.pose().pushPose();
                    g.pose().translate(0, 0, 310);
                    g.fill(x, y, x + 16, y + 16, t.hover());
                    g.pose().popPose();
                }
            }
        }
        if (!menu.clientOnline) {
            Component off = Component.translatable("gui.grimstorage.terminal.offline");
            g.pose().pushPose();
            g.pose().translate(0, 0, 300);
            int tx = leftPos + GX + (COLS * 18 - font.width(off)) / 2;
            g.fill(tx - 6, topPos + GY + 40, tx + font.width(off) + 6, topPos + GY + 58, Theme.withAlpha(0x000000, 0xB0));
            g.drawString(font, off, tx, topPos + GY + 45, t.danger(), false);
            g.pose().popPose();
        }
        if (settingsOpen) {
            settings.render(g, t, mouseX, mouseY, partialTick);
            return;
        }
        TerminalMenu.Entry ghost = popupOpen() ? null : ghosts.at(mouseX, mouseY);
        hoverEntry = ghost != null ? ghost : hovered;
        ItemCategories.Category tab = !popupOpen() ? tabAt(mouseX, mouseY) : null;
        int top = !popupOpen() ? topAt(mouseX, mouseY) : -1;
        if (craft.isOpen()) {
            craft.render(g, t, mouseX, mouseY, partialTick);
        } else if (uses.isOpen()) {
            uses.render(g, t, mouseX, mouseY, partialTick);
        } else if (top >= 0) {
            g.renderTooltip(font, topName(top), mouseX, mouseY);
        } else if (bulkHovered != null) {
            List<Component> lines = new ArrayList<>();
            lines.add(BulkRender.name(bulkHovered.key()));
            BulkKind k = bulkHovered.key().kind();
            lines.add(Component.literal(Fmt.amount(k, bulkHovered.amount())).withStyle(ChatFormatting.GRAY));
            String hint = switch (k) {
                case FLUID -> "gui.grimstorage.bulk.hint_fluid";
                case CHEMICAL -> "gui.grimstorage.bulk.hint_chemical";
                case EXPERIENCE -> "gui.grimstorage.bulk.hint_xp";
                default -> "gui.grimstorage.bulk.hint_pool";
            };
            lines.add(craftTab() ? Component.translatable("gui.grimstorage.machines.fluid_hint").withStyle(ChatFormatting.DARK_AQUA)
                    : Component.translatable(hint).withStyle(ChatFormatting.DARK_AQUA));
            g.renderComponentTooltip(font, lines, mouseX, mouseY);
        } else if (ghost != null && menu.getCarried().isEmpty()) {
            List<Component> lines = new ArrayList<>(Screen.getTooltipFromItem(minecraft, ghost.key().stack()));
            lines.add(Component.translatable("gui.grimstorage.ghost.missing").withStyle(ChatFormatting.RED));
            if (ghost.craftable()) {
                lines.add(Component.translatable("gui.grimstorage.ghost.craft").withStyle(ChatFormatting.AQUA));
            }
            if (ViewerShow.available()) {
                lines.add(Component.translatable("gui.grimstorage.ghost.recipe").withStyle(ChatFormatting.DARK_GRAY));
            }
            g.renderComponentTooltip(font, lines, mouseX, mouseY);
        } else if (jobTip != null) {
            g.renderComponentTooltip(font, jobTip, mouseX, mouseY);
        } else if (tab != null) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.translatable(tab.langKey()));
            lines.add(Component.translatable("gui.grimstorage.tab.count", list.categoryCounts[tab.ordinal()]).withStyle(ChatFormatting.GRAY));
            g.renderComponentTooltip(font, lines, mouseX, mouseY);
        } else if (hovered != null && menu.getCarried().isEmpty()) {
            List<Component> lines = new ArrayList<>(Screen.getTooltipFromItem(minecraft, hovered.key().stack()));
            lines.add(Component.translatable("gui.grimstorage.terminal.stored", Fmt.big(hovered.count())).withStyle(ChatFormatting.GRAY));
            if (hovered.craftable()) {
                lines.add(Component.translatable(hovered.count() > 0 ? "gui.grimstorage.terminal.craft_more" : "gui.grimstorage.terminal.craft_click")
                        .withStyle(ChatFormatting.AQUA));
                if (craftTab() && !sections.can(hovered)) {
                    lines.add(Component.translatable("gui.grimstorage.sections.missing").withStyle(ChatFormatting.GOLD));
                }
            }
            if (hovered.count() > 0) {
                lines.add(Component.translatable(hovered.craftable() ? "gui.grimstorage.uses.open" : "gui.grimstorage.uses.open_ctrl")
                        .withStyle(ChatFormatting.AQUA));
            }
            boolean pinned = ClientConfig.pinned().contains(BuiltInRegistries.ITEM.getKey(hovered.key().item()).toString());
            lines.add(Component.translatable(pinned ? "gui.grimstorage.terminal.pinned" : "gui.grimstorage.terminal.pin_hint")
                    .withStyle(pinned ? ChatFormatting.DARK_AQUA : ChatFormatting.DARK_GRAY));
            g.renderComponentTooltip(font, lines, mouseX, mouseY);
        }
    }

    /** Energy and Source are one big pool each, so they get a gauge instead of a grid. */
    private void drawPool(GuiGraphics g, Theme t, BulkKind kind) {
        int x = leftPos + GX - 1, y = topPos + GY - 1, w = COLS * 18, h = rows * 18;
        boolean xp = kind == BulkKind.EXPERIENCE;
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        g.fill(x, y, x + w, y + h, 0xFF000000 | (t.panelBottom() & 0xFFFFFF));
        g.fill(x, y, x + w, y + h, t.slot());
        long used = menu.clientBulkStats[kind.ordinal() * 2];
        long cap = menu.clientBulkStats[kind.ordinal() * 2 + 1];
        float f = cap <= 0 ? 0 : (float) used / cap;
        // XP needs room for its click hints, so it skips the name (the tab says it) and sits higher.
        int iconY = xp ? 8 : 14, barY = xp ? 46 : 66, amountY = xp ? 62 : 82, pctY = xp ? 73 : 93;
        g.pose().pushPose();
        g.pose().translate(x + w / 2f - 16, y + iconY, 0);
        g.pose().scale(2f, 2f, 1f);
        g.renderItem(BulkRender.icon(kind), 0, 0);
        g.pose().popPose();
        if (!xp) {
            Component name = modeName(kind);
            g.drawString(font, name, x + (w - font.width(name)) / 2, y + 52, t.text(), false);
        }
        int color = kind == BulkKind.ENERGY ? 0xFFFF5A4A : xp ? 0xFF7FE03A : t.purple();
        Ui.bar(g, t, x + 12, y + barY, w - 24, 10, f, color);
        String amount = Fmt.endless(kind, used) ? Fmt.amount(kind, used) : Fmt.amount(kind, used) + " / " + Fmt.amount(kind, cap);
        g.drawString(font, amount, x + (w - font.width(amount)) / 2, y + amountY, t.textDim(), false);
        String pct = cap <= 0 ? Component.translatable("gui.grimstorage.bulk.no_cells").getString() : Math.round(f * 100) + "%";
        if (xp && cap > 0) {
            int lv = 0;
            while (lv < 21863 && com.xtri6.grimstorage.storage.Experience.pointsForLevel(lv + 1) <= used) {
                lv++;
            }
            pct += "  \u00b7  " + Component.translatable("gui.grimstorage.xp.levels", lv).getString();
        }
        g.drawString(font, pct, x + (w - font.width(pct)) / 2, y + pctY, cap <= 0 ? t.warn() : xp ? color : t.accent(), false);
        if (xp && cap > 0) {
            for (int i = 0; i < 2; i++) {
                Component hint = Component.translatable("gui.grimstorage.xp.hint" + (i + 1));
                g.pose().pushPose();
                g.pose().translate(x + w / 2f - font.width(hint) * 0.375f, y + 88 + i * 8, 0);
                g.pose().scale(0.75f, 0.75f, 1f);
                g.drawString(font, hint, 0, 0, t.textFaint(), false);
                g.pose().popPose();
            }
        }
        g.pose().popPose();
    }

    // ------------------------------------------------------------------ input

    /** One of the windows over the terminal is open. */
    private boolean popupOpen() {
        return craft.isOpen() || uses.isOpen();
    }

    private void openUses(TerminalMenu.Entry e) {
        search.setFocused(false);
        uses.open(e);
    }

    private void openCraft(TerminalMenu.Entry e) {
        search.setFocused(false);
        craft.open(e, 1);
    }

    private void send(@Nullable TerminalMenu.Entry e, int action) {
        int id = e == null ? -1 : menu.clientSync.id(e.key());
        PacketDistributor.sendToServer(new Payloads.TerminalClick(menu.containerId, id, e == null || id >= 0 ? ItemStack.EMPTY : e.key().stack(), action));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (settingsOpen) {
            if (!settings.mouseClicked(mx, my, button)) {
                settingsOpen = false;
            }
            return true;
        }
        if (craft.isOpen()) {
            craft.mouseClicked(mx, my, button);
            return true;
        }
        if (uses.isOpen()) {
            uses.mouseClicked(mx, my, button);
            return true;
        }
        TerminalMenu.Entry ghost = ghosts.at(mx, my);
        if (ghost != null && ghost.craftable() && menu.getCarried().isEmpty()) {
            search.setFocused(false);
            craft.open(ghost, ghosts.needed(ghost));
            return true;
        }
        ghosts.clicked(mx, my);
        int top = topAt(mx, my);
        if (top >= 0) {
            if (top == jobsTab()) {
                if (!jobs) {
                    jobs = true;
                    lastJobs = true;
                    scroll = 0;
                    minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 0.6f));
                }
                return true;
            }
            boolean nextAll = top == 0;
            BulkKind next = nextAll ? null : modes().get(top - 1);
            if (jobs || next != mode || nextAll != all) {
                jobs = false;
                lastJobs = false;
                mode = next;
                lastMode = next;
                all = nextAll;
                lastAll = nextAll;
                scroll = 0;
                refresh();
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 0.6f));
            }
            return true;
        }
        if (jobs) {
            if (inGrid(mx, my)) {
                search.setFocused(false);
                TerminalJobs.JobControl control = jobList.controlUnder(mx, my, scroll);
                if (control != null) {
                    StorageNetwork.JobAction a = control.action();
                    if (a == StorageNetwork.JobAction.UP && hasShiftDown()) {
                        a = StorageNetwork.JobAction.TOP;
                    }
                    PacketDistributor.sendToServer(new Payloads.JobCommand(menu.containerId, control.job().info().id(), a.ordinal()));
                    minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f,
                            a == StorageNetwork.JobAction.CANCEL ? 0.5f : 0.8f));
                }
                return true;
            }
            if (onBar(mx, my)) {
                draggingBar = true;
                dragBar(my);
                return true;
            }
            if (button == 1 && search.isMouseOver(mx, my)) {
                search.setValue("");
                return true;
            }
            return super.mouseClicked(mx, my, button);
        }
        if (mode != null && inGrid(mx, my)) {
            search.setFocused(false);
            if (mode == BulkKind.EXPERIENCE && menu.getCarried().isEmpty()) {
                int action = button == 1 ? 2 : hasShiftDown() ? 1 : 0;
                PacketDistributor.sendToServer(new Payloads.TerminalXp(menu.containerId, action));
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 0.4f));
            } else if (mode.typed() && !menu.getCarried().isEmpty()) {
                TerminalMenu.BulkEntry e = bulkAt(mx, my);
                PacketDistributor.sendToServer(new Payloads.TerminalBulkClick(menu.containerId, mode.ordinal(),
                        java.util.Optional.ofNullable(e == null ? null : e.key())));
            }
            return true;
        }
        if (all && inGrid(mx, my)) {
            // Everything tab: resources act like they do in their own tab, items fall through to the item clicks below.
            TerminalMenu.BulkEntry b = bulkAt(mx, my);
            if (b != null) {
                search.setFocused(false);
                BulkKind k = b.key().kind();
                if (k == BulkKind.EXPERIENCE && menu.getCarried().isEmpty()) {
                    int action = button == 1 ? 2 : hasShiftDown() ? 1 : 0;
                    PacketDistributor.sendToServer(new Payloads.TerminalXp(menu.containerId, action));
                    minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 0.4f));
                } else if (k.typed() && !menu.getCarried().isEmpty()) {
                    PacketDistributor.sendToServer(new Payloads.TerminalBulkClick(menu.containerId, k.ordinal(), java.util.Optional.of(b.key())));
                }
                return true;
            }
        }
        ItemCategories.Category tab = tabAt(mx, my);
        if (tab == ItemCategories.Category.CRAFTABLE && tab == category) {
            toggleMachines();
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 0.6f));
            return true;
        }
        if (tab != null) {
            if (tab != category) {
                machines.open = false;
                category = tab;
                lastCategory = tab;
                scroll = 0;
                refresh();
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 0.6f));
            }
            return true;
        }
        if (onBar(mx, my)) {
            draggingBar = true;
            dragBar(my);
            return true;
        }
        if (button == 1 && machineButton.visible && machineButton.isMouseOver(mx, my)) {
            // right-click: back to every machine
            machines.pick(null);
            machines.open = false;
            scroll = 0;
            refresh();
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 0.6f));
            return true;
        }
        if (machinesOpen() && inGrid(mx, my) && menu.getCarried().isEmpty()) {
            search.setFocused(false);
            if (machines.click(mx, my, scroll)) {
                // a search for a machine's name would hide what it makes
                search.setValue("");
                scroll = 0;
                refresh();
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 0.6f));
            }
            return true;
        }
        if (craftTab() && inGrid(mx, my) && menu.getCarried().isEmpty() && sections.click(scroll + (int) ((my - topPos - GY + 1) / 18))) {
            search.setFocused(false);
            scroll = Math.max(0, Math.min(scroll, maxScroll()));
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 0.6f));
            return true;
        }
        if (inGrid(mx, my)) {
            search.setFocused(false);
            TerminalMenu.Entry e = entryAt(mx, my);
            ItemStack carried = menu.getCarried();
            if (!carried.isEmpty()) {
                send(null, button == 1 ? TerminalMenu.INSERT_ONE : TerminalMenu.INSERT_ALL);
            } else if (e != null && hasAltDown()) {
                // pin it to the top, or unpin it
                java.util.List<String> pins = ClientConfig.pinned();
                String id = BuiltInRegistries.ITEM.getKey(e.key().item()).toString();
                if (!pins.remove(id)) {
                    pins.add(id);
                }
                ClientConfig.setPinned(pins);
                refresh();
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 1.2f));
            } else if (e != null && (e.count() > 0 || e.craftable())) {
                boolean wantsCraft = e.craftable() && (e.count() == 0 || hasControlDown() && button != 2);
                if (wantsCraft) {
                    openCraft(e);
                } else if (button == 2 || hasControlDown()) {
                    openUses(e);
                } else if (hasShiftDown()) {
                    send(e, TerminalMenu.EXTRACT_TO_INVENTORY);
                } else if (button == 1) {
                    send(e, TerminalMenu.EXTRACT_HALF);
                } else if (button == 0) {
                    send(e, TerminalMenu.EXTRACT_STACK);
                }
            }
            return true;
        }
        if (button == 1 && search.isMouseOver(mx, my)) {
            search.setValue("");
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void dragBar(double my) {
        int max = maxScroll();
        if (max > 0) {
            double f = (my - (topPos + GY - 1) - 7) / (rows * 18 - 15.0);
            scroll = (int) Math.round(Math.max(0, Math.min(1, f)) * max);
        }
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingBar) {
            dragBar(my);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        draggingBar = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (craft.isOpen()) {
            craft.mouseScrolled(sy);
            return true;
        }
        if (uses.isOpen()) {
            uses.mouseScrolled(sy);
            return true;
        }
        if (settingsOpen) {
            return true;
        }
        if (inGrid(mx, my) || onBar(mx, my)) {
            scroll = Math.max(0, Math.min(maxScroll(), scroll - (int) Math.signum(sy)));
            return true;
        }
        if (machineButton.visible && machineButton.isMouseOver(mx, my) && sy != 0) {
            machines.cycle(-(int) Math.signum(sy));
            machines.open = false;
            scroll = 0;
            refresh();
            return true;
        }
        if (tabAt(mx, my) != null) {
            int n = ItemCategories.Category.values().length;
            category = ItemCategories.Category.values()[Math.floorMod(category.ordinal() - (int) Math.signum(sy), n)];
            lastCategory = category;
            scroll = 0;
            refresh();
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (settingsOpen) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                settingsOpen = false;
            }
            return true;
        }
        if (craft.isOpen()) {
            craft.keyPressed(key, scan, mods);
            return true;
        }
        if (uses.isOpen()) {
            uses.keyPressed(key, scan, mods);
            return true;
        }
        if (search.isFocused() && key != GLFW.GLFW_KEY_ESCAPE) {
            search.keyPressed(key, scan, mods);
            return true;
        }
        // R over an item: open its recipes in the installed viewer (JEI, EMI or REI)
        if (key == GLFW.GLFW_KEY_R && hoverEntry != null && ViewerShow.available()) {
            ViewerShow.show(hoverEntry.key().stack());
            return true;
        }
        // U over an item: what the network can make out of it
        if (key == GLFW.GLFW_KEY_U && hoverEntry != null && hoverEntry.count() > 0 && menu.getCarried().isEmpty()) {
            openUses(hoverEntry);
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean charTyped(char c, int mods) {
        if (craft.isOpen()) {
            return craft.charTyped(c, mods);
        }
        if (uses.isOpen()) {
            return uses.charTyped(c, mods);
        }
        return super.charTyped(c, mods);
    }
}
