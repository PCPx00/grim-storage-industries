package com.xtri6.grimstorage.compat;

import java.util.List;

import javax.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

import com.xtri6.grimstorage.storage.BulkKey;
import com.xtri6.grimstorage.storage.ItemKey;
import com.xtri6.grimstorage.storage.RecipeReader;

import mekanism.api.recipes.CombinerRecipe;
import mekanism.api.recipes.ItemStackToItemStackRecipe;
import mekanism.api.recipes.MekanismRecipe;
import mekanism.api.recipes.SawmillRecipe;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;

/**
 * Mekanism's item machines (Enrichment Chamber, Crusher, Precision Sawmill, Combiner and their factories), read
 * through Mekanism's recipe API, plus the machines that also take a chemical (the Machine Bus feeds it). Only
 * loaded when Mekanism is installed.
 */
public final class MekanismRecipeReader {
    private MekanismRecipeReader() {}

    public static boolean isMekanism(Recipe<?> recipe) {
        return recipe instanceof MekanismRecipe<?>;
    }

    @Nullable
    public static RecipeReader.Read read(Recipe<?> recipe) {
        if (recipe instanceof ItemStackToItemStackRecipe r) {
            return of(List.of(r.getInput().getRepresentations()), r.getOutputDefinition());
        }
        if (recipe instanceof SawmillRecipe r) {
            // the main output; a chance-based extra (sawdust) is pulled out too but not counted
            return of(List.of(r.getInput().getRepresentations()), r.getMainOutputDefinition());
        }
        if (recipe instanceof mekanism.api.recipes.ItemStackChemicalToItemStackRecipe r) {
            // Osmium Compressor, Purification Chamber, Chemical Injection Chamber, Metallurgic Infuser: an item and a
            // chemical. Chemicals used every tick are counted for a whole run (200 ticks without upgrades).
            RecipeReader.Read base = of(List.of(r.getItemInput().getRepresentations()), r.getOutputDefinition());
            List<mekanism.api.chemical.ChemicalStack> chems = r.getChemicalInput().getRepresentations();
            if (base == null || chems.isEmpty()) {
                return null;
            }
            long amount = r.getChemicalInput().amount() * (r.perTickUsage() ? 200 : 1);
            return new RecipeReader.Read(base.inputs(), base.output(), base.outCount(),
                    java.util.Map.of(BulkKey.chemical(chems.get(0).getTypeRegistryName()), Math.max(1, amount)));
        }
        if (recipe instanceof CombinerRecipe r) {
            return of(List.of(r.getMainInput().getRepresentations(), r.getExtraInput().getRepresentations()), r.getOutputDefinition());
        }
        // ---- the chemical machines: ore processing chains and the gas lines that feed them
        if (recipe instanceof mekanism.api.recipes.ChemicalDissolutionRecipe r) {
            // ore + sulfuric acid (used every tick, a whole run counted) -> dirty slurry
            Map<BulkKey, Long> in = new LinkedHashMap<>();
            if (!chem(r.getChemicalInput(), r.perTickUsage() ? 100 : 1, in)) {
                return null;
            }
            return bulkOut(items(r.getItemInput().getRepresentations()), in, chemOut(r.getOutputDefinition()));
        }
        if (recipe instanceof mekanism.api.recipes.FluidChemicalToChemicalRecipe r) {
            // Chemical Washer: water + dirty slurry -> clean slurry
            Map<BulkKey, Long> in = new LinkedHashMap<>();
            if (!fluid(r.getFluidInput(), in) || !chem(r.getChemicalInput(), 1, in)) {
                return null;
            }
            return bulkOut(List.of(), in, chemOut(r.getOutputDefinition()));
        }
        if (recipe instanceof mekanism.api.recipes.ChemicalCrystallizerRecipe r) {
            Map<BulkKey, Long> in = new LinkedHashMap<>();
            if (!chem(r.getInput(), 1, in) || r.getOutputDefinition().isEmpty()) {
                return null;
            }
            ItemStack out = r.getOutputDefinition().get(0);
            ItemKey key = ItemKey.of(out);
            return key == null ? null : new RecipeReader.Read(List.of(), key, Math.max(1, out.getCount()), in, Map.of());
        }
        if (recipe instanceof mekanism.api.recipes.ItemStackToChemicalRecipe r) {
            // Chemical Oxidizer, Pigment Extractor
            return bulkOut(items(r.getInput().getRepresentations()), Map.of(), chemOut(r.getOutputDefinition()));
        }
        if (recipe instanceof mekanism.api.recipes.ChemicalToChemicalRecipe r) {
            // Chemical Activator, Isotopic Centrifuge
            Map<BulkKey, Long> in = new LinkedHashMap<>();
            if (!chem(r.getInput(), 1, in)) {
                return null;
            }
            return bulkOut(List.of(), in, chemOut(r.getOutputDefinition()));
        }
        if (recipe instanceof mekanism.api.recipes.ChemicalChemicalToChemicalRecipe r) {
            // Chemical Infuser, Pigment Mixer
            Map<BulkKey, Long> in = new LinkedHashMap<>();
            if (!chem(r.getLeftInput(), 1, in) || !chem(r.getRightInput(), 1, in)) {
                return null;
            }
            return bulkOut(List.of(), in, chemOut(r.getOutputDefinition()));
        }
        if (recipe instanceof mekanism.api.recipes.ElectrolysisRecipe r) {
            // Electrolytic Separator: water -> hydrogen and oxygen
            Map<BulkKey, Long> in = new LinkedHashMap<>();
            if (!fluid(r.getInput(), in) || r.getOutputDefinition().isEmpty()) {
                return null;
            }
            var o = r.getOutputDefinition().get(0);
            Map<BulkKey, Long> out = new LinkedHashMap<>();
            addChem(o.left(), out);
            addChem(o.right(), out);
            return bulkOut(List.of(), in, out);
        }
        if (recipe instanceof mekanism.api.recipes.PressurizedReactionRecipe r) {
            // item + fluid + gas -> item and / or gas
            Map<BulkKey, Long> in = new LinkedHashMap<>();
            if (!fluid(r.getInputFluid(), in) || !chem(r.getInputChemical(), 1, in) || r.getOutputDefinition().isEmpty()) {
                return null;
            }
            var o = r.getOutputDefinition().get(0);
            Map<BulkKey, Long> out = new LinkedHashMap<>();
            addChem(o.chemical(), out);
            List<RecipeReader.Input> items = items(r.getInputSolid().getRepresentations());
            ItemKey key = o.item().isEmpty() ? null : ItemKey.of(o.item());
            if (items == null || (key == null && out.isEmpty())) {
                return null;
            }
            return new RecipeReader.Read(items, key, key == null ? 0 : Math.max(1, o.item().getCount()), in, out);
        }
        return null;
    }

