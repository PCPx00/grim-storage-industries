package com.xtri6.grimstorage.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;

/**
 * What a crafting grid can make. In a modpack the same items can make different things in different mods; the game only
 * ever gives the first. Here the player can swap between them, and the pick is remembered.
 */
public final class GridRecipes {
    /** Menu buttons: the next thing the grid can make, and the one before. */
    public static final int NEXT = 100;
    public static final int BACK = 101;

    /** One thing the grid can make. */
    public record Match(RecipeHolder<CraftingRecipe> recipe, ItemStack result) {}

    /** Most picks remembered for one player. */
    private static final int MAX_PICKS = 128;
    /** Recipes each player picked, the latest last. */
    private static final Map<UUID, List<ResourceLocation>> PICKS = new ConcurrentHashMap<>();

    private GridRecipes() {}

    public static void forgetAll() {
        PICKS.clear();
    }

    /** Every recipe these items match, the game's own choice first. */
    private static List<Match> every(Level level, CraftingInput input) {
        Optional<RecipeHolder<CraftingRecipe>> usual = input.isEmpty() ? Optional.empty()
                : level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level);
        if (usual.isEmpty()) {
            return List.of();
        }
        List<RecipeHolder<CraftingRecipe>> holders = new ArrayList<>();
        holders.add(usual.get());
        for (RecipeHolder<CraftingRecipe> h : level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, input, level)) {
            if (!h.id().equals(usual.get().id())) {
                holders.add(h);
            }
        }
        List<Match> out = new ArrayList<>();
        for (RecipeHolder<CraftingRecipe> h : holders) {
            ItemStack made = h.value().assemble(input, level.registryAccess());
            if (!made.isEmpty() && made.isItemEnabled(level.enabledFeatures())) {
                out.add(new Match(h, made));
            }
        }
        return out;
    }

    /** The different things these items can make: two recipes for the same thing count once. */
    private static List<Match> different(List<Match> every) {
        List<Match> out = new ArrayList<>();
        for (Match m : every) {
            if (out.stream().noneMatch(o -> ItemStack.matches(o.result(), m.result()))) {
                out.add(m);
            }
        }
        return out;
    }

    public static List<Match> all(Level level, CraftingInput input) {
        return different(every(level, input));
    }

    /** What the grid makes for this player: what they last picked for these items, or else the game's own choice. */
    @Nullable
    public static Match pick(Player player, CraftingInput input) {
        List<Match> every = every(player.level(), input);
        List<ResourceLocation> picks = PICKS.getOrDefault(player.getUUID(), List.of());
        Match best = null;
        int latest = -1;
        for (Match m : every.size() > 1 ? every : List.<Match>of()) {
            int at = picks.indexOf(m.recipe().id());
            if (at > latest) {
                latest = at;
                best = m;
            }
        }
        return best != null ? best : every.isEmpty() ? null : every.get(0);
    }

    /** The recipe that makes {@code result} from these items, or the first if none does (a card from before a mod change). */
    @Nullable
    public static Match making(Level level, CraftingInput input, ItemStack result) {
        List<Match> every = every(level, input);
        for (Match m : every) {
            if (ItemStack.matches(m.result(), result)) {
                return m;
            }
        }
        for (Match m : every) {
            if (m.result().is(result.getItem())) {
                return m;
            }
        }
        return every.isEmpty() ? null : every.get(0);
    }

    /** Remembers a recipe as the one this player wants wherever its items also make something else. */
    public static void prefer(Player player, ResourceLocation recipe) {
        List<ResourceLocation> picks = new ArrayList<>(PICKS.getOrDefault(player.getUUID(), List.of()));
        picks.remove(recipe);
        picks.add(recipe);
        while (picks.size() > MAX_PICKS) {
            picks.remove(0);
        }
        PICKS.put(player.getUUID(), List.copyOf(picks));
    }

    /** Which of {@code all} is {@code result}; 0 if it isn't there. */
    public static int indexOf(List<Match> all, ItemStack result) {
        for (int i = 0; i < all.size(); i++) {
            if (ItemStack.matches(all.get(i).result(), result)) {
                return i;
            }
        }
        return 0;
    }

    /** Swaps to the next (or previous) thing the grid can make. False if there is only one. */
    public static boolean swap(Player player, CraftingInput input, ItemStack current, boolean back) {
        List<Match> all = all(player.level(), input);
        if (all.size() < 2) {
            return false;
        }
        prefer(player, all.get(Math.floorMod(indexOf(all, current) + (back ? -1 : 1), all.size())).recipe().id());
        return true;
    }
}
