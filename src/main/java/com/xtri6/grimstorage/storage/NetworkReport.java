package com.xtri6.grimstorage.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.entity.BlockEntity;

/** The text behind {@code /grimstorage debug}. */
final class NetworkReport {
    private NetworkReport() {}

    /** Everything about this network worth seeing when something doesn't work, as plain text lines. */
    static List<String> of(StorageNetwork net) {
        List<String> out = new ArrayList<>();
        BlockPos c = net.controller().getBlockPos();
        out.add("Controller: " + net.controller().getLevel().dimension().location() + " " + c.getX() + " " + c.getY() + " " + c.getZ());
        out.add("Working: " + net.isActive() + (net.problem().getString().isEmpty() ? "" : "  problem: " + net.problem().getString()));
        out.add("Owner: " + (net.controller().owner() == null ? "nobody (open)" : net.controller().ownerName()) + "  open to all: " + net.controller().isOpen()
                + "  trusted: " + net.controller().trusted().values());
        // blocks by type
        Map<String, Integer> blocks = new java.util.TreeMap<>();
        for (GlobalPos p : net.members) {
            ServerLevel l = net.server() == null ? null : net.server().getLevel(p.dimension());
            String id = l == null || !l.isLoaded(p.pos()) ? "(not loaded)"
                    : BuiltInRegistries.BLOCK.getKey(l.getBlockState(p.pos()).getBlock()).toString();
            blocks.merge(id, 1, Integer::sum);
        }
        out.add("Blocks: " + net.members.size() + "  " + blocks);
        long[] st = net.stats();
        out.add("Items: " + st[0] + " / " + st[1] + " in " + st[2] + " cells (+" + st[3] + " in singularity cells), "
                + net.contents().size() + " types");
        for (BulkKind k : BulkKind.values()) {
            long[] b = net.bulkStats(k);
            if (b[1] > 0) {
                out.add("  " + k.id() + ": " + b[0] + " / " + b[1] + "  " + net.bulkContents(k).size() + " types");
            }
        }
        out.add("Waiting for room (overflow): " + net.overflow.stream().mapToInt(ItemStack::getCount).sum() + " items");
        out.add("Soul Assemblers: " + net.assemblers.size() + "  (" + String.format(java.util.Locale.ROOT, "%.1f", net.craftsPerSecond()) + " crafts a second)");
        out.add("Chest Links: " + net.links.size());
        for (com.xtri6.grimstorage.block.entity.ChestLinkBlockEntity l : net.links) {
            out.add("  " + l.getBlockPos().toShortString() + "  mode " + l.mode() + (l.fillFirst() ? "  fills first" : ""));
        }
        out.add("Wireless buses: " + net.wirelessBuses() + ", " + com.xtri6.grimstorage.BalanceConfig.wirelessBusEnergy() + " FE a tick each"
                + (net.wirelessPowered() ? "" : "  NOT ENOUGH POWER"));
        out.add("Machine links: " + net.processors.size());
        for (MachineLink m : net.processors) {
            String where = m instanceof BlockEntity be ? be.getBlockPos().toShortString() : "?";
            Component name = m.machineName();
            out.add("  " + where + "  " + m.getClass().getSimpleName() + " -> " + (name == null ? "nothing" : name.getString())
                    + "  cards " + m.cards().size() + "  learned " + m.learnedCount());
            // what each machine makes, so a report shows whether a recipe (say obsidian dust) was learned at all
            int shown = 0;
            for (Pattern p : m.learnedPatterns()) {
                if (shown++ >= 120) {
                    out.add("    ...");
                    break;
                }
                out.add("    " + p.inputs().keySet().stream().map(k -> k.stack().getHoverName().getString()).toList()
                        + " -> " + p.outputs().keySet().stream().map(k -> k.stack().getHoverName().getString()).toList()
                        + (p.bulkOutputs().isEmpty() ? "" : " " + p.bulkOutputs().keySet()));
            }
        }
        // dust and grit recipes in the world, by recipe type: shows which type a machine would need to read
        out.add("Dust and grit recipes in this world (by recipe type, up to 4 samples each):");
        try {
            Map<String, List<String>> byType = new java.util.TreeMap<>();
            Map<String, Integer> counts = new java.util.TreeMap<>();
            for (RecipeHolder<?> h : net.controller().getLevel().getRecipeManager().getRecipes()) {
                ItemStack r = h.value().getResultItem(net.controller().getLevel().registryAccess());
                String name = r.getHoverName().getString();
                if (r.isEmpty() || !(name.toLowerCase(java.util.Locale.ROOT).contains("dust") || name.toLowerCase(java.util.Locale.ROOT).contains("grit"))) {
                    continue;
                }
                String type = BuiltInRegistries.RECIPE_TYPE.getKey(h.value().getType()) + "";
                counts.merge(type, 1, Integer::sum);
                List<String> samples = byType.computeIfAbsent(type, k -> new ArrayList<>());
                if (samples.size() < 4) {
                    samples.add(h.id() + " -> " + name);
                }
            }
            for (Map.Entry<String, Integer> e : counts.entrySet()) {
                out.add("  " + e.getKey() + ": " + e.getValue() + " recipes, e.g. " + byType.get(e.getKey()));
            }
        } catch (RuntimeException e) {
            out.add("  (could not read: " + e + ")");
        }
        int itemPatterns = 0;
        for (List<Pattern> l : net.recipes.items().values()) {
            itemPatterns += l.size();
        }
        out.add("Craftable: " + net.recipes.items().size() + " items (" + itemPatterns + " ways), " + net.recipes.bulk().size() + " fluids/chemicals");
        out.add("Jobs: " + net.jobs().size() + " (limit " + com.xtri6.grimstorage.ServerConfig.maxJobs() + ", "
                + com.xtri6.grimstorage.ServerConfig.maxJobsPerPlayer() + " a player)");
        for (CraftingJob j : net.jobs()) {
            out.add("  " + j.amount() + "x " + j.target() + "  for " + j.source() + "  priority " + j.priority() + (j.paused() ? "  PAUSED" : "")
                    + "  " + Math.round(j.progress() * 100) + "%  status: " + j.status().getString());
            for (CraftingJob.StepState s : j.steps()) {
                Pattern p = s.pattern();
                String what = p == null ? "(recipe not found since the restart)"
                        : (p.kind() == Pattern.Kind.CRAFTING ? "craft " : "machine ") + p.inputs() + (p.bulkInputs().isEmpty() ? "" : " + " + bulkNames(p.bulkInputs()))
                        + " -> " + (p.primaryKey() instanceof BulkKey b ? b.name().getString() : p.primaryKey().toString())
                        + (p.swaps().isEmpty() ? "" : "  using " + p.swaps());
                out.add("    " + s.finished() + "/" + s.total() + " done, " + s.inMachines() + " in machines: " + what);
            }
        }
        return out;
    }

    private static String bulkNames(Map<BulkKey, Long> m) {
        StringBuilder sb = new StringBuilder("{");
        m.forEach((k, v) -> sb.append(sb.length() > 1 ? ", " : "").append(k.name().getString()).append('=').append(v));
        return sb.append('}').toString();
    }
}
