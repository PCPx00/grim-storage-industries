package com.xtri6.grimstorage.storage;

import java.util.Map;

import javax.annotation.Nullable;

import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** Runs a job's recipes: crafts Recipe Cards with stored items, and sends machine recipes to their machines. */
final class RecipeRunner {
    private RecipeRunner() {}

    /** Runs one craft of a recipe card. Returns null on success, or why it could not run. */
    @Nullable
    static Component craft(StorageNetwork net, Pattern pattern) {
        for (Map.Entry<ItemKey, Long> in : pattern.inputs().entrySet()) {
            if (net.extract(in.getKey(), in.getValue(), true) < in.getValue()) {
                return Component.translatable("gui.grimstorage.job.waiting", in.getKey().stack().getHoverName());
            }
        }
        long made = pattern.outputCount(pattern.primary());
        if (net.hasOverflow() || net.insert(pattern.primary(), made, true) < made) {
            return Component.translatable("gui.grimstorage.job.full");
        }
        for (Map.Entry<ItemKey, Long> in : pattern.inputs().entrySet()) {
            net.extract(in.getKey(), in.getValue(), false);
        }
        RecipeHolder<CraftingRecipe> recipe = pattern.recipe();
        CraftingInput input = pattern.craftingInput();
        ItemStack result = recipe.value().assemble(input, net.server().registryAccess());
        if (result.isEmpty()) {
            result = pattern.primary().toStack((int) pattern.outputCount(pattern.primary()));
        }
        net.insertOrBuffer(result);
        NonNullList<ItemStack> remaining = recipe.value().getRemainingItems(input);
        for (ItemStack r : remaining) {
            net.insertOrBuffer(r);
        }
        return null;
    }

    /** Most runs of a fluid-and-chemical-only recipe sent to one machine at once. */
    private static final long MAX_BULK_RUNS = 4000;

    /** What one try at sending a machine recipe did: how many runs went, or why none did. */
    record Sent(long runs, @Nullable Component problem) {}

    /**
     * Sends a machine recipe to a machine: one run, or for a recipe that only takes fluids and chemicals (a Chemical
     * Washer, a Crystallizer), as many of the {@code want} runs as the machine's tanks hold.
     */
    static Sent send(StorageNetwork net, Pattern pattern, long want) {
        if (pattern.bulkOnlyInputs()) {
            return sendBulk(net, pattern, want);
        }
        Component problem = sendOne(net, pattern);
        return problem == null ? new Sent(1, null) : new Sent(0, problem);
    }

    private static Sent sendBulk(StorageNetwork net, Pattern pattern, long want) {
        long runs = Math.min(want, MAX_BULK_RUNS);
        for (Map.Entry<BulkKey, Long> in : pattern.bulkInputs().entrySet()) {
            long per = Math.max(1, in.getValue());
            runs = Math.min(runs, net.countBulk(in.getKey()) / per);
            if (runs <= 0) {
                return new Sent(0, Component.translatable("gui.grimstorage.job.waiting", in.getKey().name()));
            }
        }
        boolean any = false;
        boolean paused = false;
        for (MachineLink link : pattern.machinesInTurn()) {
            if (link.linkRemoved()) {
                continue;
            }
            if (link.linkPaused()) {
                paused = true;
                continue;
            }
            any = true;
            long fit = runs;
            for (Map.Entry<BulkKey, Long> in : pattern.bulkInputs().entrySet()) {
                long per = Math.max(1, in.getValue());
                fit = Math.min(fit, link.fillBulk(net, in.getKey(), per * fit, true) / per);
                if (fit <= 0) {
                    break;
                }
            }
            if (fit <= 0) {
                continue;
            }
            for (Map.Entry<BulkKey, Long> in : pattern.bulkInputs().entrySet()) {
                link.fillBulk(net, in.getKey(), Math.max(1, in.getValue()) * fit, false);
            }
            pattern.usedMachine(link);
            return new Sent(fit, null);
        }
        return new Sent(0, Component.translatable(any ? "gui.grimstorage.job.machine_busy" : paused ? "gui.grimstorage.job.no_power"
                : "gui.grimstorage.job.no_machine"));
    }

    /** Sends one batch of a processing card into its machine. Returns null on success, or why it could not. */
    @Nullable
    private static Component sendOne(StorageNetwork net, Pattern pattern) {
        for (Map.Entry<ItemKey, Long> in : pattern.inputs().entrySet()) {
            if (net.extract(in.getKey(), in.getValue(), true) < in.getValue()) {
                return Component.translatable("gui.grimstorage.job.waiting", in.getKey().stack().getHoverName());
            }
        }
        for (Map.Entry<BulkKey, Long> in : pattern.bulkInputs().entrySet()) {
            if (net.countBulk(in.getKey()) <= 0) {
                return Component.translatable("gui.grimstorage.job.waiting", in.getKey().name());
            }
        }
        // the first machine (taking turns) that has room for every ingredient
        MachineLink chosen = null;
        IItemHandler machine = null;
        boolean any = false;
        boolean paused = false;
        for (MachineLink link : pattern.machinesInTurn()) {
            if (link.linkRemoved()) {
                continue;
            }
            if (link.linkPaused()) {
                paused = true;
                continue;
            }
            IItemHandler h = link.machineInput();
            if (h == null) {
                continue;
            }
            any = true;
            if (!link.accepts(pattern)) {
                continue;
            }
            boolean fits = true;
            for (Map.Entry<ItemKey, Long> in : pattern.inputs().entrySet()) {
                ItemStack test = in.getKey().toStack((int) Math.min(Integer.MAX_VALUE, in.getValue()));
                if (!ItemHandlerHelper.insertItemStacked(h, test, true).isEmpty()) {
                    fits = false;
                    break;
                }
            }
            if (fits) {
                machine = h;
                chosen = link;
                pattern.usedMachine(link);
                break;
            }
        }
        if (machine == null) {
            return Component.translatable(any ? "gui.grimstorage.job.machine_busy" : paused ? "gui.grimstorage.job.no_power"
                : "gui.grimstorage.job.no_machine");
        }
        for (Map.Entry<ItemKey, Long> in : pattern.inputs().entrySet()) {
            long got = net.extract(in.getKey(), in.getValue(), false);
            ItemStack rest = ItemHandlerHelper.insertItemStacked(machine, in.getKey().toStack((int) got), false);
            net.insertOrBuffer(rest);
        }
        if (!pattern.bulkInputs().isEmpty()) {
            chosen.onSent(pattern);
        }
        return null;
    }
}
