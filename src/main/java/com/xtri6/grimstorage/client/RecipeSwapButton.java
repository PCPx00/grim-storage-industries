package com.xtri6.grimstorage.client;

import java.util.ArrayList;
import java.util.List;

import com.xtri6.grimstorage.client.ui.GrimButton;
import com.xtri6.grimstorage.menu.GridRecipes;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;

/** Shows next to a crafting result when the same items can make something else too. Click to swap. */
final class RecipeSwapButton extends GrimButton {
    /** Most results the tooltip names. */
    private static final int MAX_LINES = 10;

    private final AbstractContainerMenu menu;
    private final int gridStart;
    private final int resultSlot;
    private List<ItemStack> seenGrid = List.of();
    private ItemStack seenResult = ItemStack.EMPTY;
    private List<GridRecipes.Match> all = List.of();

    RecipeSwapButton(int x, int y, int w, int h, AbstractContainerMenu menu, int gridStart, int resultSlot) {
        super(x, y, w, h, Component.literal("\u21c4"), b -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.gameMode != null) {
                mc.gameMode.handleInventoryButtonClick(menu.containerId, Screen.hasShiftDown() ? GridRecipes.BACK : GridRecipes.NEXT);
            }
        }, true);
        this.menu = menu;
        this.gridStart = gridStart;
        this.resultSlot = resultSlot;
        visible = false;
    }

    /** Every client tick: looks again when the grid or the result changed. */
    void update() {
        Minecraft mc = Minecraft.getInstance();
        List<ItemStack> grid = new ArrayList<>(9);
        for (int i = 0; i < 9; i++) {
            grid.add(menu.getSlot(gridStart + i).getItem());
        }
        ItemStack result = menu.getSlot(resultSlot).getItem();
        boolean sameGrid = seenGrid.size() == 9;
        for (int i = 0; i < 9 && sameGrid; i++) {
            sameGrid = ItemStack.isSameItemSameComponents(seenGrid.get(i), grid.get(i));
        }
        if (mc.level == null || sameGrid && ItemStack.matches(seenResult, result)) {
            return;
        }
        if (!sameGrid) {
            seenGrid = grid.stream().map(ItemStack::copy).toList();
            try {
                all = GridRecipes.all(mc.level, CraftingInput.of(3, 3, seenGrid));
            } catch (RuntimeException | LinkageError e) {
                // a mod's recipe that only works on the server: no button, the grid itself still works
                all = List.of();
            }
        }
        seenResult = result.copy();
        visible = all.size() > 1 && !result.isEmpty();
        if (!visible) {
            return;
        }
        int now = GridRecipes.indexOf(all, result);
        MutableComponent tip = Component.translatable("gui.grimstorage.swap_recipe", now + 1, all.size());
        for (int i = 0; i < Math.min(MAX_LINES, all.size()); i++) {
            ItemStack made = all.get(i).result();
            tip.append("\n").append(Component.literal((i == now ? "\u25b6 " : "   ") + made.getCount() + "x ").append(made.getHoverName())
                    .withStyle(i == now ? ChatFormatting.AQUA : ChatFormatting.GRAY));
        }
        tip.append("\n").append(Component.translatable("gui.grimstorage.swap_recipe.hint").withStyle(ChatFormatting.DARK_GRAY));
        setTooltip(Tooltip.create(tip));
    }
}