    /** The chemical in one of Mekanism's chemical stacks, for add-ons' recipes. */
    @Nullable
    public static BulkKey chemical(Object stack) {
        return stack instanceof mekanism.api.chemical.ChemicalStack c && !c.isEmpty() ? BulkKey.chemical(c.getTypeRegistryName()) : null;
    }

    // ------------------------------------------------------------------ chemicals from items

    /** One item that turns into {@code amount} of a chemical when put in a Mekanism machine (redstone dust: 10 redstone). */
    private record Conversion(ItemKey item, long amount) {}

    private static net.minecraft.world.item.crafting.RecipeManager convertedFor;
    private static Map<BulkKey, List<Conversion>> conversions = Map.of();

    /** Mekanism's own chemical conversion recipes, read once per recipe reload. */
    private static Map<BulkKey, List<Conversion>> conversions(net.minecraft.world.level.Level level) {
        net.minecraft.world.item.crafting.RecipeManager rm = level.getRecipeManager();
        if (rm != convertedFor) {
            Map<BulkKey, List<Conversion>> map = new java.util.HashMap<>();
            for (var holder : rm.getAllRecipesFor(mekanism.api.recipes.MekanismRecipeTypes.TYPE_CHEMICAL_CONVERSION.get())) {
                mekanism.api.recipes.ItemStackToChemicalRecipe r = holder.value();
                List<mekanism.api.chemical.ChemicalStack> outs = r.getOutputDefinition();
                if (outs.isEmpty() || outs.get(0).isEmpty()) {
                    continue;
                }
                BulkKey chem = BulkKey.chemical(outs.get(0).getTypeRegistryName());
                for (ItemStack in : r.getInput().getRepresentations()) {
                    ItemKey k = ItemKey.of(in);
                    if (k != null && in.getCount() == 1) {
                        map.computeIfAbsent(chem, c -> new java.util.ArrayList<>()).add(new Conversion(k, outs.get(0).getAmount()));
                    }
                }
            }
            conversions = map;
            convertedFor = rm;
        }
        return conversions;
    }

