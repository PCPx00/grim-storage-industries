package com.xtri6.grimstorage.storage;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.mojang.datafixers.util.Either;
import com.xtri6.grimstorage.compat.MekanismRecipeReader;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.common.crafting.SizedIngredient;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;

/**
 * Where each mod keeps the inputs and results of its machine recipes. Mods that fill in the standard recipe methods
 * don't need an entry; these are the ones that keep amounts, fluids, chances or parts that aren't used up somewhere of
 * their own, which the standard methods leave out.
 */
final class RecipeShapes {
    /**
     * @param in   methods or fields with what goes in
     * @param out  methods or fields with what comes out
     * @param keep what has to be in the machine but isn't used up (an AE2 press, a metal press mold)
     */
    private record Shape(String[] in, String[] out, String[] keep) {}

    private static final Map<String, Shape> SHAPES = new LinkedHashMap<>();

    private static void shape(String cls, String in, String out, String keep) {
        SHAPES.put(cls, new Shape(split(in), split(out), split(keep)));
    }

    private static String[] split(String s) {
        return s.isEmpty() ? new String[0] : s.split(" ");
    }

    static {
        String ie = "blusunrize.immersiveengineering.api.crafting.";
        shape(ie + "AlloyRecipe", "input0 input1", "output", "");
        shape(ie + "ArcFurnaceRecipe", "input additives", "output slag", "");
        shape(ie + "BlastFurnaceRecipe", "input", "output slag", "");
        shape(ie + "CokeOvenRecipe", "input", "output", "");
        shape(ie + "BottlingMachineRecipe", "inputs fluidInput", "output", "");
        shape(ie + "FermenterRecipe", "input", "itemOutput fluidOutput", "");
        shape(ie + "SqueezerRecipe", "input", "itemOutput fluidOutput", "");
        shape(ie + "MetalPressRecipe", "input", "output", "mold");
        shape(ie + "MixerRecipe", "itemInputs fluidInput", "fluidOutput", "");
        shape(ie + "RefineryRecipe", "input0 input1", "output", "catalyst");
        shape("aztech.modern_industrialization.machines.recipe.MachineRecipe", "itemInputs fluidInputs", "itemOutputs fluidOutputs", "");
        shape("rearth.oritech.init.recipes.OritechRecipe", "getInputs getFluidInput", "getResults getFluidOutputs", "");
        shape("com.buuz135.industrial.recipe.DissolutionChamberRecipe", "input inputFluid", "output outputFluid", "");
        shape("com.glodblock.github.extendedae.recipe.CrystalAssemblerRecipe", "getInputs fluid", "output", "");
        shape("com.glodblock.github.extendedae.recipe.CircuitCutterRecipe", "getInput", "output", "");
        shape("org.cyclops.integrateddynamics.core.recipe.type.RecipeSqueezer", "getInputIngredient", "getOutputItems getOutputFluid", "");
        shape("org.cyclops.integrateddynamics.core.recipe.type.RecipeDryingBasin", "getInputIngredient getInputFluid", "getOutputItemFirst getOutputFluid", "");
        shape("org.cyclops.evilcraft.core.recipe.type.RecipeBloodInfuser", "getInputIngredient getInputFluid", "getOutputItemFirst", "");
        shape("cy.jdkdigital.productivebees.common.recipe.CentrifugeRecipe", "ingredient", "getRecipeOutputs getFluidOutputs", "");
        shape("cy.jdkdigital.productivebees.common.recipe.BottlerRecipe", "fluidInput itemInput", "result", "");
        shape("com.simibubi.create.content.processing.recipe.ProcessingRecipe", "getIngredients getFluidIngredients", "getRollableResults getFluidResults", "");
        shape("com.jerry.mekmm.api.recipes.PlantingRecipe", "getChemicalInput", "mainOutput", "getItemInput");
        shape("com.jerry.mekmm.api.recipes.TripleItemToItemRecipe", "getFirstInput getSecondInput getThirdInput", "getOutputDefinition", "");
        shape("com.jerry.mekmm.api.recipes.StamperRecipe", "getInput", "getOutputDefinition", "getMold");
        shape("me.desht.pneumaticcraft.api.crafting.recipe.ThermoPlantRecipe", "getInputItem getInputFluid", "getOutputItem getOutputFluid", "");
        shape("me.desht.pneumaticcraft.api.crafting.recipe.FluidMixerRecipe", "getInput1 getInput2", "getOutputItem getOutputFluid", "");
        shape("vectorwing.farmersdelight.common.crafting.CookingPotRecipe", "getIngredients getOutputContainer", "getResultItem", "");
        // press and print stay in the machine for circuits; for "press" recipes all three go (see keepsPresses)
        shape("appeng.recipes.handlers.InscriberRecipe", "getMiddleInput", "getResultItem", "getTopOptional getBottomOptional");
    }

