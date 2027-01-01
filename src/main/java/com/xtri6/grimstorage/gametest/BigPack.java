package com.xtri6.grimstorage.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import com.xtri6.grimstorage.GrimStorage;
import com.xtri6.grimstorage.storage.ItemKey;
import com.xtri6.grimstorage.storage.StorageNetwork;

import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Dev only: a pretend modpack with 30,000 more craftable items from 120 mods, to see that the terminal copes. */
final class BigPack {
    static final int ITEMS = 30_000;
    static final int MODS = 120;
    private static final List<Item> MADE = new ArrayList<>();

    private BigPack() {}

    static void register(IEventBus modBus) {
        modBus.addListener((RegisterEvent e) -> e.register(Registries.ITEM, helper -> {
            for (int i = 0; i < ITEMS; i++) {
                // mods of very different sizes, like a real pack
                int mod = (int) (MODS * Math.pow((i * 7919L % ITEMS) / (double) ITEMS, 2));
                int n = i;
                Item item = new Item(new Item.Properties()) {
                    @Override
                    public Component getName(ItemStack s) {
                        return Component.literal("Part " + n * 7919L % 30_011);
                    }
                };
                helper.register(ResourceLocation.fromNamespaceAndPath("bigmod" + mod, "part_" + i), item);
                MADE.add(item);
            }
        }));
    }

    /** Adds the recipes, here and for the player, and fills the network with 1,400 more kinds of items. */
    static void fill(ServerPlayer sp, StorageNetwork net) {
        var rm = sp.serverLevel().getRecipeManager();
        List<RecipeHolder<?>> all = new ArrayList<>(rm.getRecipes());
        Random rnd = new Random(5);
        List<Item> vanilla = BuiltInRegistries.ITEM.stream().filter(i -> i != Items.AIR && !MADE.contains(i)).limit(1200).toList();
        for (int i = 0; i < ITEMS; i++) {
            NonNullList<Ingredient> in = NonNullList.create();
            in.add(i % 5 == 0 ? Ingredient.of(ItemTags.PLANKS) : Ingredient.of(vanilla.get(rnd.nextInt(vanilla.size()))));
            for (int k = rnd.nextInt(5); k > 0; k--) {
                in.add(Ingredient.of(i > 50 && rnd.nextBoolean() ? MADE.get(rnd.nextInt(i)) : vanilla.get(rnd.nextInt(vanilla.size()))));
            }
            all.add(new RecipeHolder<>(ResourceLocation.fromNamespaceAndPath("bigpack", "r" + i),
                    new ShapelessRecipe("", CraftingBookCategory.MISC, new ItemStack(MADE.get(i)), in)));
        }
        rm.replaceRecipes(all);
        com.xtri6.grimstorage.storage.TableRecipes.forget();
        sp.connection.send(new net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket(rm.getOrderedRecipes()));
        int put = 0;
        for (Item i : vanilla) {
            put += net.insert(ItemKey.of(new ItemStack(i)), 20, false) > 0 ? 1 : 0;
        }
        for (int i = 0; i < 400; i++) {
            put += net.insert(ItemKey.of(new ItemStack(MADE.get(rnd.nextInt(ITEMS)))), 20, false) > 0 ? 1 : 0;
        }
        long t = System.nanoTime();
        int table = com.xtri6.grimstorage.storage.TableRecipes.of(sp.serverLevel()).read(Long.MAX_VALUE) ? 1 : 0;
        double read = (System.nanoTime() - t) / 1e6;
        t = System.nanoTime();
        int can = net.canMake().cardinality();
        double first = (System.nanoTime() - t) / 1e6;
        double[] amounts = times(20, i -> net.insert(ItemKey.of(new ItemStack(vanilla.get(i))), 1, false), net);
        // a new kind comes in, then runs out again
        ItemKey gone = ItemKey.of(new ItemStack(vanilla.get(40)));
        double[] kinds = times(20, i -> {
            if (i % 2 == 0) {
                net.extract(gone, Long.MAX_VALUE, false);
            } else {
                net.insert(gone, 20, false);
            }
        }, net);
        // 6,000 machine recipes on top, each taking any of 40 items
        List<List<com.xtri6.grimstorage.storage.Pattern>> machines = new ArrayList<>();
        for (int i = 0; i < 6000; i++) {
            ItemKey in = ItemKey.of(new ItemStack(MADE.get(rnd.nextInt(ITEMS))));
            List<ItemKey> any = new ArrayList<>();
            for (int k = 0; k < 40; k++) {
                any.add(ItemKey.of(new ItemStack(MADE.get(rnd.nextInt(ITEMS)))));
            }
            machines.add(List.of(com.xtri6.grimstorage.storage.Pattern.learned(java.util.Map.of(in, 1L),
                    ItemKey.of(new ItemStack(MADE.get(rnd.nextInt(ITEMS)))), 1, null).withAlternatives(java.util.Map.of(in, any))));
        }
        var recipes = com.xtri6.grimstorage.storage.TableRecipes.of(sp.serverLevel());
        List<ItemKey> few = List.copyOf(net.contents().keySet()).subList(0, 60);
        t = System.nanoTime();
        for (int i = 0; i < 20; i++) {
            recipes.reach(i % 2 == 0 ? net.contents().keySet() : few, machines);
        }
        GrimStorage.LOGGER.info("[Shots] big pack: with 6,000 machine recipes too {} ms", String.format("%.1f", (System.nanoTime() - t) / 2e7));
        GrimStorage.LOGGER.info("[Shots] big pack: {} kinds put in, {} stored in all, read={} in {} ms; can make {} in {} ms, then {} ms (worst {}) when amounts change, {} ms (worst {}) when a kind runs out or comes in", put,
                net.contents().size(), table, String.format("%.0f", read), can, String.format("%.1f", first), String.format("%.2f", amounts[0]),
                String.format("%.1f", amounts[1]), String.format("%.1f", kinds[0]), String.format("%.1f", kinds[1]));
    }

    private static double[] times(int n, java.util.function.IntConsumer change, StorageNetwork net) {
        double sum = 0, worst = 0;
        for (int i = 0; i < n; i++) {
            change.accept(i);
            long t = System.nanoTime();
            net.canMake();
            double ms = (System.nanoTime() - t) / 1e6;
            sum += ms;
            worst = Math.max(worst, ms);
        }
        return new double[] {sum / n, worst};
    }
}