    /** Most runs put together so that an item worth a lot of chemical (an enriched one) is used up exactly. */
    private static final int MAX_BATCH = 8;

    /**
     * The same recipe with its chemicals given as the items Mekanism turns into them (20 redstone infuse = 2 redstone
     * dust), so a Metallurgic Infuser can run from the dust in storage. The items go into the machine with the rest
     * and Mekanism converts them itself. Every item worth the same is a choice of one recipe (any mod's diamond dust);
     * items worth more get a recipe of their own, in batches that leave nothing over (1 enriched diamond for 4 alloys),
     * because what is left in the machine would block the next recipe. Empty if none of its chemicals come from items.
     */
    public static List<RecipeReader.Read> withItems(RecipeReader.Read read, net.minecraft.world.level.Level level) {
        List<RecipeReader.Read> out = new java.util.ArrayList<>();
        Map<BulkKey, List<Conversion>> table = conversions(level);
        List<RecipeReader.Input> inputs = new java.util.ArrayList<>(read.inputs());
        Map<BulkKey, Long> left = new LinkedHashMap<>();
        for (Map.Entry<BulkKey, Long> e : read.bulk().entrySet()) {
            long need = e.getValue();
            Map<Long, List<ItemKey>> byWorth = new java.util.TreeMap<>();
            for (Conversion c : table.getOrDefault(e.getKey(), List.of())) {
                byWorth.computeIfAbsent(c.amount(), a -> new java.util.ArrayList<>()).add(c.item());
            }
            // least left over, then the smallest item (dust rather than a block)
            long worth = 0;
            long waste = Long.MAX_VALUE;
            for (long w : byWorth.keySet()) {
                long over = (need + w - 1) / w * w - need;
                if (over < waste) {
                    worth = w;
                    waste = over;
                }
            }
            RecipeReader.Input single = worth == 0 ? null : choice(read, byWorth.get(worth), (need + worth - 1) / worth, 1);
            if (single == null) {
                left.put(e.getKey(), need);
            } else {
                inputs.add(single);
            }
            if (read.bulk().size() > 1) {
                continue;
            }
            for (Map.Entry<Long, List<ItemKey>> g : byWorth.entrySet()) {
                long batch = g.getKey() / java.math.BigInteger.valueOf(need).gcd(java.math.BigInteger.valueOf(g.getKey())).longValue();
                if (g.getKey() == worth && waste == 0 || batch > MAX_BATCH || read.outCount() * batch > 64
                        || read.inputs().stream().anyMatch(in -> in.count() * batch > 64)) {
                    continue;
                }
                RecipeReader.Input item = choice(read, g.getValue(), need * batch / g.getKey(), batch);
                if (item == null) {
                    continue;
                }
                List<RecipeReader.Input> all = new java.util.ArrayList<>();
                read.inputs().forEach(in -> all.add(new RecipeReader.Input(in.options(), in.count() * batch)));
                all.add(item);
                Map<BulkKey, Long> made = new LinkedHashMap<>();
                read.bulkOut().forEach((k, n) -> made.put(k, n * batch));
                out.add(new RecipeReader.Read(all, read.output(), read.outCount() * batch, Map.of(), made, read.kept()));
            }
        }
        if (inputs.size() > read.inputs().size()) {
            out.add(0, new RecipeReader.Read(inputs, read.output(), read.outCount(), left, read.bulkOut(), read.kept()));
        }
        return out;
    }

