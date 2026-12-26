package com.xtri6.grimstorage.compat.rei;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.xtri6.grimstorage.GrimStorage;
import com.xtri6.grimstorage.Registration;
import com.xtri6.grimstorage.client.GrimScreen;
import com.xtri6.grimstorage.client.RecipeViewerSearch;
import com.xtri6.grimstorage.compat.ViewerActions;
import com.xtri6.grimstorage.menu.CardMenus;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.recipe.InfusingRecipe;
import com.xtri6.grimstorage.storage.BulkKind;

import me.shedaniel.math.Point;
import me.shedaniel.math.Rectangle;
import me.shedaniel.rei.api.client.REIRuntime;
import me.shedaniel.rei.api.client.entry.filtering.base.BasicFilteringRule;
import me.shedaniel.rei.api.client.gui.Renderer;
import me.shedaniel.rei.api.client.gui.widgets.Widget;
import me.shedaniel.rei.api.client.gui.widgets.Widgets;
import me.shedaniel.rei.api.client.registry.category.CategoryRegistry;
import me.shedaniel.rei.api.client.registry.display.DisplayCategory;
import me.shedaniel.rei.api.client.registry.display.DisplayRegistry;
import me.shedaniel.rei.api.common.category.CategoryIdentifier;
import me.shedaniel.rei.api.common.display.basic.BasicDisplay;
import me.shedaniel.rei.api.common.util.EntryIngredients;
import me.shedaniel.rei.api.common.util.EntryStacks;
import me.shedaniel.rei.api.client.gui.drag.DraggableStack;
import me.shedaniel.rei.api.client.gui.drag.DraggableStackVisitor;
import me.shedaniel.rei.api.client.gui.drag.DraggedAcceptorResult;
import me.shedaniel.rei.api.client.gui.drag.DraggingContext;
import me.shedaniel.rei.api.client.plugins.REIClientPlugin;
import me.shedaniel.rei.api.client.registry.screen.ScreenRegistry;
import me.shedaniel.rei.api.client.registry.transfer.TransferHandler;
import me.shedaniel.rei.api.client.registry.transfer.TransferHandlerRegistry;
import me.shedaniel.rei.api.common.display.Display;
import me.shedaniel.rei.api.common.entry.EntryIngredient;
import me.shedaniel.rei.api.common.entry.EntryStack;
import me.shedaniel.rei.forge.REIPluginClient;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

/** REI: the + button writes cards and fills the terminal grid, items drag onto filter slots, and search syncs. */
@REIPluginClient
public final class GrimReiPlugin implements REIClientPlugin {
    private static final String CRAFTING = "minecraft:plugins/crafting";
    private static final CategoryIdentifier<Infusing> INFUSING = CategoryIdentifier.of(GrimStorage.MODID, "infusing");

    /** One Soul Infuser recipe. */
    private static final class Infusing extends BasicDisplay {
        private final int time;

        Infusing(RecipeHolder<InfusingRecipe> holder) {
            super(EntryIngredients.ofIngredients(holder.value().ingredients()), List.of(EntryIngredients.of(holder.value().result())),
                    Optional.of(holder.id()));
            time = holder.value().time();
        }

        @Override
        public CategoryIdentifier<?> getCategoryIdentifier() {
            return INFUSING;
        }
    }

    /** The Soul Infuser's page: up to three inputs in any order, an arrow that fills over the recipe's time, the result. */
    private static final class InfusingCategory implements DisplayCategory<Infusing> {
        @Override
        public CategoryIdentifier<? extends Infusing> getCategoryIdentifier() {
            return INFUSING;
        }

        @Override
        public Component getTitle() {
            return Component.translatable("block.grimstorage.soul_infuser");
        }

        @Override
        public Renderer getIcon() {
            return EntryStacks.of(Registration.SOUL_INFUSER.get());
        }

        @Override
        public int getDisplayHeight() {
            return 60;
        }

        @Override
        public List<Widget> setupDisplay(Infusing d, Rectangle bounds) {
            int x = bounds.getCenterX() - 61, y = bounds.y + 9;
            List<Widget> out = new ArrayList<>();
            out.add(Widgets.createRecipeBase(bounds));
            for (int i = 0; i < InfusingRecipe.SLOTS; i++) {
                var slot = Widgets.createSlot(new Point(x + 1 + i * 18, y + 1)).markInput();
                if (i < d.getInputEntries().size()) {
                    slot.entries(d.getInputEntries().get(i));
                }
                out.add(slot);
            }
            out.add(Widgets.createArrow(new Point(x + 62, y)).animationDurationTicks(d.time));
            out.add(Widgets.createResultSlotBackground(new Point(x + 101, y + 1)));
            out.add(Widgets.createSlot(new Point(x + 101, y + 1)).entries(d.getOutputEntries().get(0)).disableBackground().markOutput());
            out.add(Widgets.createLabel(new Point(x, y + 23), Component.translatable("jei.grimstorage.infusing.time",
                    String.format("%.1f", d.time / 20.0))).leftAligned().noShadow().color(0xFF404040, 0xFFBBBBBB));
            out.add(Widgets.createLabel(new Point(x, y + 34), Component.translatable("jei.grimstorage.infusing.any_order"))
                    .leftAligned().noShadow().color(0xFF404040, 0xFFBBBBBB));
            return out;
        }
    }

