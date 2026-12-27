package com.xtri6.grimstorage.gametest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.xtri6.grimstorage.GrimStorage;
import com.xtri6.grimstorage.storage.MachineRecipes;
import com.xtri6.grimstorage.storage.RecipeReader;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * Dev-only: with other mods' jars in libs-dev, lists every machine block and recipe type in the game and what the
 * Machine Bus makes of them, to find machines it doesn't know yet. Never ships.
 */
public final class MachineSurvey {
    private MachineSurvey() {}

    public static void register(IEventBus modBus) {
        NeoForge.EVENT_BUS.addListener(MachineSurvey::onStarted);
    }

    private static void onStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        StringBuilder out = new StringBuilder();
        Map<ResourceLocation, int[]> readable = new TreeMap<>();
        Map<ResourceLocation, Map<String, Integer>> classes = new LinkedHashMap<>();
        for (RecipeHolder<?> h : server.getRecipeManager().getRecipes()) {
            ResourceLocation t = BuiltInRegistries.RECIPE_TYPE.getKey(h.value().getType());
            int[] n = readable.computeIfAbsent(t, k -> new int[2]);
            n[0]++;
            RecipeReader.Read r = RecipeReader.read(h.value(), server.registryAccess());
            if (r != null && r.usable()) {
                n[1]++;
            }
            classes.computeIfAbsent(t, k -> new TreeMap<>()).merge((r != null && r.usable() ? "+" : "-") + h.value().getClass().getName(), 1, Integer::sum);
        }
        readable.forEach((t, n) -> out.append("TYPE\t").append(t).append('\t').append(n[1]).append('/').append(n[0]).append('\t').append(classes.get(t)).append('\n'));
        write(server, out);
        BlockPos pos = new BlockPos(8, 200, 8);
        level.setChunkForced(0, 0, true);
        for (Block b : BuiltInRegistries.BLOCK) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(b);
            if (!(b instanceof EntityBlock) || id.getNamespace().equals("minecraft")) {
                continue;
            }
            try {
                level.setBlock(pos, b.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                BlockState st = level.getBlockState(pos);
                List<String> caps = new ArrayList<>();
                int slots = 0;
                boolean fluid = false, energy = false;
                Direction[] sides = {null, Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
                for (Direction d : sides) {
                    var h = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, d);
                    slots = Math.max(slots, h == null ? 0 : h.getSlots());
                    fluid |= level.getCapability(Capabilities.FluidHandler.BLOCK, pos, d) != null;
                    energy |= level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, d) != null;
                }
                List<String> types = new ArrayList<>();
                for (RecipeType<?> t : MachineRecipes.INSTANCE.typesFor(st)) {
                    ResourceLocation tid = BuiltInRegistries.RECIPE_TYPE.getKey(t);
                    int[] n = readable.getOrDefault(tid, new int[2]);
                    types.add(tid + "=" + n[1] + "/" + n[0]);
                }
                if (slots > 0 || fluid || !types.isEmpty()) {
                    out.append("BLOCK\t").append(id).append("\tslots=").append(slots).append(fluid ? " fluid" : "").append(energy ? " energy" : "")
                            .append('\t').append(types).append('\n');
                }
            } catch (Throwable t) {
                out.append("BLOCK\t").append(id).append("\tERROR ").append(t).append('\n');
            }
        }
        level.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        write(server, out);
        GrimStorage.LOGGER.info("[MachineSurvey] RESULT: done");
        server.halt(false);
    }

    private static void write(MinecraftServer server, StringBuilder out) {
        try {
            java.nio.file.Files.writeString(server.getServerDirectory().resolve("survey.txt"), out);
        } catch (java.io.IOException e) {
            GrimStorage.LOGGER.error("[MachineSurvey] could not write", e);
        }
    }
}
