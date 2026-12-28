package com.xtri6.grimstorage.gametest;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.xtri6.grimstorage.GrimStorage;
import com.xtri6.grimstorage.Registration;
import com.xtri6.grimstorage.block.FacingDeviceBlock;
import com.xtri6.grimstorage.block.entity.DriveBlockEntity;
import com.xtri6.grimstorage.block.entity.MachineBusBlockEntity;
import com.xtri6.grimstorage.storage.BulkKey;
import com.xtri6.grimstorage.storage.BulkKind;
import com.xtri6.grimstorage.storage.CellTier;
import com.xtri6.grimstorage.storage.CraftingPlanner;
import com.xtri6.grimstorage.storage.ItemKey;
import com.xtri6.grimstorage.storage.NetworkManager;
import com.xtri6.grimstorage.storage.Pattern;
import com.xtri6.grimstorage.storage.StorageNetwork;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Dev-only: with other mods' jars in libs-dev, puts a Machine Bus on real machines, orders things they make and waits
 * for them to arrive. Machines to try: {@code -Dgrimstorage.trial=id,id,...}. Never ships.
 */
public final class MachineTrial {
    private MachineTrial() {}

    private static final int TRIES = 3;
    private static final int TIMEOUT = 14000;

    private static final class Trial {
        final String id;
        final BlockPos controller;
        final BlockPos machine;
        final BlockPos bus;
        final Direction face;
        final List<Pattern> todo = new ArrayList<>();
        final Set<String> log = new LinkedHashSet<>();
        Pattern now;
        long before;
        int waited;
        int made;
        boolean done;
        /** A chemical ordered from the "what can it make?" list, and how much should arrive. */
        BulkKey chemical;
        long chemicalWant;

        Trial(String id, BlockPos controller) {
            this.id = id;
            this.controller = controller;
            // Oritech's machines have cores around them, so the bus goes underneath
            boolean under = id.startsWith("oritech:") || id.startsWith("powah:");
            this.face = under ? Direction.UP : Direction.NORTH;
            this.bus = under ? controller.east().north() : controller.east().above();
            this.machine = bus.relative(face);
        }
    }

    private static final List<Trial> TRIALS = new ArrayList<>();
    private static ServerLevel level;
    private static int ticks;

    public static void register(IEventBus modBus) {
        NeoForge.EVENT_BUS.addListener(MachineTrial::onStarted);
        NeoForge.EVENT_BUS.addListener(MachineTrial::onTick);
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElse(null);
    }

    private static ItemStack item(String id) {
        return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState with(BlockState st, String property, String value) {
        for (Property p : st.getProperties()) {
            if (p.getName().equals(property) && p.getValue(value).isPresent()) {
                return st.setValue(p, (Comparable) p.getValue(value).get());
            }
        }
        return st;
    }

    private static void put(BlockPos pos, String id, String... props) {
        Block b = block(id);
        if (b == null) {
            return;
        }
        BlockState st = b.defaultBlockState();
        for (int i = 0; i + 1 < props.length; i += 2) {
            st = with(st, props[i], props[i + 1]);
        }
        level.setBlockAndUpdate(pos, st);
    }

    private static void insert(BlockPos pos, ItemStack stack) {
        for (Direction d : new Direction[] {null, Direction.UP, Direction.NORTH, Direction.DOWN, Direction.EAST, Direction.SOUTH}) {
            var h = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, d);
            for (int i = 0; h != null && i < h.getSlots() && !stack.isEmpty(); i++) {
                stack = h.insertItem(i, stack, false);
            }
        }
    }