    @Override
    public void registerCategories(CategoryRegistry reg) {
        reg.add(new InfusingCategory());
        reg.addWorkstations(INFUSING, EntryStacks.of(Registration.SOUL_INFUSER.get()));
    }

    @Override
    public void registerDisplays(DisplayRegistry reg) {
        for (RecipeHolder<InfusingRecipe> holder : reg.getRecipeManager().getAllRecipesFor(Registration.INFUSING_TYPE.get())) {
            reg.add(new Infusing(holder));
        }
    }

    /** Chemical and Source cells do nothing without Mekanism / Ars Nouveau, so keep them out of the list. */
    @Override
    public void registerBasicEntryFiltering(BasicFilteringRule<?> rule) {
        rule.hide(() -> {
            List<EntryStack<?>> hide = new ArrayList<>();
            for (BulkKind kind : BulkKind.values()) {
                if (!kind.available()) {
                    Registration.BULK_CELLS.get(kind).values().forEach(c -> hide.add(EntryStacks.of(c.get())));
                }
            }
            return hide;
        });
    }

    @Override
    public void registerTransferHandlers(TransferHandlerRegistry reg) {
        reg.register(context -> {
            AbstractContainerScreen<?> screen = context.getContainerScreen();
            Display d = context.getDisplay();
            boolean crafting = CRAFTING.equals(d.getCategoryIdentifier().toString());
            boolean recipeCard = screen.getMenu() instanceof CardMenus.Recipe && crafting;
            boolean terminal = screen.getMenu() instanceof TerminalMenu && crafting;
            boolean processing = screen.getMenu() instanceof CardMenus.Processing;
            if (!recipeCard && !terminal && !processing) {
                return TransferHandler.Result.createNotApplicable();
            }
            if (!context.isActuallyCrafting()) {
                return TransferHandler.Result.createSuccessful();
            }
            boolean done;
            if (processing) {
                List<List<ItemStack>> in = new ArrayList<>();
                for (EntryIngredient ing : d.getInputEntries()) {
                    List<ItemStack> options = items(ing);
                    if (!options.isEmpty()) {
                        in.add(options);
                    }
                }
                List<ItemStack> out = new ArrayList<>();
                for (EntryIngredient ing : d.getOutputEntries()) {
                    List<ItemStack> options = items(ing);
                    if (!options.isEmpty()) {
                        out.add(options.get(0));
                    }
                }
                done = ViewerActions.processingCard(screen, in, out);
            } else {
                var id = d.getDisplayLocation().orElse(null);
                done = recipeCard ? ViewerActions.recipeCard(screen, id) : ViewerActions.terminalGrid(screen, id);
            }
            return done ? TransferHandler.Result.createSuccessful().blocksFurtherHandling() : TransferHandler.Result.createNotApplicable();
        });
    }

    private static List<ItemStack> items(EntryIngredient ing) {
        List<ItemStack> out = new ArrayList<>();
        for (EntryStack<?> e : ing) {
            if (e.getValue() instanceof ItemStack s && !s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    @Override
    public void registerScreens(ScreenRegistry reg) {
        reg.registerDraggableStackVisitor(new DraggableStackVisitor<Screen>() {
            @Override
            public <R extends Screen> boolean isHandingScreen(R screen) {
                return screen instanceof GrimScreen<?>;
            }

            @Override
            public DraggedAcceptorResult acceptDraggedStack(DraggingContext<Screen> context, DraggableStack stack) {
                if (context.getScreen() instanceof AbstractContainerScreen<?> screen && stack.getStack().getValue() instanceof ItemStack item
                        && ViewerActions.dropOnGhost(screen, item, context.getCurrentPosition().x, context.getCurrentPosition().y)) {
                    return DraggedAcceptorResult.CONSUMED;
                }
                return DraggedAcceptorResult.PASS;
            }

            @Override
            public Stream<BoundsProvider> getDraggableAcceptingBounds(DraggingContext<Screen> context, DraggableStack stack) {
                return Stream.empty();
            }
        });
        com.xtri6.grimstorage.client.ViewerShow.connect(stack -> me.shedaniel.rei.api.client.view.ViewSearchBuilder.builder()
                .addRecipesFor(me.shedaniel.rei.api.common.util.EntryStacks.of(stack)).open());
        RecipeViewerSearch.connect(() -> {
            var field = REIRuntime.getInstance().getSearchTextField();
            return field == null ? null : field.getText();
        }, text -> {
            var field = REIRuntime.getInstance().getSearchTextField();
            if (field != null) {
                field.setText(text);
            }
        });
    }
}
