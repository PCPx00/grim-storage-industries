package com.xtri6.grimstorage.compat.emi;

import java.util.ArrayList;
import java.util.List;

import com.xtri6.grimstorage.Registration;
import com.xtri6.grimstorage.client.GrimScreen;
import com.xtri6.grimstorage.client.RecipeViewerSearch;
import com.xtri6.grimstorage.compat.ViewerActions;

import dev.emi.emi.api.EmiApi;
import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;
import dev.emi.emi.api.recipe.BasicEmiRecipe;
import dev.emi.emi.api.recipe.EmiPlayerInventory;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.recipe.VanillaEmiRecipeCategories;
import dev.emi.emi.api.recipe.handler.EmiCraftContext;
import dev.emi.emi.api.recipe.handler.EmiRecipeHandler;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.WidgetHolder;
import com.xtri6.grimstorage.recipe.InfusingRecipe;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/** EMI: the + button writes cards and fills the terminal grid, items drag onto filter slots, and search syncs. */
@EmiEntrypoint
public final class GrimEmiPlugin implements EmiPlugin {
    /** Soul Infuser recipes get their own native EMI page (EMI's JEI bridge drew the JEI page badly). */
    public static final EmiRecipeCategory INFUSING = new EmiRecipeCategory(
            ResourceLocation.fromNamespaceAndPath(com.xtri6.grimstorage.GrimStorage.MODID, "infusing"),
            EmiStack.of(Registration.SOUL_INFUSER.get()));

    @Override
    public void register(EmiRegistry reg) {
        reg.addCategory(INFUSING);
        reg.addWorkstation(INFUSING, EmiStack.of(Registration.SOUL_INFUSER.get()));
        for (RecipeHolder<InfusingRecipe> holder : reg.getRecipeManager().getAllRecipesFor(Registration.INFUSING_TYPE.get())) {
            reg.addRecipe(new Infusing(holder));
        }
        // Chemical and Source cells do nothing without Mekanism / Ars Nouveau
        for (com.xtri6.grimstorage.storage.BulkKind kind : com.xtri6.grimstorage.storage.BulkKind.values()) {
            if (!kind.available()) {
                Registration.BULK_CELLS.get(kind).values().forEach(c -> reg.removeEmiStacks(EmiStack.of(c.get())));
            }
        }
        com.xtri6.grimstorage.client.ViewerShow.connect(stack -> EmiApi.displayRecipes(EmiStack.of(stack)));
        reg.addRecipeHandler(Registration.RECIPE_CARD_MENU.get(), new Handler<>(true, (screen, r) -> ViewerActions.recipeCard(screen, r.getId())));
        reg.addRecipeHandler(Registration.TERMINAL_MENU.get(), new Handler<>(true, (screen, r) -> ViewerActions.terminalGrid(screen, r.getId())));
        reg.addRecipeHandler(Registration.PROCESSING_CARD_MENU.get(), new Handler<>(false, (screen, r) -> {
            List<List<ItemStack>> in = new ArrayList<>();
            for (EmiIngredient ing : r.getInputs()) {
                List<ItemStack> options = new ArrayList<>();
                for (EmiStack s : ing.getEmiStacks()) {
                    ItemStack st = s.getItemStack();
                    if (!st.isEmpty()) {
                        options.add(st.copyWithCount((int) Math.max(1, Math.min(64, ing.getAmount()))));
                    }
                }
                if (!options.isEmpty()) {
                    in.add(options);
                }
            }
            List<ItemStack> out = new ArrayList<>();
            for (EmiStack s : r.getOutputs()) {
                ItemStack st = s.getItemStack();
                if (!st.isEmpty()) {
                    out.add(st.copyWithCount((int) Math.max(1, Math.min(64, s.getAmount()))));
                }
            }
            return ViewerActions.processingCard(screen, in, out);
        }));
        reg.addDragDropHandler(GrimScreen.class, (screen, ingredient, x, y) -> {
            List<EmiStack> stacks = ingredient.getEmiStacks();
            return !stacks.isEmpty() && ViewerActions.dropOnGhost((AbstractContainerScreen<?>) screen, stacks.get(0).getItemStack(), x, y);
        });
        RecipeViewerSearch.connect(EmiApi::getSearchText, EmiApi::setSearchText);
        com.xtri6.grimstorage.GrimStorage.LOGGER.info("EMI found: recipe buttons, drag and drop and search sync enabled");
    }

    /** One Soul Infuser recipe: up to three inputs in any order, an arrow that fills over the recipe's time, the result. */
    private static final class Infusing extends BasicEmiRecipe {
        private final int time;

        Infusing(RecipeHolder<InfusingRecipe> holder) {
            super(INFUSING, holder.id(), 118, 46);
            InfusingRecipe r = holder.value();
            for (Ingredient ing : r.ingredients()) {
                inputs.add(EmiIngredient.of(ing));
            }
            outputs.add(EmiStack.of(r.result()));
            time = r.time();
        }

        @Override
        public void addWidgets(WidgetHolder w) {
            for (int i = 0; i < InfusingRecipe.SLOTS; i++) {
                w.addSlot(i < inputs.size() ? inputs.get(i) : EmiStack.EMPTY, i * 18, 4);
            }
            w.addFillingArrow(60, 5, time * 50);
            w.addSlot(outputs.get(0), 92, 0).large(true).recipeContext(this);
            w.addText(Component.translatable("jei.grimstorage.infusing.time", String.format("%.1f", time / 20.0)), 0, 26, 0xFF808080, false);
            w.addText(Component.translatable("jei.grimstorage.infusing.any_order").withStyle(ChatFormatting.ITALIC), 0, 37, 0xFF808080, false);
        }
    }

    private interface Action {
        boolean run(AbstractContainerScreen<?> screen, EmiRecipe recipe);
    }

    private record Handler<T extends AbstractContainerMenu>(boolean craftingOnly, Action action) implements EmiRecipeHandler<T> {
        @Override
        public EmiPlayerInventory getInventory(AbstractContainerScreen<T> screen) {
            return new EmiPlayerInventory(List.of());
        }

        @Override
        public boolean supportsRecipe(EmiRecipe recipe) {
            return !craftingOnly || recipe.getCategory() == VanillaEmiRecipeCategories.CRAFTING;
        }

        @Override
        public boolean canCraft(EmiRecipe recipe, EmiCraftContext<T> context) {
            return true;
        }

        @Override
        public boolean craft(EmiRecipe recipe, EmiCraftContext<T> context) {
            return action.run(context.getScreen(), recipe);
        }
    }
}