    private static final Map<Class<?>, Optional<Shape>> BY_CLASS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Map<String, Optional<AccessibleObject>>> MEMBERS = new ConcurrentHashMap<>();

    private RecipeShapes() {}

    @Nullable
    private static Shape shapeOf(Class<?> cls) {
        return BY_CLASS.computeIfAbsent(cls, c -> {
            for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
                Shape s = SHAPES.get(k.getName());
                if (s != null) {
                    return Optional.of(s);
                }
            }
            return Optional.empty();
        }).orElse(null);
    }

    static boolean knows(Recipe<?> recipe) {
        return shapeOf(recipe.getClass()) != null;
    }

    /** What one recipe adds up to while it is being read. */
    private static final class Sum {
        final List<RecipeReader.Input> items = new ArrayList<>();
        final List<RecipeReader.Input> kept = new ArrayList<>();
        final Map<BulkKey, Long> bulk = new LinkedHashMap<>();
        final Map<ItemKey, Long> made = new LinkedHashMap<>();
        final Map<BulkKey, Long> madeBulk = new LinkedHashMap<>();
        /** Something in it couldn't be understood, so the recipe is left out rather than sent half complete. */
        boolean broken;

        void item(@Nullable RecipeReader.Input in, boolean keep) {
            if (in == null) {
                broken = true;
                return;
            }
            List<RecipeReader.Input> list = keep ? kept : items;
            for (int i = 0; i < list.size() && !keep; i++) {
                if (list.get(i).options().equals(in.options())) {
                    list.set(i, new RecipeReader.Input(in.options(), list.get(i).count() + in.count()));
                    return;
                }
            }
            list.add(in);
        }
    }

    /** Null if it needs something the network can't give, or makes nothing for certain. */
    @Nullable
    static RecipeReader.Read read(Recipe<?> recipe) {
        Shape shape = shapeOf(recipe.getClass());
        if (shape == null) {
            return null;
        }
        Object conditions = member(recipe, "conditions");
        if (conditions instanceof Collection<?> c && !c.isEmpty()) {
            // Modern Industrialization: only works in a certain dimension or over a certain block
            return null;
        }
        Sum sum = new Sum();
        for (String n : shape.in()) {
            in(member(recipe, n), 1, false, sum);
        }
        boolean keeps = !"PRESS".equals(String.valueOf(member(recipe, "getProcessType")));
        for (String n : shape.keep()) {
            in(member(recipe, n), 1, keeps, sum);
        }
        for (String n : shape.out()) {
            out(member(recipe, n), 1, sum);
        }
        Object perTick = member(recipe, "perTickUsage");
        if (Boolean.TRUE.equals(perTick)) {
            // a chemical used every tick: enough for a whole run without upgrades
            sum.bulk.replaceAll((k, v) -> v * 200);
        }
        if (sum.broken || sum.made.isEmpty() && sum.madeBulk.isEmpty()) {
            return null;
        }
        ItemKey main = sum.made.isEmpty() ? null : sum.made.keySet().iterator().next();
        RecipeReader.Read r = new RecipeReader.Read(sum.items, main, main == null ? 0 : sum.made.get(main), sum.bulk, sum.madeBulk, sum.kept);
        if (main != null && sum.kept.stream().anyMatch(k -> k.options().contains(main))) {
            // copies the press it needs: the copy can't be told apart from the one that stays
            return null;
        }
        return r.usable() ? r : null;
    }

    // ------------------------------------------------------------------ what goes in

    private static void in(@Nullable Object v, long count, boolean keep, Sum sum) {
        if (v == null) {
            return;
        }
        if (v instanceof Optional<?> o) {
            in(o.orElse(null), count, keep, sum);
        } else if (v instanceof Collection<?> c) {
            c.forEach(o -> in(o, count, keep, sum));
        } else if (v instanceof Ingredient ing) {
            if (!ing.isEmpty()) {
                sum.item(RecipeReader.input(ing, count), keep);
            }
        } else if (v instanceof SizedIngredient s) {
            sum.item(RecipeReader.input(s.ingredient(), s.count() * count), keep);
        } else if (v instanceof ItemStack s) {
            if (!s.isEmpty()) {
                sum.item(RecipeReader.input(List.of(s)), keep);
            }
        } else if (v instanceof Item i) {
            sum.item(RecipeReader.input(List.of(new ItemStack(i))), keep);
        } else if (v instanceof FluidStack f) {
            fluid(f, f.getAmount(), sum);
        } else if (v instanceof SizedFluidIngredient s) {
            fluid(first(s.getFluids()), s.amount(), sum);
        } else if (v instanceof FluidIngredient f) {
            fluid(first(f.getStacks()), count, sum);
        } else {
            wrapped(v, keep, sum);
        }
    }

    /** A mod's own "ingredient and amount" class. */
    private static void wrapped(Object v, boolean keep, Sum sum) {
        if (Boolean.TRUE.equals(member(v, "isEmpty"))) {
            return;
        }
        Object amount = firstOf(v, "amount", "getAmount", "getCount", "count");
        long n = amount instanceof Number a ? Math.max(1, a.longValue()) : 1;
        // Modern Industrialization: 0 means it has to be there but isn't used up
        boolean stays = keep || member(v, "probability") instanceof Number p && p.doubleValue() <= 0;
        // Mekanism's ingredients list every stack they take
        if (member(v, "getRepresentations") instanceof List<?> reps) {
            if (reps.isEmpty()) {
                sum.broken = true;
            } else if (reps.get(0) instanceof ItemStack) {
                List<ItemStack> stacks = new ArrayList<>();
                reps.forEach(o -> stacks.add((ItemStack) o));
                sum.item(RecipeReader.input(stacks), stays);
            } else if (reps.get(0) instanceof FluidStack f) {
                fluid(f, n, sum);
            } else {
                BulkKey chem = MekanismRecipeReader.chemical(reps.get(0));
                if (chem == null) {
                    sum.broken = true;
                } else {
                    sum.bulk.merge(chem, n, Long::sum);
                }
            }
            return;
        }
        // Oritech: its own fluid ingredient
        if (member(v, "getFluidStacks") instanceof List<?> fluids) {
            if (amount instanceof Number a && a.longValue() <= 0) {
                return;
            }
            FluidStack f = fluids.isEmpty() ? FluidStack.EMPTY : anyFluid(fluids.get(0));
            fluid(f, n, sum);
            return;
        }
        Object inner = firstOf(v, "getBaseIngredient", "ingredient", "getIngredient", "fluid");
        if (inner == null || inner == v) {
            sum.broken = true;
        } else {
            in(inner, n, stays, sum);
        }
    }

    private static void fluid(FluidStack f, long amount, Sum sum) {
        if (f.isEmpty()) {
            sum.broken = true;
        } else {
            sum.bulk.merge(BulkKey.fluid(f), Math.max(1, amount), Long::sum);
        }
    }

    private static FluidStack first(FluidStack[] all) {
        return all.length == 0 ? FluidStack.EMPTY : all[0];
    }

    // ------------------------------------------------------------------ what comes out

    /** Adds a result, unless it is only a chance of one: the network can't count on those (it still collects them). */
    private static void out(@Nullable Object v, double chance, Sum sum) {
        if (v == null || chance < 1) {
            return;
        }
        if (v instanceof Optional<?> o) {
            out(o.orElse(null), chance, sum);
        } else if (v instanceof Collection<?> c) {
            c.forEach(o -> out(o, 1, sum));
        } else if (v instanceof Map<?, ?> m) {
            // Productive Bees: a stack, and how many of it with what chance
            m.forEach((k, how) -> {
                double p = member(how, "chance") instanceof Number n ? n.doubleValue() : 1;
                if (k instanceof ItemStack s && !s.isEmpty() && p >= 1) {
                    int least = member(how, "min") instanceof Number n ? n.intValue() : s.getCount();
                    if (least > 0) {
                        out(s.copyWithCount(least), 1, sum);
                    }
                }
            });
        } else if (v instanceof Either<?, ?> e) {
            e.ifLeft(o -> out(o, chance, sum)).ifRight(o -> out(o, chance, sum));
        } else if (v instanceof ItemStack s) {
            ItemKey k = ItemKey.of(s);
            if (k != null) {
                sum.made.merge(k, (long) s.getCount(), Long::sum);
            }
        } else if (v instanceof FluidStack || v.getClass().getName().equals("dev.architectury.fluid.FluidStack")) {
            FluidStack f = anyFluid(v);
            if (!f.isEmpty()) {
                sum.madeBulk.merge(BulkKey.fluid(f), (long) f.getAmount(), Long::sum);
            }
        } else {
            Object p = firstOf(v, "getChance", "chance", "probability");
            double odds = p instanceof Number n ? n.doubleValue() : 1;
            if (odds < 1) {
                return;
            }
            if (member(v, "fluid") instanceof Fluid f) {
                long amount = member(v, "amount") instanceof Number n ? n.longValue() : 1000;
                out(new FluidStack(f, (int) amount), 1, sum);
                return;
            }
            Object inner = firstOf(v, "getStack", "stack", "getIngredientFirst", "getFirstItemStack", "get");
            if (inner != null && inner != v) {
                out(inner, 1, sum);
            }
        }
    }

    /** NeoForge's fluid stack, or Architectury's turned into one. */
    private static FluidStack anyFluid(Object v) {
        if (v instanceof FluidStack f) {
            return f;
        }
        return member(v, "getFluid") instanceof Fluid f && member(v, "getAmount") instanceof Number n && n.longValue() > 0
                ? new FluidStack(f, (int) Math.min(Integer.MAX_VALUE, n.longValue())) : FluidStack.EMPTY;
    }

    // ------------------------------------------------------------------ reflection

    @Nullable
    private static Object firstOf(Object target, String... names) {
        for (String n : names) {
            Object v = member(target, n);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    /** A public method without arguments, or a public field, by name. */
    @Nullable
    static Object member(@Nullable Object target, String name) {
        if (target == null) {
            return null;
        }
        AccessibleObject a = MEMBERS.computeIfAbsent(target.getClass(), c -> new ConcurrentHashMap<>())
                .computeIfAbsent(name, n -> find(target.getClass(), n)).orElse(null);
        try {
            if (a instanceof Method m) {
                return m.getParameterCount() == 0 ? m.invoke(target) : m.invoke(target, (Object) null);
            }
            return a instanceof Field f ? f.get(target) : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static Optional<AccessibleObject> find(Class<?> cls, String name) {
        for (Class<?>[] args : new Class<?>[][] {{}, {net.minecraft.core.HolderLookup.Provider.class}}) {
            try {
                Method m = cls.getMethod(name, args);
                if (!Modifier.isStatic(m.getModifiers())) {
                    m.trySetAccessible();
                    return Optional.of(m);
                }
            } catch (NoSuchMethodException ignored) {
                // try the next
            }
        }
        try {
            Field f = cls.getField(name);
            if (!Modifier.isStatic(f.getModifiers())) {
                f.trySetAccessible();
                return Optional.of(f);
            }
        } catch (NoSuchFieldException ignored) {
            // not there
        }
        return Optional.empty();
    }
}