    /** {@code count} of any of these items next to the recipe's own, or null if that is too many for a machine. */
    @Nullable
    private static RecipeReader.Input choice(RecipeReader.Read read, List<ItemKey> items, long count, long batch) {
        // an item the recipe already takes only if there is nothing else
        List<ItemKey> options = new java.util.ArrayList<>(items.stream().distinct()
                .filter(k -> read.inputs().stream().noneMatch(in -> in.options().contains(k))).toList());
        long already = 0;
        if (options.isEmpty()) {
            options.add(items.get(0));
            already = read.inputs().stream().filter(in -> in.options().contains(items.get(0))).mapToLong(RecipeReader.Input::count).sum() * batch;
        }
        if (count + already > 64) {
            return null;
        }
        // the first one is what shows as missing when there is none: the game's own or Mekanism's, not some add-on's
        options.sort(java.util.Comparator.comparingInt(k -> switch (net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(k.item()).getNamespace()) {
            case "minecraft" -> 0;
            case "mekanism" -> 1;
            default -> 2;
        }));
        return new RecipeReader.Input(List.copyOf(options), count);
    }

    /** A recipe whose results are all fluids or chemicals. */
    @Nullable
    private static RecipeReader.Read bulkOut(@Nullable List<RecipeReader.Input> items, Map<BulkKey, Long> in, Map<BulkKey, Long> out) {
        if (items == null || out.isEmpty() || (items.isEmpty() && in.isEmpty())) {
            return null;
        }
        return new RecipeReader.Read(items, null, 0, in, out);
    }

    @Nullable
    private static List<RecipeReader.Input> items(List<ItemStack> options) {
        RecipeReader.Input i = RecipeReader.input(options);
        return i == null ? null : List.of(i);
    }

    private static boolean chem(mekanism.api.recipes.ingredients.ChemicalStackIngredient ing, long times, Map<BulkKey, Long> out) {
        List<mekanism.api.chemical.ChemicalStack> all = ing.getRepresentations();
        if (all.isEmpty()) {
            return false;
        }
        out.merge(BulkKey.chemical(all.get(0).getTypeRegistryName()), Math.max(1, ing.amount() * times), Long::sum);
        return true;
    }

    private static boolean fluid(mekanism.api.recipes.ingredients.FluidStackIngredient ing, Map<BulkKey, Long> out) {
        List<net.neoforged.neoforge.fluids.FluidStack> all = ing.getRepresentations();
        if (all.isEmpty() || all.get(0).isEmpty()) {
            return false;
        }
        out.merge(BulkKey.fluid(all.get(0)), (long) Math.max(1, all.get(0).getAmount()), Long::sum);
        return true;
    }

    private static Map<BulkKey, Long> chemOut(List<mekanism.api.chemical.ChemicalStack> outs) {
        Map<BulkKey, Long> out = new LinkedHashMap<>();
        if (!outs.isEmpty()) {
            addChem(outs.get(0), out);
        }
        return out;
    }

    private static void addChem(mekanism.api.chemical.ChemicalStack stack, Map<BulkKey, Long> out) {
        if (stack != null && !stack.isEmpty()) {
            out.merge(BulkKey.chemical(stack.getTypeRegistryName()), Math.max(1, stack.getAmount()), Long::sum);
        }
    }

    @Nullable
    private static RecipeReader.Read of(List<List<ItemStack>> ins, List<ItemStack> outs) {
        if (outs.isEmpty()) {
            return null;
        }
        ItemStack out = outs.get(0);
        ItemKey key = ItemKey.of(out);
        if (key == null) {
            return null;
        }
        java.util.List<RecipeReader.Input> inputs = new java.util.ArrayList<>();
        for (List<ItemStack> in : ins) {
            RecipeReader.Input i = RecipeReader.input(in);
            if (i == null) {
                return null;
            }
            inputs.add(i);
        }
        return new RecipeReader.Read(inputs, key, Math.max(1, out.getCount()));
    }
}
