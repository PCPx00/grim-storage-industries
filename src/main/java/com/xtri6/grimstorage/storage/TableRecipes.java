package com.xtri6.grimstorage.storage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import javax.annotation.Nullable;

import net.minecraft.core.NonNullList;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.Level;

/**
 * Every recipe a crafting table can make, which any network can craft without a Recipe Card. Worked out once per
 * recipe reload on each side: the server plans with it, the client lists it in the Craftable tab (so nothing about
 * it has to be sent). Reading a big pack's recipes takes a moment, so it is spread over ticks.
 */
public final class TableRecipes {
    /** One recipe. {@code needs}: the different ingredients, as numbers into {@link #choices}. */
    private static final class Table {
        final RecipeHolder<CraftingRecipe> recipe;
        final List<ItemStack> grid;
        final ItemStack result;
        final ItemKey out;
        final int[] needs;
        @Nullable
        Pattern pattern;

        Table(RecipeHolder<CraftingRecipe> recipe, List<ItemStack> grid, ItemStack result, ItemKey out, int[] needs) {
            this.recipe = recipe;
            this.grid = grid;
            this.result = result;
            this.out = out;
            this.needs = needs;
        }

        Pattern pattern() {
            if (pattern == null) {
                pattern = Pattern.table(recipe, grid, result);
            }
            return pattern;
        }
    }

    /** What can be made, some way or other, from the items a network has (however many it takes). */
    public static final class Reach {
        private final java.util.BitSet items;
        private final int[] left;

        private Reach(int[] needed, java.util.BitSet stored) {
            left = needed.clone();
            items = (java.util.BitSet) stored.clone();
        }

        public boolean has(Item item) {
            return items.get(number(item));
        }
    }

    private static final Map<RecipeManager, TableRecipes> LOADED = Collections.synchronizedMap(new WeakHashMap<>());

    /** Only needed while reading. */
    @Nullable
    private Level level;
    private List<RecipeHolder<CraftingRecipe>> todo;
    private int next;
    private final List<Table> tables = new ArrayList<>();
    private final Map<ItemKey, List<Integer>> byResult = new HashMap<>();
    /** The different ingredients of all recipes: the items each takes. */
    private final Map<List<Item>, Integer> choiceIds = new HashMap<>();
    private final List<List<Item>> choices = new ArrayList<>();
    private final Map<Item, List<Integer>> choicesWith = new HashMap<>();
    private final List<List<Integer>> usedBy = new ArrayList<>();

    /** The same once everything is read, by item number, for {@link #reach}: it runs often and a big pack has 30,000 recipes. */
    private int[][] choicesOf = {};
    private int[][] recipesOf = {};
    private int[] makes = {};
    private int[] needed = {};

