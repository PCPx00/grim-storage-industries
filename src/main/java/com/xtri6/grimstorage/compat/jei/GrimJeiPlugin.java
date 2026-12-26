package com.xtri6.grimstorage.compat.jei;

import java.util.ArrayList;
import java.util.List;

import com.xtri6.grimstorage.GrimStorage;
import com.xtri6.grimstorage.Registration;
import com.xtri6.grimstorage.client.SimpleScreens;
import com.xtri6.grimstorage.item.BulkCellItem;
import com.xtri6.grimstorage.recipe.InfusingRecipe;
import com.xtri6.grimstorage.storage.BulkKind;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.drawable.IDrawableAnimated;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;

/**
 * JEI support: Soul Infuser recipes get their own page, cells for mods that are not installed are hidden, and
 * recipes can be written on cards or put in the terminal's grid with JEI's + button (see {@link JeiTransfers}).
 */
@JeiPlugin
public final class GrimJeiPlugin implements IModPlugin {
    public static final RecipeType<RecipeHolder<InfusingRecipe>> INFUSING =
            RecipeType.createRecipeHolderType(ResourceLocation.fromNamespaceAndPath(GrimStorage.MODID, "infusing"));

    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath(GrimStorage.MODID, "jei");
    }

    /** EMI and REI have their own infusing page, so JEI doesn't add a second one through EMI's or REI's JEI bridge. */
    private static final boolean OWN_PAGE = net.neoforged.fml.ModList.get().isLoaded("emi")
            || net.neoforged.fml.ModList.get().isLoaded("rei_plugin_compatibilities");

    @Override
    public void registerCategories(IRecipeCategoryRegistration reg) {
        if (OWN_PAGE) {
            return;
        }
        reg.addRecipeCategories(new InfusingCategory(reg.getJeiHelpers().getGuiHelper()));
    }

    @Override
    public void registerRecipes(IRecipeRegistration reg) {
        if (OWN_PAGE || Minecraft.getInstance().level == null) {
            return;
        }
        RecipeManager rm = Minecraft.getInstance().level.getRecipeManager();
        reg.addRecipes(INFUSING, new ArrayList<>(rm.getAllRecipesFor(Registration.INFUSING_TYPE.get())));
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration reg) {
        if (!OWN_PAGE) {
            reg.addRecipeCatalyst(Registration.SOUL_INFUSER.get(), INFUSING);
        }
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration reg) {
        if (!OWN_PAGE) {
            reg.addRecipeClickArea(SimpleScreens.Infuser.class, 70, 34, 26, 18, INFUSING);
        }
        // drag items from JEI onto any filter or card slot
        reg.addGhostIngredientHandler(com.xtri6.grimstorage.client.GrimScreen.class, new JeiTransfers.Ghosts());
    }

    @Override
    public void registerRecipeTransferHandlers(mezz.jei.api.registration.IRecipeTransferRegistration reg) {
        // the + button on a recipe: write it on the card in your hand, or fill the terminal's crafting grid
        reg.addRecipeTransferHandler(new JeiTransfers.RecipeCard(), mezz.jei.api.constants.RecipeTypes.CRAFTING);
        reg.addRecipeTransferHandler(new JeiTransfers.Terminal(), mezz.jei.api.constants.RecipeTypes.CRAFTING);
        reg.addUniversalRecipeTransferHandler(new JeiTransfers.ProcessingCard(reg.getTransferHelper()));
    }

    /** The live JEI runtime (used by the dev screenshot check to open the infusing page). */
    public static IJeiRuntime runtime;

    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        GrimJeiPlugin.runtime = runtime;
        com.xtri6.grimstorage.client.RecipeViewerSearch.connect(() -> runtime.getIngredientFilter().getFilterText(),
                text -> runtime.getIngredientFilter().setFilterText(text));
        com.xtri6.grimstorage.client.ViewerShow.connect(stack -> runtime.getRecipesGui().show(runtime.getJeiHelpers().getFocusFactory()
                .createFocus(RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, stack)));
        // Chemical and Source cells do nothing without Mekanism / Ars Nouveau, so keep them out of the list too.
        List<ItemStack> hide = new ArrayList<>();
        for (BulkKind kind : BulkKind.values()) {
            if (!kind.available()) {
                Registration.BULK_CELLS.get(kind).values().forEach(c -> hide.add(new ItemStack(c.get())));
            }
        }
        if (!hide.isEmpty()) {
            runtime.getIngredientManager().removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, hide);
        }
    }

    private static final class InfusingCategory implements IRecipeCategory<RecipeHolder<InfusingRecipe>> {
        private final IDrawable icon;
        private final IDrawableAnimated arrow;

        InfusingCategory(IGuiHelper gui) {
            this.icon = gui.createDrawableItemLike(Registration.SOUL_INFUSER.get());
            this.arrow = gui.createAnimatedRecipeArrow(100);
        }

        @Override
        public RecipeType<RecipeHolder<InfusingRecipe>> getRecipeType() {
            return INFUSING;
        }

        @Override
        public Component getTitle() {
            return Component.translatable("block.grimstorage.soul_infuser");
        }

        @Override
        public IDrawable getIcon() {
            return icon;
        }

        @Override
        public int getWidth() {
            return 104;
        }

        @Override
        public int getHeight() {
            return 48;
        }

        @Override
        public void setRecipe(IRecipeLayoutBuilder builder, RecipeHolder<InfusingRecipe> holder, IFocusGroup focuses) {
            InfusingRecipe r = holder.value();
            for (int i = 0; i < InfusingRecipe.SLOTS; i++) {
                var slot = builder.addSlot(RecipeIngredientRole.INPUT, 1 + i * 18, 1).setStandardSlotBackground();
                if (i < r.ingredients().size()) {
                    slot.addIngredients(r.ingredients().get(i));
                }
            }
            builder.addSlot(RecipeIngredientRole.OUTPUT, 86, 2).setOutputSlotBackground().addItemStack(r.result());
        }

        @Override
        public void draw(RecipeHolder<InfusingRecipe> holder, IRecipeSlotsView slots, GuiGraphics g, double mouseX, double mouseY) {
            arrow.draw(g, 57, 2);
            String time = Component.translatable("jei.grimstorage.infusing.time", String.format("%.1f", holder.value().time() / 20.0)).getString();
            g.drawString(Minecraft.getInstance().font, time, 1, 28, 0xFF808080, false);
            g.drawString(Minecraft.getInstance().font, Component.translatable("jei.grimstorage.infusing.any_order")
                    .withStyle(ChatFormatting.ITALIC), 1, 39, 0xFF808080, false);
        }
    }
}