    private static void onStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        level = server.overworld();
        int n = 0;
        for (String id : System.getProperty("grimstorage.trial", "").split(",")) {
            BlockPos at = new BlockPos(8 + (n % 12) * 16, 120, 8 + (n / 12) * 16);
            n++;
            level.setChunkForced(at.getX() >> 4, at.getZ() >> 4, true);
            level.getChunk(at);
            Trial t = new Trial(id, at);
            TRIALS.add(t);
            String[] parts = id.split("\\+");
            if (block(parts[0]) == null) {
                t.log.add("not in this game");
                t.done = true;
                continue;
            }
            for (BlockPos p : BlockPos.betweenClosed(at.offset(-4, -3, -4), at.offset(4, -3, 4))) {
                level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
            }
            put(t.machine, parts[0], "facing", "north");
            setUp(t, parts);
            level.setBlockAndUpdate(at, Registration.CONTROLLER.get().defaultBlockState());
            level.setBlockAndUpdate(at.west(), Registration.DRIVE.get().defaultBlockState());
            level.setBlockAndUpdate(at.east(), Registration.CABLE.get().defaultBlockState());
            level.setBlockAndUpdate(t.bus, Registration.MACHINE_BUS.get().defaultBlockState().setValue(FacingDeviceBlock.All.FACING, t.face));
            DriveBlockEntity d = (DriveBlockEntity) level.getBlockEntity(at.west());
            d.cells().setStackInSlot(0, new ItemStack(Registration.CELLS.get(CellTier.NETHERITE).get()));
            int s = 1;
            for (BulkKind k : new BulkKind[] {BulkKind.ENERGY, BulkKind.FLUID, BulkKind.CHEMICAL}) {
                d.cells().setStackInSlot(s++, new ItemStack(Registration.BULK_CELLS.get(k).get(CellTier.NETHERITE).get()));
            }
        }
        NetworkManager.markDirty();
    }

    /** What a player would set up around the machine. */
    private static void setUp(Trial t, String[] parts) {
        String ns = parts[0].substring(0, parts[0].indexOf(':'));
        for (int i = 1; i < parts.length; i++) {
            insert(t.machine, item(parts[i]));
        }
        switch (ns) {
            case "enderio" -> {
                insert(t.machine, item("enderio:octadic_capacitor"));
                insert(t.machine, new ItemStack(net.minecraft.world.item.Items.DIAMOND_AXE));
                insert(t.machine, new ItemStack(net.minecraft.world.item.Items.SHEARS));
            }
            case "powah" -> {
                put(t.machine.above(3), "powah:energy_cell_creative");
                put(t.machine.above(2), "powah:energizing_rod_nitro", "facing", "up");
            }
            case "create", "createaddition" -> {
                put(t.machine.above(2), parts[0].endsWith("depot") || parts.length > 1 && parts[1].equals("press") ? "create:mechanical_press" : "create:mechanical_mixer", "facing", "north");
                if (parts[0].endsWith("basin") || parts[0].endsWith("depot")) {
                    boolean mixer = level.getBlockState(t.machine.above(2)).is(block("create:mechanical_mixer"));
                    // a large cogwheel doubles the motor's speed: the mixer needs 30
                    put(mixer ? t.machine.above(2).east().south() : t.machine.above(2).south(), mixer ? "create:large_cogwheel" : "create:creative_motor", mixer ? "axis" : "facing", mixer ? "y" : "north");
                    if (mixer) {
                        put(t.machine.above(2).east().south().above(), "create:creative_motor", "facing", "down");
                    }
                } else {
                    level.setBlockAndUpdate(t.machine.above(2), Blocks.AIR.defaultBlockState());
                    put(t.machine.below(), "create:creative_motor", "facing", "up");
                    put(t.machine.north(), "create:creative_motor", "facing", "south");
                }
                if (parts.length > 1 && parts[parts.length - 1].equals("heat")) {
                    put(t.machine.below(), "create:blaze_burner", "blaze", "kindled");
                }
            }
            case "farmersdelight" -> level.setBlockAndUpdate(t.machine.below(), Blocks.MAGMA_BLOCK.defaultBlockState());
            case "modern_industrialization", "extended_industrialization" -> put(t.machine.above(), "modern_industrialization:creative_storage_unit");
            case "ae2", "extendedae" -> put(t.machine.above(), "ae2:creative_energy_cell");
            case "oritech" -> {
                Object be = level.getBlockEntity(t.machine);
                try {
                    var cores = be.getClass().getMethod("getCorePositions");
                    @SuppressWarnings("unchecked")
                    List<net.minecraft.core.Vec3i> list = (List<net.minecraft.core.Vec3i>) cores.invoke(be);
                    BlockState st = level.getBlockState(t.machine);
                    for (net.minecraft.core.Vec3i v : list) {
                        // cores all around: whichever way the machine turns its layout
                        for (int turn = 0; turn < 4; turn++) {
                            int x = turn == 0 ? v.getX() : turn == 1 ? -v.getZ() : turn == 2 ? -v.getX() : v.getZ();
                            int z = turn == 0 ? v.getZ() : turn == 1 ? v.getX() : turn == 2 ? -v.getZ() : -v.getX();
                            BlockPos p = t.machine.offset(x, v.getY(), z);
                            if (!p.equals(t.bus) && level.getBlockState(p).isAir()) {
                                put(p, "oritech:machine_core_1");
                            }
                        }
                    }
                    be.getClass().getMethod("initMultiblock", BlockState.class).invoke(be, st);
                    t.log.add("cores=" + list + " state=" + level.getBlockState(t.machine));
                } catch (ReflectiveOperationException e) {
                    t.log.add("no multiblock: " + e);
                }
            }
            default -> {}
        }
    }

    private static void onTick(ServerTickEvent.Post event) {
        if (level == null || TRIALS.isEmpty()) {
            return;
        }
        ticks++;
        if (ticks == 40) {
            event.getServer().tickRateManager().requestGameToSprint(1_000_000);
        }
        if (ticks < 80) {
            return;
        }
        if (ticks == 80) {
            // the terminal's old way of sorting (names looked up for every comparison) against names looked up once
            List<ItemStack> items = new ArrayList<>(BuiltInRegistries.ITEM.stream().map(ItemStack::new).filter(s -> !s.isEmpty()).toList());
            java.util.Collections.shuffle(items, new java.util.Random(1));
            for (int i = 0; i < 4; i++) {
                List<ItemStack> a = new ArrayList<>(items);
                long t0 = System.nanoTime();
                a.sort(java.util.Comparator.comparing(s -> s.getHoverName().getString()));
                long t1 = System.nanoTime();
                record Named(String name, ItemStack stack) {}
                List<Named> named = new ArrayList<>();
                items.forEach(s -> named.add(new Named(s.getHoverName().getString(), s)));
                long t2 = System.nanoTime();
                named.sort(java.util.Comparator.comparing(Named::name));
                GrimStorage.LOGGER.info("[MachineTrial] sorting {} items: names each time {} ms, names once {} ms + {} ms the first time", items.size(),
                        (t1 - t0) / 1e6, (System.nanoTime() - t2) / 1e6, (t2 - t1) / 1e6);
            }
        }
        if (ticks == 80 || ticks == 81) {
            long at = System.nanoTime();
            TRIALS.forEach(t -> {
                StorageNetwork n = NetworkManager.get(level, t.controller);
                if (n != null) {
                    n.rebuild(level);
                }
            });
            GrimStorage.LOGGER.info("[MachineTrial] rebuilding all {} networks took {} ms", TRIALS.size(), (System.nanoTime() - at) / 1_000_000);
        }
        boolean all = true;
        for (Trial t : TRIALS) {
            if (!t.done) {
                try {
                    tick(t);
                } catch (Throwable e) {
                    GrimStorage.LOGGER.error("trial {} failed", t.id, e);
                    t.log.add("error " + e);
                    t.done = true;
                }
            }
            all &= t.done;
        }
        if (all) {
            StringBuilder out = new StringBuilder();
            for (Trial t : TRIALS) {
                out.append(t.made > 0 ? "OK   " : "FAIL ").append(t.id).append(" made ").append(t.made).append(" | ").append(String.join(" | ", t.log)).append('\n');
            }
            try {
                java.nio.file.Files.writeString(event.getServer().getServerDirectory().resolve("trial.txt"), out);
            } catch (java.io.IOException e) {
                GrimStorage.LOGGER.error("[MachineTrial] could not write", e);
            }
            GrimStorage.LOGGER.info("[MachineTrial] RESULT: done");
            TRIALS.clear();
            event.getServer().halt(false);
        }
    }

    private static void tick(Trial t) {
        StorageNetwork net = NetworkManager.get(level, t.controller);
        if (net == null || !(level.getBlockEntity(t.bus) instanceof MachineBusBlockEntity bus)) {
            if (++t.waited > 1200) {
                t.log.add("no network");
                t.done = true;
            }
            return;
        }
        if (t.chemical != null) {
            boolean there = net.countBulk(t.chemical) >= t.chemicalWant && net.jobs().isEmpty();
            if (there || ++t.waited >= TIMEOUT) {
                t.made = there ? 1 : 0;
                t.log.add("has " + net.countBulk(t.chemical) + " of " + t.chemicalWant + " " + t.chemical.name().getString() + ", jobs left " + net.jobs().size()
                        + ", raw iron left " + net.count(ItemKey.of(item("minecraft:raw_iron"))));
                t.done = true;
            }
            return;
        }
        if (t.now == null && t.todo.isEmpty()) {
            if (t.waited++ < 160) {
                if (t.waited == 80 && t.id.startsWith("mek")) {
                    // by now the bus has opened the machine's side
                    String[] parts = t.id.split("\\+");
                    for (int i = 1; i < parts.length; i++) {
                        insert(t.machine, item(parts[i]));
                    }
                }
                return;
            }
            t.waited = 0;
            net.insertBulk(BulkKey.flat(BulkKind.ENERGY), 1_000_000_000, false);
            net.insert(ItemKey.of(item("minecraft:coal")), 64, false);
            net.insert(ItemKey.of(item("minecraft:blaze_powder")), 16, false);
            List<Pattern> all = bus.learnedPatterns();
            List<Pattern> can = all.stream().filter(p -> !p.outputs().isEmpty()).toList();
            t.log.add(all.size() + " recipes, " + can.size() + " make items, " + can.stream().filter(p -> !p.bulkInputs().isEmpty()).count() + " take fluids");
            // "what can it make?": every recipe has to turn up under each thing it takes
            Set<com.xtri6.grimstorage.storage.ItemKey> asked = new LinkedHashSet<>();
            all.forEach(p -> asked.addAll(p.inputs().keySet()));
            int lost = 0;
            long slowest = 0;
            for (com.xtri6.grimstorage.storage.ItemKey k : asked) {
                long t0 = System.nanoTime();
                var uses = com.xtri6.grimstorage.storage.ItemUses.find(net, k);
                slowest = Math.max(slowest, System.nanoTime() - t0);
                for (Pattern p : all) {
                    if (p.inputs().containsKey(k) && uses.stream().noneMatch(u -> u.root().sameRecipe(p))) {
                        lost++;
                    }
                }
            }
            var raw = com.xtri6.grimstorage.storage.ItemUses.find(net, ItemKey.of(item("minecraft:raw_iron")));
            t.log.add("uses: " + asked.size() + " items asked, " + lost + " recipes not listed, slowest " + slowest / 1_000_000 + " ms, raw iron -> "
                    + raw.stream().map(u -> u.perRun() + ":" + u.pattern().primaryAmount() + "x "
                    + (u.pattern().bulkInputs().isEmpty() ? "" : u.pattern().bulkInputs() + " ") + com.xtri6.grimstorage.storage.ItemUses.target(u.pattern()).stack().getHoverName().getString()).toList());
            Set<Pattern> pick = new LinkedHashSet<>();
            // one with a fluid, one with the most ingredients, and one from the middle
            can.stream().filter(p -> !p.bulkInputs().isEmpty()).findFirst().ifPresent(pick::add);
            can.stream().max(java.util.Comparator.comparingInt(p -> p.inputs().size())).ifPresent(pick::add);
            if (!can.isEmpty()) {
                pick.add(can.get(can.size() / 2));
                pick.add(can.get(0));
            }
            pick.stream().limit(TRIES).forEach(t.todo::add);
            if (t.todo.isEmpty() && !raw.isEmpty() && raw.get(0).pattern().primaryKey() instanceof BulkKey b) {
                var use = raw.stream().filter(u -> !u.pattern().bulkInputs().isEmpty()).findFirst().orElse(raw.get(0));
                ItemKey iron = ItemKey.of(item("minecraft:raw_iron"));
                net.insert(iron, use.perRun() * 3, false);
                use.pattern().bulkInputs().forEach((k, c) -> net.insertBulk(k, c * 5, false));
                long runs = com.xtri6.grimstorage.storage.ItemUses.most(net, use, iron);
                CraftingPlanner.Plan plan = CraftingPlanner.plan(net, use.pattern(), runs);
                t.chemical = b;
                t.chemicalWant = net.countBulk(b) + runs * use.pattern().primaryAmount();
                net.start(plan, com.xtri6.grimstorage.storage.ItemUses.target(use.pattern()), runs * use.pattern().primaryAmount(), "test");
                raw.forEach(u -> {
                    CraftingPlanner.Plan one = CraftingPlanner.plan(net, u.pattern(), 1);
                    t.log.add("in " + u.pattern().inputs() + " bulk " + u.pattern().bulkInputs().entrySet().stream().map(e -> e.getValue() + " "
                            + e.getKey().name().getString()).toList() + " one run ok " + one.ok() + " missing " + one.missing() + " "
                            + one.missingBulk().values() + " loop " + one.loop() + " free " + com.xtri6.grimstorage.storage.ItemUses.free(net, iron));
                });
                t.log.add("ordered " + runs + " runs, plan ok " + plan.ok() + " jobs " + net.jobs().size());
                return;
            }
            if (t.todo.isEmpty()) {
                t.done = true;
            }
            return;
        }
        if (t.now == null) {
            t.now = t.todo.remove(0);
            t.waited = 0;
            t.now.inputs().forEach((k, c) -> net.insert(k, c * 2, false));
            t.now.bulkInputs().forEach((k, c) -> net.insertBulk(k, c * 3 + 8000, false));
            ItemKey out = t.now.primary();
            t.before = net.count(out);
            CraftingPlanner.Plan plan = net.request(out, t.now.outputCount(out) * 2, "test");
            if (!plan.ok()) {
                t.log.add("could not plan " + out.item() + " missing " + plan.missing());
                t.now = null;
                t.done = t.todo.isEmpty();
            }
            return;
        }
        ItemKey out = t.now.primary();
        boolean ok = net.count(out) >= t.before + t.now.outputCount(out) * 2 && net.jobs().isEmpty();
        if (!ok && ++t.waited < TIMEOUT) {
            return;
        }
        String what = t.now.outputCount(out) * 2 + "x " + out.item() + " from " + t.now.inputs().entrySet().stream()
                .map(e -> e.getValue() + " " + e.getKey().item()).toList() + (t.now.bulkInputs().isEmpty() ? "" : " + " + t.now.bulkInputs().entrySet().stream().map(e -> e.getValue() + " " + e.getKey().name().getString()).toList());
        if (ok) {
            t.made++;
            t.log.add("made " + what);
        } else {
            StringBuilder in = new StringBuilder();
            var h = level.getCapability(Capabilities.ItemHandler.BLOCK, t.machine, null);
            h = h != null ? h : level.getCapability(Capabilities.ItemHandler.BLOCK, t.machine, Direction.SOUTH);
            for (int i = 0; h != null && i < h.getSlots(); i++) {
                in.append(i).append('=').append(h.getStackInSlot(i)).append(' ');
            }
            for (Direction d : Direction.values()) {
                var fh = level.getCapability(Capabilities.FluidHandler.BLOCK, t.machine, d);
                for (int i = 0; fh != null && i < fh.getTanks(); i++) {
                    in.append(d).append(" tank ").append(fh.getFluidInTank(i)).append('/').append(fh.getTankCapacity(i)).append(' ');
                }
                var ih = level.getCapability(Capabilities.ItemHandler.BLOCK, t.machine, d);
                for (int i = 0; ih != null && i < Math.min(4, ih.getSlots()); i++) {
                    in.append(d).append(i).append('=').append(ih.getStackInSlot(i)).append(' ');
                }
            }
            t.log.add("STUCK " + what + " got " + (net.count(out) - t.before) + " job " + (net.jobs().isEmpty() ? "none"
                    : net.jobs().get(0).status().getString()) + " machine [" + in + "]");
            t.todo.clear();
        }
        t.now = null;
        t.done = t.todo.isEmpty();
    }
}