    static int number(Item item) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getId(item);
    }

    /** The kinds of items in a list of keys, as item numbers. */
    static java.util.BitSet numbers(Collection<ItemKey> keys) {
        java.util.BitSet out = new java.util.BitSet();
        for (ItemKey k : keys) {
            out.set(number(k.item()));
        }
        return out;
    }

    private static int[] ints(List<Integer> list) {
        return list.stream().mapToInt(Integer::intValue).toArray();
    }

    private TableRecipes(Level level) {
        this.level = level;
        this.todo = level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING);
    }

    /** The recipes of this side's level, maybe still being read (see {@link #read}). */
    public static TableRecipes of(Level level) {
        return LOADED.computeIfAbsent(level.getRecipeManager(), m -> new TableRecipes(level));
    }

    /** Recipes or tags were reloaded. */
    public static void forget() {
        LOADED.clear();
    }

    public boolean ready() {
        return todo.isEmpty();
    }

    /** Reads more recipes, for at most this long. Returns true once all are read. */
    public boolean read(long nanos) {
        long start = System.nanoTime();
        while (next < todo.size()) {
            RecipeHolder<CraftingRecipe> holder = todo.get(next++);
            try {
                add(holder);
            } catch (RuntimeException | LinkageError e) {
                // a mod's recipe that only works in its own table: a Recipe Card may still take it
                com.xtri6.grimstorage.GrimStorage.LOGGER.debug("Skipped crafting recipe {}", holder.id(), e);
            }
            if ((next & 7) == 0 && System.nanoTime() - start > nanos) {
                return next >= todo.size() && finish();
            }
        }
        return finish();
    }

    private boolean finish() {
        if (!todo.isEmpty() || makes.length != tables.size()) {
            choicesOf = new int[net.minecraft.core.registries.BuiltInRegistries.ITEM.size()][];
            choicesWith.forEach((item, ids) -> choicesOf[number(item)] = ints(ids));
            recipesOf = usedBy.stream().map(TableRecipes::ints).toArray(int[][]::new);
            needed = tables.stream().mapToInt(t -> t.needs.length).toArray();
            makes = tables.stream().mapToInt(t -> number(t.out.item())).toArray();
        }
        todo = List.of();
        next = 0;
        level = null;
        return true;
    }

    private void add(RecipeHolder<CraftingRecipe> holder) {
        CraftingRecipe recipe = holder.value();
        NonNullList<Ingredient> ingredients = recipe.getIngredients();
        if (recipe.isSpecial() || ingredients.isEmpty() || ingredients.size() > 9 || !recipe.canCraftInDimensions(3, 3)) {
            return;
        }
        int width = recipe instanceof ShapedRecipe s ? s.getWidth() : 3;
        ItemStack[] grid = new ItemStack[9];
        Arrays.fill(grid, ItemStack.EMPTY);
        Set<List<Item>> needs = new LinkedHashSet<>();
        for (int i = 0; i < ingredients.size(); i++) {
            Ingredient ing = ingredients.get(i);
            if (ing.isEmpty()) {
                continue;
            }
            ItemStack[] options = ing.getItems();
            if (options.length == 0 || options[0].isEmpty() || options[0].is(Items.BARRIER)) {
                // nothing in the pack fits this spot
                return;
            }
            int cell = i / width * 3 + i % width;
            if (cell >= 9) {
                return;
            }
            grid[cell] = options[0].copyWithCount(1);
            Set<Item> items = new LinkedHashSet<>();
            for (ItemStack s : options) {
                items.add(s.getItem());
            }
            needs.add(List.copyOf(items));
        }
        List<ItemStack> cells = List.of(grid);
        CraftingInput input = CraftingInput.of(3, 3, cells);
        if (needs.isEmpty() || !recipe.matches(input, level)) {
            return;
        }
        ItemStack result = recipe.assemble(input, level.registryAccess());
        ItemKey out = ItemKey.of(result);
        if (out == null) {
            return;
        }
        for (ItemStack in : cells) {
            // makes more of itself (a smithing template), nothing to order from scratch
            if (out.equals(ItemKey.of(in))) {
                return;
            }
        }
        for (ItemStack back : recipe.getRemainingItems(input)) {
            for (ItemStack in : cells) {
                // a tool that is handed back worn: the next craft would need a fresh one
                if (!back.isEmpty() && back.is(in.getItem())) {
                    return;
                }
            }
        }
        int id = tables.size();
        int[] ids = new int[needs.size()];
        int n = 0;
        for (List<Item> need : needs) {
            Integer c = choiceIds.get(need);
            if (c == null) {
                c = choices.size();
                choiceIds.put(need, c);
                choices.add(need);
                usedBy.add(new ArrayList<>());
                for (Item item : need) {
                    choicesWith.computeIfAbsent(item, k -> new ArrayList<>()).add(c);
                }
            }
            usedBy.get(c).add(id);
            ids[n++] = c;
        }
        tables.add(new Table(holder, cells, result, out, ids));
        byResult.computeIfAbsent(out, k -> new ArrayList<>()).add(id);
    }

    /** Everything a crafting table can make. */
    public Set<ItemKey> items() {
        return Collections.unmodifiableSet(byResult.keySet());
    }

    public int size() {
        return tables.size();
    }

    /** Every way to make an item on a crafting table. */
    List<Pattern> making(ItemKey key) {
        List<Pattern> out = new ArrayList<>();
        for (int id : byResult.getOrDefault(key, List.of())) {
            out.add(tables.get(id).pattern());
        }
        return out;
    }

    /** The ways to make an item whose every ingredient is stored or can be made. */
    List<Pattern> making(ItemKey key, Reach reach) {
        List<Pattern> out = new ArrayList<>();
        for (int id : byResult.getOrDefault(key, List.of())) {
            if (reach.left[id] <= 0) {
                out.add(tables.get(id).pattern());
            }
        }
        return out;
    }

    /** Adds every item some recipe makes from what can be had. */
    void addMakeable(Reach reach, java.util.BitSet out) {
        for (int i = 0; i < reach.left.length; i++) {
            if (reach.left[i] <= 0) {
                out.set(makes[i]);
            }
        }
    }

    /** Recipes that take an item: first those whose other ingredients can be had, then others up to {@code max} in all. */
    List<Pattern> using(Item item, Reach reach, int max) {
        List<Pattern> out = new ArrayList<>();
        Set<Integer> seen = new LinkedHashSet<>();
        for (int c : choicesWith.getOrDefault(item, List.of())) {
            seen.addAll(usedBy.get(c));
        }
        for (boolean can : new boolean[] {true, false}) {
            for (int id : seen) {
                if (out.size() >= max) {
                    return out;
                }
                if (reach.left[id] <= 0 == can) {
                    out.add(tables.get(id).pattern());
                }
            }
        }
        return out;
    }

    /** Works out what can be made from {@code stored}, also using {@code others}: the network's cards and machines. */
    public Reach reach(Collection<ItemKey> stored, Collection<List<Pattern>> others) {
        return reach(numbers(stored), others);
    }

    Reach reach(java.util.BitSet stored, Collection<List<Pattern>> others) {
        Reach r = new Reach(needed, stored);
        boolean[] met = new boolean[choices.size()];
        // every item goes in at most once
        int[] queue = new int[Math.max(choicesOf.length, stored.length()) + 1];
        int first = 0, last = 0;
        for (int i = stored.nextSetBit(0); i >= 0; i = stored.nextSetBit(i + 1)) {
            queue[last++] = i;
        }
        Set<Pattern> seen = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        List<Pattern> waiting = new ArrayList<>();
        for (List<Pattern> list : others) {
            for (Pattern p : list) {
                if (seen.add(p)) {
                    waiting.add(p);
                }
            }
        }
        while (true) {
            while (first < last) {
                int item = queue[first++];
                int[] with = item < choicesOf.length ? choicesOf[item] : null;
                if (with == null) {
                    continue;
                }
                for (int c : with) {
                    if (met[c]) {
                        continue;
                    }
                    met[c] = true;
                    for (int id : recipesOf[c]) {
                        if (--r.left[id] == 0 && !r.items.get(makes[id])) {
                            r.items.set(makes[id]);
                            queue[last++] = makes[id];
                        }
                    }
                }
            }
            List<Pattern> still = new ArrayList<>();
            for (Pattern p : waiting) {
                if (!hasItems(p, r)) {
                    still.add(p);
                    continue;
                }
                for (ItemKey out : p.outputs().keySet()) {
                    int n = number(out.item());
                    if (!r.items.get(n)) {
                        r.items.set(n);
                        queue[last++] = n;
                    }
                }
            }
            waiting = still;
            if (first == last) {
                return r;
            }
        }
    }

    private static boolean hasItems(Pattern p, Reach r) {
        for (ItemKey in : p.inputs().keySet()) {
            if (r.has(in.item())) {
                continue;
            }
            boolean other = false;
            for (ItemKey a : p.alternatives().getOrDefault(in, List.of())) {
                if (r.has(a.item())) {
                    other = true;
                    break;
                }
            }
            if (!other) {
                return false;
            }
        }
        return true;
    }
}
