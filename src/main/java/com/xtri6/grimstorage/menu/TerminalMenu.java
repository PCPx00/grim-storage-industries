package com.xtri6.grimstorage.menu;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.Registration;
import com.xtri6.grimstorage.compat.Compat;
import com.xtri6.grimstorage.net.Payloads;
import com.xtri6.grimstorage.storage.BulkKey;
import com.xtri6.grimstorage.storage.BulkKind;
import com.xtri6.grimstorage.storage.NetworkFluidHandler;
import com.xtri6.grimstorage.storage.CellStorage;
import com.xtri6.grimstorage.storage.CraftingPlanner;
import com.xtri6.grimstorage.storage.ItemKey;
import com.xtri6.grimstorage.storage.StorageNetwork;
import com.xtri6.grimstorage.storage.Experience;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import com.xtri6.grimstorage.util.Fmt;

import net.minecraft.ChatFormatting;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidActionResult;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.wrapper.PlayerMainInvWrapper;
import net.neoforged.neoforge.network.PacketDistributor;

/** The terminal: browse, take, store and order crafts. Block and wireless terminals share this menu. */
public class TerminalMenu extends GrimMenu {
    /** Limits on the crafting jobs list, so a long job list can't make one oversized packet. */
    private static final int MAX_JOBS = 64;
    private static final int MAX_JOB_STEPS = 256;
    public static final int EXTRACT_STACK = 0;
    public static final int EXTRACT_HALF = 1;
    public static final int EXTRACT_TO_INVENTORY = 2;
    public static final int INSERT_ALL = 3;
    public static final int INSERT_ONE = 4;
    public static final int EXTRACT_ONE = 5;

    /** {@code learned}: craftable only through recipes a Machine Bus learned (listed in the Craftable tab, not everywhere). */
    public record Entry(ItemKey key, long count, boolean craftable, boolean learned, long added) {
        public Entry(ItemKey key, long count, boolean craftable, boolean learned) {
            this(key, count, craftable, learned, 0);
        }
    }

    /** A stored fluid / chemical / energy / Source amount, for the terminal's resource tabs. */
    public record BulkEntry(BulkKey key, long amount) {}

    /** Where the built-in crafting grid sits in the screen. */
    public static final int GRID_X = 196;
    public static final int GRID_Y = 30;
    public static final int RESULT_X = 214;
    public static final int RESULT_Y = 114;

    @Nullable
    private final Supplier<StorageNetwork> network;
    private final Predicate<Player> valid;
    private final Player player;
    private long sentVersion = -2;
    private long sentEpoch = -2;
    private int sinceSend;
    private final TerminalSync.Sender sync = new TerminalSync.Sender();
    /** Client: puts the server's updates together (see {@link Payloads.TerminalPart}). */
    public final TerminalSync.Receiver clientSync = new TerminalSync.Receiver();

    /** Client copy of the network contents, filled by {@link Payloads.TerminalContents}. */
    public List<Entry> clientEntries = List.of();
    public boolean clientOnline;
    public int clientRevision;
    public long clientUsed;
    public long clientCapacity;
    public List<BulkEntry> clientBulk = List.of();
    /** used, capacity for each {@link BulkKind}, in order. */
    public long[] clientBulkStats = new long[BulkKind.values().length * 2];
    /** Client copy of a machine on the network (or several of the same) and what it makes. */
    public record Machine(ItemStack icon, net.minecraft.network.chat.Component name, int count, List<net.minecraft.core.BlockPos> where,
                          java.util.Set<ItemKey> items, java.util.Set<BulkKey> bulk) {
        /** Tells machines apart between updates. */
        public String id() {
            return icon.getItem() + "@" + (where.isEmpty() ? "" : where.get(0).toShortString());
        }
    }

    /** Client copy of the network's machines, filled by {@link Payloads.TerminalMachines}. */
    public List<Machine> clientMachines = List.of();
    /** Client: numbers of the items whose every ingredient is stored or can be made; null until the server said. */
    @Nullable
    public java.util.BitSet clientCanMake;
    @Nullable
    private java.util.BitSet sentCanMake;

    /** Client, once {@link #clientCanMake} is there. */
    public boolean clientCan(net.minecraft.world.item.Item item) {
        return clientCanMake != null && clientCanMake.get(net.minecraft.core.registries.BuiltInRegistries.ITEM.getId(item));
    }

    /** Server: what can be made right now, or null if the client already knows. */
    @Nullable
    public java.util.BitSet canMake() {
        StorageNetwork net = net();
        java.util.BitSet now = net == null ? new java.util.BitSet() : net.canMake();
        if (now.equals(sentCanMake)) {
            return null;
        }
        sentCanMake = now;
        return now;
    }
    /** Client copy of the running crafting jobs, filled by {@link Payloads.TerminalJobs}. */
    public List<Payloads.JobView> clientJobs = List.of();
    /** The last craft preview the server sent. */
    @Nullable
    public Payloads.Preview clientPreview;
    /** The last answer to "what can this make?". */
    @Nullable
    public Payloads.Uses clientUses;
    /** Server: the item and recipes of the last {@link Payloads.Uses} sent. */
    @Nullable
    private ItemKey usesKey;
    private List<com.xtri6.grimstorage.storage.ItemUses.Use> usesSent = List.of();
    private int usesList;
    /** Most recipes one answer lists. */
    private static final int MAX_USES = 200;
    /** The recipe last filled in from a recipe viewer: what each grid slot takes. Null when there is none. */
    @Nullable
    public List<List<ItemStack>> clientWanted;
    private int sinceJobs;
    private boolean machinesSent;
    private boolean sentJobs;

    private final TransientCraftingContainer craftGrid = new TransientCraftingContainer(this, 3, 3);
    private final ResultContainer craftResult = new ResultContainer();
    /** Server: the recipe the grid makes right now. */
    @Nullable
    private RecipeHolder<CraftingRecipe> gridRecipe;
    public final int gridStart;
    public final int resultIndex;
    private int shiftCrafted;

    public TerminalMenu(int id, Inventory inv, @Nullable Supplier<StorageNetwork> network, Predicate<Player> valid) {
        super(Registration.TERMINAL_MENU.get(), id);
        this.network = network;
        this.valid = valid;
        this.player = inv.player;
        addPlayerInventory(inv, 8, 140);
        gridStart = slots.size();
        for (int i = 0; i < 9; i++) {
            addSlot(new Slot(craftGrid, i, GRID_X + (i % 3) * 18, GRID_Y + (i / 3) * 18));
        }
        resultIndex = slots.size();
        addSlot(new RefillingResultSlot(inv.player, RESULT_X, RESULT_Y));
    }

    /** The crafting output: after each craft, any grid slot that ran out is refilled from the network. */
    private final class RefillingResultSlot extends ResultSlot {
        RefillingResultSlot(Player player, int x, int y) {
            super(player, craftGrid, craftResult, 0, x, y);
        }

        /**
         * Uses up one of everything in the grid. The game's own slot looks the recipe up again to see what is handed
         * back (an empty bucket), and would find the first one instead of the one that was picked.
         */
        private void take(Player p, ItemStack stack) {
            RecipeHolder<CraftingRecipe> recipe = gridRecipe;
            if (recipe == null || p.level().isClientSide) {
                super.onTake(p, stack);
                return;
            }
            checkTakeAchievements(stack);
            CraftingInput.Positioned placed = craftGrid.asPositionedCraftInput();
            CraftingInput input = placed.input();
            net.neoforged.neoforge.common.CommonHooks.setCraftingPlayer(p);
            List<ItemStack> back = recipe.value().getRemainingItems(input);
            net.neoforged.neoforge.common.CommonHooks.setCraftingPlayer(null);
            for (int y = 0; y < input.height(); y++) {
                for (int x = 0; x < input.width(); x++) {
                    int slot = x + placed.left() + (y + placed.top()) * 3;
                    if (!craftGrid.getItem(slot).isEmpty()) {
                        craftGrid.removeItem(slot, 1);
                    }
                    ItemStack rest = back.get(x + y * input.width());
                    ItemStack there = craftGrid.getItem(slot);
                    if (rest.isEmpty()) {
                        continue;
                    }
                    if (there.isEmpty()) {
                        craftGrid.setItem(slot, rest);
                    } else if (ItemStack.isSameItemSameComponents(there, rest)) {
                        rest.grow(there.getCount());
                        craftGrid.setItem(slot, rest);
                    } else if (!p.getInventory().add(rest)) {
                        p.drop(rest, false);
                    }
                }
            }
        }

        @Override
        public void onTake(Player p, ItemStack stack) {
            ItemStack[] before = new ItemStack[9];
            for (int i = 0; i < 9; i++) {
                before[i] = craftGrid.getItem(i).copy();
            }
            take(p, stack);
            StorageNetwork net = net();
            if (net == null) {
                return;
            }
            for (int i = 0; i < 9; i++) {
                ItemKey key = ItemKey.of(before[i]);
                if (key != null && craftGrid.getItem(i).isEmpty() && net.extract(key, 1, false) == 1) {
                    craftGrid.setItem(i, key.toStack(1));
                }
            }
        }
    }

    /** The next or previous thing the items in the grid can make. */
    @Override
    public boolean clickMenuButton(Player p, int id) {
        if (id != GridRecipes.NEXT && id != GridRecipes.BACK) {
            return super.clickMenuButton(p, id);
        }
        if (p instanceof ServerPlayer && GridRecipes.swap(p, craftGrid.asCraftInput(), craftResult.getItem(0), id == GridRecipes.BACK)) {
            slotsChanged(craftGrid);
        }
        return true;
    }

    /** A recipe was picked in a recipe viewer: the grid makes that one, even if its items also make something else. */
    public void prefer(ServerPlayer sp, net.minecraft.resources.ResourceLocation recipe) {
        GridRecipes.prefer(sp, recipe);
        slotsChanged(craftGrid);
    }

    @Override
    public void slotsChanged(Container container) {
        super.slotsChanged(container);
        if (container == craftGrid && player instanceof ServerPlayer sp) {
            CraftingInput input = craftGrid.asCraftInput();
            Level level = sp.level();
            ItemStack out = ItemStack.EMPTY;
            GridRecipes.Match match = GridRecipes.pick(sp, input);
            gridRecipe = match == null ? null : match.recipe();
            if (match != null && craftResult.setRecipeUsed(level, sp, match.recipe())) {
                out = match.result();
            }
            craftResult.setItem(0, out);
            setRemoteSlot(resultIndex, out);
            sp.connection.send(new ClientboundContainerSetSlotPacket(containerId, incrementStateId(), resultIndex, out));
        }
    }

    @Override
    public void clicked(int slotId, int button, ClickType type, Player p) {
        if (slotId == resultIndex && type == ClickType.QUICK_MOVE) {
            shiftCrafted = 0;
        }
        super.clicked(slotId, button, type, p);
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot.container != craftResult && super.canTakeItemForPickAll(stack, slot);
    }

    /** Server: sends everything in the crafting grid back into the network (or your inventory if it is full). */
    public void clearGrid(ServerPlayer sp) {
        StorageNetwork net = net();
        for (int i = 0; i < 9; i++) {
            ItemStack s = craftGrid.removeItemNoUpdate(i);
            if (s.isEmpty()) {
                continue;
            }
            if (net != null) {
                long in = net.insert(s, false);
                s.shrink((int) in);
            }
            if (!s.isEmpty()) {
                sp.getInventory().placeItemBackInInventory(s);
            }
        }
        slotsChanged(craftGrid);
        broadcastChanges();
    }

    /**
     * Fills the crafting grid for a recipe (JEI's + button): whatever is in the grid goes back first, then each
     * slot takes the first of its options the network has, or else one from the player's inventory. Slots with
     * nothing available stay empty.
     */
    public void fillGrid(ServerPlayer sp, List<List<ItemStack>> options) {
        fillGrid(sp, options, false);
    }

    /** With {@code topUp}, leaves the grid as it is and only fills empty slots, from the network alone. */
    public void fillGrid(ServerPlayer sp, List<List<ItemStack>> options, boolean topUp) {
        if (!topUp) {
            clearGrid(sp);
        }
        StorageNetwork net = net();
        for (int i = 0; i < Math.min(9, options.size()); i++) {
            if (!craftGrid.getItem(i).isEmpty()) {
                continue;
            }
            for (ItemStack want : options.get(i)) {
                ItemKey key = ItemKey.of(want);
                if (key == null) {
                    continue;
                }
                if (net != null && net.extract(key, 1, false) == 1) {
                    craftGrid.setItem(i, key.toStack(1));
                    break;
                }
                int slot = topUp ? -1 : findInInventory(sp, want);
                if (slot >= 0) {
                    craftGrid.setItem(i, sp.getInventory().removeItem(slot, 1));
                    break;
                }
            }
        }
        slotsChanged(craftGrid);
        broadcastChanges();
    }

    private static int findInInventory(ServerPlayer sp, ItemStack want) {
        Inventory inv = sp.getInventory();
        for (int i = 0; i < inv.items.size(); i++) {
            if (ItemStack.isSameItemSameComponents(inv.items.get(i), want)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Writes the recipe in the crafting grid onto a Recipe Card in the player's inventory (a blank one first),
     * so a card can be made from items in the network without taking them out.
     */
    public boolean writeCard(ServerPlayer sp) {
        Level level = sp.level();
        List<ItemStack> grid = new ArrayList<>(9);
        boolean any = false;
        for (int i = 0; i < 9; i++) {
            ItemStack s = craftGrid.getItem(i);
            grid.add(s.isEmpty() ? ItemStack.EMPTY : s.copyWithCount(1));
            any |= !s.isEmpty();
        }
        if (!any) {
            return false;
        }
        CraftingInput input = CraftingInput.of(3, 3, grid);
        GridRecipes.Match match = GridRecipes.pick(sp, input);
        if (match == null) {
            sp.displayClientMessage(Component.translatable("gui.grimstorage.write_card.no_recipe").withStyle(ChatFormatting.RED), true);
            return false;
        }
        ItemStack result = match.result();
        Inventory inv = sp.getInventory();
        int target = -1;
        for (int pass = 0; pass < 2 && target < 0; pass++) {
            for (int i = 0; i < inv.items.size(); i++) {
                ItemStack st = inv.items.get(i);
                if (st.is(Registration.RECIPE_CARD.get()) && (pass == 1 || !st.has(Registration.RECIPE_CARD_DATA.get()))) {
                    target = i;
                    break;
                }
            }
        }
        if (target < 0) {
            sp.displayClientMessage(Component.translatable("gui.grimstorage.write_card.no_card").withStyle(ChatFormatting.RED), true);
            return false;
        }
        ItemStack card = inv.items.get(target);
        if (card.getCount() > 1) {
            // one card off the stack gets the recipe
            card.shrink(1);
            ItemStack one = new ItemStack(Registration.RECIPE_CARD.get());
            one.set(Registration.RECIPE_CARD_DATA.get(), new com.xtri6.grimstorage.item.CardData.Recipe(grid, result));
            if (!inv.add(one)) {
                sp.drop(one, false);
            }
        } else {
            card.set(Registration.RECIPE_CARD_DATA.get(), new com.xtri6.grimstorage.item.CardData.Recipe(grid, result));
        }
        sp.displayClientMessage(Component.translatable("gui.grimstorage.write_card.done", result.getHoverName()).withStyle(ChatFormatting.AQUA), true);
        level.playSound(null, sp.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 0.8f, 1.2f);
        return true;
    }

    @Override
    public void removed(Player p) {
        super.removed(p);
        if (p instanceof ServerPlayer sp) {
            boolean gone = !sp.isAlive() || sp.hasDisconnected();
            StorageNetwork net = net();
            for (int i = 0; i < 9; i++) {
                ItemStack s = craftGrid.removeItemNoUpdate(i);
                if (s.isEmpty()) {
                    continue;
                }
                if (net != null) {
                    s.shrink((int) net.insert(s, false));
                }
                if (!s.isEmpty()) {
                    if (gone) {
                        sp.drop(s, false);
                    } else {
                        sp.getInventory().placeItemBackInInventory(s);
                    }
                }
            }
        }
    }

    public static TerminalMenu client(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        return new TerminalMenu(id, inv, null, p -> true);
    }

    @Nullable
    private StorageNetwork net() {
        return network == null ? null : network.get();
    }

    /** The network this terminal shows (server side only). */
    @Nullable
    public StorageNetwork network() {
        return net();
    }

    /** Client: the most of {@link #clientMaxOf} that can be made right now. */
    public int clientMax;
    @Nullable
    public ItemKey clientMaxOf;

    /** Server: working out the most of an item that can be made, a little each tick. */
    @Nullable
    private com.xtri6.grimstorage.storage.MaxSearch maxSearch;
    @Nullable
    private ItemKey maxOf;
    private int maxFound;
    private long maxVersion;
    private int maxRest;
    private long maxEpoch;

    /** The order window asks for the most it can order. Worked out again only if storage changed since the last answer. */
    public void findMax(ItemKey key) {
        StorageNetwork net = net();
        if (net == null || maxSearch != null && maxSearch.key().equals(key)) {
            return;
        }
        boolean same = key.equals(maxOf);
        if (same && maxVersion == net.allContentVersion() && maxEpoch == net.builtEpoch()) {
            return;
        }
        maxVersion = net.allContentVersion();
        maxEpoch = net.builtEpoch();
        maxSearch = new com.xtri6.grimstorage.storage.MaxSearch(key, same ? maxFound : 1);
    }

    private void searchMax(ServerPlayer sp) {
        StorageNetwork net = net();
        if (maxSearch == null || net == null || maxRest-- > 0) {
            return;
        }
        long start = System.nanoTime();
        boolean done = maxSearch.run(net, 3_000_000);
        // a recipe with a huge tree: leave the server some ticks in between
        maxRest = (int) Math.min(10, (System.nanoTime() - start) / 10_000_000);
        if (!done) {
            return;
        }
        boolean news = !maxSearch.key().equals(maxOf) || maxSearch.max() != maxFound;
        maxOf = maxSearch.key();
        maxFound = maxSearch.max();
        maxSearch = null;
        if (news) {
            PacketDistributor.sendToPlayer(sp, new Payloads.Max(containerId, maxOf.stack(), maxFound));
        }
    }

    /** What ordering {@code amount} of {@code key} would do: every step, what it takes from storage, what's missing. */
    @Nullable
    public Payloads.Preview preview(ItemKey key, int amount) {
        StorageNetwork net = net();
        if (net == null) {
            return null;
        }
        CraftingPlanner.Plan plan = net.plan(key, amount);
        List<Payloads.PreviewLine> steps = new ArrayList<>();
        long crafts = 0;
        long machineRuns = 0;
        for (CraftingPlanner.Step st : plan.steps()) {
            com.xtri6.grimstorage.storage.Pattern p = st.pattern();
            Component by;
            if (p.kind() == com.xtri6.grimstorage.storage.Pattern.Kind.CRAFTING) {
                by = p.crafter().getHoverName();
                crafts += st.times();
            } else {
                Component name = null;
                int machines = 0;
                for (com.xtri6.grimstorage.storage.MachineLink link : p.machines()) {
                    if (!link.linkRemoved()) {
                        machines++;
                        if (name == null) {
                            name = link.machineName();
                        }
                    }
                }
                by = name == null ? Component.translatable("gui.grimstorage.jobs.machine") : machines > 1 ? name.copy().append(" x" + machines) : name;
                machineRuns += (st.times() + Math.max(1, machines) - 1) / Math.max(1, machines);
            }
            Object made = p.primaryKey();
            if (made instanceof com.xtri6.grimstorage.storage.BulkKey b) {
                by = b.name().copy().append(" (" + (b.kind() == BulkKind.SOURCE ? "Source" : "mB") + ") · ").append(by);
            }
            steps.add(new Payloads.PreviewLine(p.icon(), st.times() * p.primaryAmount(), by));
        }
        // newest step last in the plan is the item asked for: show it first
        java.util.Collections.reverse(steps);
        List<Payloads.PreviewLine> used = new ArrayList<>();
        plan.used().forEach((k, n) -> used.add(new Payloads.PreviewLine(k.toStack(1), n, Component.empty())));
        used.sort((a, b) -> Long.compare(b.amount(), a.amount()));
        List<Payloads.PreviewLine> missing = new ArrayList<>();
        plan.missing().forEach((k, n) -> {
            missing.add(new Payloads.PreviewLine(k.toStack(1), n, Component.empty()));
            // why it counts as missing: under the item, a line each (amount -1 marks a hint)
            for (Component hint : com.xtri6.grimstorage.storage.MissingHints.explain(net, k, player)) {
                missing.add(new Payloads.PreviewLine(ItemStack.EMPTY, -1, hint));
            }
        });
        plan.missingBulk().forEach((k, n) -> missing.add(new Payloads.PreviewLine(ItemStack.EMPTY, n,
                k.name().copy().append(k.kind() == BulkKind.SOURCE ? "" : " (mB)"))));
        double cps = net.craftsPerSecond();
        // machines: about 10 seconds a run (a furnace), shared between machines
        long seconds = (long) Math.ceil((cps > 0 ? crafts / cps : 0) + machineRuns * 10.0);
        return new Payloads.Preview(containerId, amount, plan.ok(), limit(steps, 40), limit(used, 40), limit(missing, 40),
                (int) Math.min(Integer.MAX_VALUE, seconds));
    }

    /** What the network can make out of an item, for the "What can it make?" window. */
    @Nullable
    public Payloads.Uses uses(ItemKey asked) {
        StorageNetwork net = net();
        if (net == null) {
            return null;
        }
        ItemKey key = net.find(asked);
        List<com.xtri6.grimstorage.storage.ItemUses.Use> all = com.xtri6.grimstorage.storage.ItemUses.find(net, key);
        usesKey = key;
        usesSent = limit(all, MAX_USES);
        usesList++;
        List<Payloads.UseView> views = new ArrayList<>();
        for (com.xtri6.grimstorage.storage.ItemUses.Use u : usesSent) {
            com.xtri6.grimstorage.storage.Pattern p = u.pattern();
            Component machine = Component.translatable("gui.grimstorage.jobs.machine");
            ItemStack icon = ItemStack.EMPTY;
            int machines = 0;
            if (p.kind() == com.xtri6.grimstorage.storage.Pattern.Kind.CRAFTING) {
                icon = p.crafter();
                machine = icon.getHoverName();
                machines = 1;
            } else {
                // machines of different kinds can share a recipe (a furnace and a smelter): name each kind
                Map<String, Integer> kinds = new java.util.LinkedHashMap<>();
                List<Component> names = new ArrayList<>();
                for (com.xtri6.grimstorage.storage.MachineLink link : p.machines()) {
                    if (link.linkRemoved()) {
                        continue;
                    }
                    if (machines++ == 0) {
                        icon = link.machineIcon();
                    }
                    Component name = link.machineName();
                    if (kinds.merge(name.getString(), 1, Integer::sum) == 1) {
                        names.add(name);
                    }
                }
                if (names.size() == 1) {
                    machine = names.get(0);
                } else if (!names.isEmpty()) {
                    MutableComponent all2 = Component.empty();
                    for (Component name : names) {
                        int n = kinds.get(name.getString());
                        all2.append(all2.getSiblings().isEmpty() ? "" : ", ").append(name).append(n > 1 ? " \u00d7" + n : "");
                    }
                    machine = all2;
                    machines = 1;
                }
            }
            List<Payloads.PreviewLine> made = new ArrayList<>();
            p.outputs().forEach((k, n) -> made.add(new Payloads.PreviewLine(k.toStack(1), n, Component.empty())));
            p.bulkOutputs().forEach((k, n) -> made.add(new Payloads.PreviewLine(
                    made.isEmpty() ? com.xtri6.grimstorage.storage.ItemUses.target(p).toStack(1) : ItemStack.EMPTY, n, bulkName(k))));
            List<Payloads.PreviewLine> other = new ArrayList<>();
            p.inputs().forEach((k, n) -> {
                if (!k.equals(key)) {
                    other.add(new Payloads.PreviewLine(k.toStack(1), n, Component.empty()));
                }
            });
            p.bulkInputs().forEach((k, n) -> other.add(new Payloads.PreviewLine(ItemStack.EMPTY, n, bulkName(k))));
            views.add(new Payloads.UseView(machine, icon, machines, u.perRun(), u.runs(), u.ready(), limit(made, 8), limit(other, 12)));
        }
        return new Payloads.Uses(containerId, usesList, com.xtri6.grimstorage.storage.ItemUses.free(net, key), all.size(), views);
    }

    private static Component bulkName(com.xtri6.grimstorage.storage.BulkKey k) {
        return k.name().copy().append(k.kind() == BulkKind.SOURCE ? "" : " (mB)");
    }

    /** Server: a line of the last {@link #uses} answer was ordered, for {@code amount} of the item (0: all of it). */
    public void handleUseCraft(ServerPlayer sp, int list, int line, int amount) {
        StorageNetwork net = net();
        if (net == null || usesKey == null || list != usesList || line < 0 || line >= usesSent.size() || amount < 0 || !mayStart(sp, net)) {
            return;
        }
        ItemKey key = usesKey;
        com.xtri6.grimstorage.storage.Pattern wanted = usesSent.get(line).root();
        // look it up again: the machine may be gone, or storage changed, since the list was sent
        com.xtri6.grimstorage.storage.ItemUses.Use use = null;
        for (com.xtri6.grimstorage.storage.ItemUses.Use u : com.xtri6.grimstorage.storage.ItemUses.find(net, key)) {
            if (u.root().sameRecipe(wanted)) {
                use = u;
                break;
            }
        }
        if (use == null) {
            sp.displayClientMessage(Component.translatable("message.grimstorage.uses.gone").withStyle(ChatFormatting.RED), false);
            return;
        }
        long free = com.xtri6.grimstorage.storage.ItemUses.free(net, key);
        if (free < use.perRun()) {
            sp.displayClientMessage(Component.translatable("message.grimstorage.uses.none", key.stack().getHoverName(), Fmt.big(use.perRun()),
                    Fmt.big(free)).withStyle(ChatFormatting.RED), false);
            return;
        }
        long runs = amount == 0 ? com.xtri6.grimstorage.storage.ItemUses.most(net, use, key)
                : Math.min(com.xtri6.grimstorage.storage.ItemUses.MAX_RUNS, Math.min(free, amount) / use.perRun());
        runs = Math.max(1, runs);
        CraftingPlanner.Plan plan = CraftingPlanner.plan(net, use.pattern(), runs);
        ItemKey target = com.xtri6.grimstorage.storage.ItemUses.target(use.pattern());
        long makes = use.pattern().primaryAmount() * runs;
        net.start(plan, target, makes, sp.getGameProfile().getName());
        tellPlan(sp, net, plan, target, makes);
    }

    private static <T> List<T> limit(List<T> list, int max) {
        return list.size() <= max ? list : new ArrayList<>(list.subList(0, max));
    }

    /**
     * Moves the player inventory to a new height (client side; the screen can be made taller). Slot positions are
     * final, so the slots are swapped for copies at the new spot. The server never looks at slot positions.
     */
    public void movePlayerInventory(int y) {
        for (int i = playerStart; i < playerEnd; i++) {
            Slot old = slots.get(i);
            int row = (i - playerStart) / 9;
            int ny = row < 3 ? y + row * 18 : y + 58;
            if (old.y == ny) {
                continue;
            }
            Slot moved = new Slot(old.container, old.getContainerSlot(), old.x, ny);
            moved.index = old.index;
            slots.set(i, moved);
        }
    }

    @Override
    public boolean stillValid(Player p) {
        return valid.test(p);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (network == null || !(player instanceof ServerPlayer sp)) {
            return;
        }
        searchMax(sp);
        sinceSend++;
        StorageNetwork net = net();
        long version = net == null ? -1 : net.contentVersion();
        long epoch = net == null ? -1 : net.builtEpoch();
        boolean changed = version != sentVersion || epoch != sentEpoch;
        if ((changed && sinceSend >= 4) || sinceSend >= 100) {
            boolean rebuilt = epoch != sentEpoch || !machinesSent;
            machinesSent = true;
            sentVersion = version;
            sentEpoch = epoch;
            sinceSend = 0;
            long[] stats = net == null ? new long[] {0, 0} : net.stats();
            List<BulkEntry> bulk = new ArrayList<>();
            long[] bulkStats = new long[BulkKind.values().length * 2];
            if (net != null) {
                for (BulkKind kind : BulkKind.values()) {
                    net.bulkContents(kind).forEach((k, v) -> bulk.add(new BulkEntry(k, v)));
                    long[] st = net.bulkStats(kind);
                    bulkStats[kind.ordinal() * 2] = st[0];
                    bulkStats[kind.ordinal() * 2 + 1] = st[1];
                }
            }
            // only what changed since the last update, then the totals, which tell the client the update is complete
            for (Payloads.TerminalPart part : syncUpdate(net, bulk, sp.registryAccess())) {
                PacketDistributor.sendToPlayer(sp, part);
            }
            PacketDistributor.sendToPlayer(sp, new Payloads.TerminalContents(containerId, net != null, stats[0], stats[1], bulkStats));
            // what machines make only changes when the network is rebuilt
            if (rebuilt) {
                for (Payloads.TerminalMachines part : sync.machines(containerId, net == null ? List.of() : net.machines())) {
                    PacketDistributor.sendToPlayer(sp, part);
                }
            }
        }
        // running jobs, twice a second while there are any (and once more when the last one ends)
        if (++sinceJobs >= 10) {
            sinceJobs = 0;
            List<Payloads.JobView> jobs = jobViews(net);
            if (!jobs.isEmpty() || sentJobs) {
                sentJobs = !jobs.isEmpty();
                PacketDistributor.sendToPlayer(sp, new Payloads.TerminalJobs(containerId, jobs));
            }
        }
    }

    public static List<Payloads.JobView> jobViews(@Nullable StorageNetwork net) {
        List<Payloads.JobView> out = new ArrayList<>();
        if (net == null) {
            return out;
        }
        for (com.xtri6.grimstorage.storage.CraftingJob job : net.jobs()) {
            if (out.size() >= MAX_JOBS) {
                break;
            }
            List<Payloads.StepView> steps = new ArrayList<>();
            for (com.xtri6.grimstorage.storage.CraftingJob.StepState st : job.steps()) {
                if (steps.size() >= MAX_JOB_STEPS) {
                    break;
                }
                com.xtri6.grimstorage.storage.Pattern p = st.pattern();
                if (p == null) {
                    // loaded with the world, its recipe card or machine isn't back on the network yet
                    steps.add(new Payloads.StepView(job.target().toStack(1), false, st.total(), st.finished(), st.inMachines(),
                            Component.translatable("gui.grimstorage.job.recipe_missing")));
                    continue;
                }
                boolean processing = p.kind() == com.xtri6.grimstorage.storage.Pattern.Kind.PROCESSING;
                Component machine;
                if (!processing) {
                    machine = p.crafter().getHoverName();
                } else {
                    Component name = null;
                    int count = 0;
                    for (com.xtri6.grimstorage.storage.MachineLink link : p.machines()) {
                        if (!link.linkRemoved()) {
                            count++;
                            if (name == null) {
                                name = link.machineName();
                            }
                        }
                    }
                    machine = name == null ? Component.translatable("gui.grimstorage.jobs.machine") : count > 1
                            ? name.copy().append(" x" + count) : name;
                }
                if (p.primaryKey() instanceof com.xtri6.grimstorage.storage.BulkKey b) {
                    machine = b.name().copy().append(" · ").append(machine);
                }
                steps.add(new Payloads.StepView(p.icon(), processing, st.total(), st.finished(), st.inMachines(), machine));
            }
            out.add(new Payloads.JobView(new Payloads.JobInfo(job.id(), job.target().toStack(1), job.amount(), job.status(), job.progress(),
                    job.source(), job.priority(), job.paused()), steps));
        }
        return out;
    }

    /** The network, build and moment the last item update was made from. */
    @Nullable
    private StorageNetwork syncedNet;
    private long syncedEpoch;
    private long syncedSeq;

    /** The packets that bring this player's list up to date: only items that changed, unless the network was rebuilt. */
    public List<Payloads.TerminalPart> syncUpdate(@Nullable StorageNetwork net, List<BulkEntry> bulk, net.minecraft.core.RegistryAccess access) {
        if (net == null) {
            syncedNet = null;
            return sync.update(containerId, List.of(), bulk, access);
        }
        Map<ItemKey, Long> stored = net.contents();
        Set<ItemKey> changed = net == syncedNet && net.builtEpoch() == syncedEpoch ? net.changedSince(syncedSeq) : null;
        syncedNet = net;
        syncedEpoch = net.builtEpoch();
        syncedSeq = net.changeSeq();
        if (changed == null) {
            return sync.update(containerId, snapshot(net), bulk, access);
        }
        List<Entry> entries = new ArrayList<>();
        List<ItemKey> gone = new ArrayList<>();
        for (ItemKey k : changed) {
            long n = stored.getOrDefault(k, 0L);
            boolean c = net.craftables().contains(k);
            if (n > 0) {
                entries.add(new Entry(k, n, c, c && !net.explicitCraftables().contains(k), net.lastAdded(k)));
            } else if (c) {
                entries.add(new Entry(k, 0, true, !net.explicitCraftables().contains(k)));
            } else {
                gone.add(k);
            }
        }
        return sync.update(containerId, entries, gone, bulk, access);
    }

    private static List<Entry> snapshot(@Nullable StorageNetwork net) {
        List<Entry> out = new ArrayList<>();
        if (net == null) {
            return out;
        }
        Set<ItemKey> craftable = new HashSet<>(net.craftables());
        Set<ItemKey> explicit = net.explicitCraftables();
        for (Map.Entry<ItemKey, Long> e : net.contents().entrySet()) {
            boolean c = craftable.remove(e.getKey());
            out.add(new Entry(e.getKey(), e.getValue(), c, c && !explicit.contains(e.getKey()), net.lastAdded(e.getKey())));
        }
        for (ItemKey k : craftable) {
            out.add(new Entry(k, 0, true, !explicit.contains(k)));
        }
        return out;
    }

    /** Server: a click on an item (or the empty grid) in the terminal screen. */
    /** A click on the item with this number in the list (-1: on {@code key}, or on nothing). */
    public void handleClick(ServerPlayer sp, int id, @Nullable ItemKey key, int action) {
        handleClick(sp, id >= 0 ? sync.key(id) : key, action);
    }

    public void handleClick(ServerPlayer sp, @Nullable ItemKey key, int action) {
        StorageNetwork net = net();
        if (net == null) {
            return;
        }
        if (key != null) {
            key = net.find(key);
        }
        ItemStack carried = getCarried();
        switch (action) {
            case EXTRACT_STACK, EXTRACT_HALF -> {
                if (key == null || !carried.isEmpty()) {
                    return;
                }
                long want = Math.min(key.maxStackSize(), net.count(key));
                if (action == EXTRACT_HALF) {
                    want = (want + 1) / 2;
                }
                long got = net.extract(key, want, false);
                if (got > 0) {
                    setCarried(key.toStack((int) got));
                }
            }
            case EXTRACT_ONE -> {
                if (key == null || (!carried.isEmpty() && (!key.matches(carried) || carried.getCount() >= carried.getMaxStackSize()))) {
                    return;
                }
                if (net.extract(key, 1, false) == 1) {
                    setCarried(carried.isEmpty() ? key.toStack(1) : carried.copyWithCount(carried.getCount() + 1));
                }
            }
            case EXTRACT_TO_INVENTORY -> {
                if (key == null) {
                    return;
                }
                long got = net.extract(key, Math.min(key.maxStackSize(), net.count(key)), false);
                if (got > 0) {
                    ItemStack stack = key.toStack((int) got);
                    sp.getInventory().add(stack);
                    if (!stack.isEmpty()) {
                        net.insertOrBuffer(stack);
                    }
                }
            }
            case INSERT_ALL -> {
                if (!carried.isEmpty()) {
                    long in = net.insert(carried, false);
                    carried.shrink((int) in);
                    setCarried(carried);
                }
            }
            case INSERT_ONE -> {
                if (!carried.isEmpty() && net.insert(ItemKey.of(carried), 1, false) == 1) {
                    carried.shrink(1);
                    setCarried(carried);
                }
            }
            default -> {
            }
        }
        broadcastChanges();
    }

    /**
     * Server: a click in the fluid/chemical view. A full bucket or tank on the cursor is emptied into the network;
     * an empty one is filled with the clicked fluid or chemical.
     */
    public void handleBulkClick(ServerPlayer sp, BulkKind kind, @Nullable BulkKey key) {
        StorageNetwork net = net();
        ItemStack carried = getCarried();
        if (net == null || carried.isEmpty()) {
            return;
        }
        if (kind == BulkKind.FLUID) {
            IItemHandler inv = new PlayerMainInvWrapper(sp.getInventory());
            FluidActionResult result;
            if (FluidUtil.getFluidContained(carried).isPresent()) {
                result = FluidUtil.tryEmptyContainerAndStow(carried, new NetworkFluidHandler(() -> net, () -> true, null), inv,
                        Integer.MAX_VALUE, sp, true);
            } else if (key != null && key.kind() == BulkKind.FLUID) {
                result = FluidUtil.tryFillContainerAndStow(carried, new NetworkFluidHandler(() -> net, () -> true, key), inv,
                        Integer.MAX_VALUE, sp, true);
            } else {
                return;
            }
            if (result.isSuccess()) {
                setCarried(result.getResult());
            }
        } else if (kind == BulkKind.CHEMICAL && Compat.chemicals() != null) {
            setCarried(Compat.chemicals().click(sp, net, carried, key).copy());
        }
        broadcastChanges();
    }

    /** Server: take levels out of the network's XP cells, or store all of the player's XP. */
    public void handleXp(ServerPlayer sp, int action) {
        StorageNetwork network = net();
        if (network == null) {
            return;
        }
        if (action == 2) {
            long have = Experience.points(sp);
            long stored = network.insertBulk(Experience.KEY, have, false);
            if (stored > 0) {
                Experience.setPoints(sp, have - stored);
                sp.level().playSound(null, sp.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP,
                        SoundSource.PLAYERS, 0.4f, 0.8f);
            }
        } else if (action == 0 || action == 1) {
            long want = Experience.pointsToGain(sp, action == 0 ? 1 : 10);
            long got = network.extractBulk(Experience.KEY, Math.max(0, want), false);
            if (got > 0) {
                Experience.setPoints(sp, Experience.points(sp) + got);
                sp.level().playSound(null, sp.blockPosition(), SoundEvents.PLAYER_LEVELUP,
                        SoundSource.PLAYERS, 0.5f, 1.2f);
            }
        }
        broadcastChanges();
    }

    /** Server: the player asked for something to be crafted. */
    public void handleCraft(ServerPlayer sp, ItemKey key, int amount) {
        StorageNetwork net = net();
        if (net == null || amount <= 0 || !mayStart(sp, net)) {
            return;
        }
        CraftingPlanner.Plan plan = net.request(key, Math.min(amount, 1_000_000), sp.getGameProfile().getName());
        tellPlan(sp, net, plan, key, amount);
    }

    /** Room for another job? If not, the player is told why. */
    private static boolean mayStart(ServerPlayer sp, StorageNetwork net) {
        if (!net.canStartJob()) {
            sp.displayClientMessage(Component.translatable("message.grimstorage.craft.busy").withStyle(ChatFormatting.RED), false);
            return false;
        }
        if (!net.canStartJob(sp.getGameProfile().getName())) {
            sp.displayClientMessage(Component.translatable("message.grimstorage.craft.your_limit",
                    com.xtri6.grimstorage.ServerConfig.maxJobsPerPlayer()).withStyle(ChatFormatting.RED), false);
            return false;
        }
        return true;
    }

    /** Tells the player their job started, or what is missing. */
    private static void tellPlan(ServerPlayer sp, StorageNetwork net, CraftingPlanner.Plan plan, ItemKey key, long amount) {
        if (plan.ok()) {
            sp.displayClientMessage(Component.translatable("message.grimstorage.craft.started", Fmt.big(amount), key.stack().getHoverName())
                    .withStyle(ChatFormatting.AQUA), true);
            return;
        }
        MutableComponent msg = Component.translatable(plan.loop() ? "message.grimstorage.craft.loop" : "message.grimstorage.craft.missing",
                key.stack().getHoverName()).withStyle(ChatFormatting.RED);
        int shown = 0;
        for (Map.Entry<ItemKey, Long> m : plan.missing().entrySet()) {
            if (shown++ >= 6) {
                break;
            }
            msg.append(Component.literal("\n  " + Fmt.big(m.getValue()) + "x ").withStyle(ChatFormatting.GRAY))
                    .append(m.getKey().stack().getHoverName().copy().withStyle(ChatFormatting.GRAY));
            for (Component hint : com.xtri6.grimstorage.storage.MissingHints.explain(net, m.getKey(), sp)) {
                msg.append(Component.literal("\n      ").append(hint).withStyle(ChatFormatting.DARK_GRAY));
            }
        }
        for (Map.Entry<com.xtri6.grimstorage.storage.BulkKey, Long> m : plan.missingBulk().entrySet()) {
            if (shown++ >= 6) {
                break;
            }
            msg.append(Component.literal("\n  " + Fmt.big(m.getValue()) + " " + (m.getKey().kind() == BulkKind.SOURCE ? "" : "mB ")).withStyle(ChatFormatting.GRAY))
                    .append(m.getKey().name().copy().withStyle(ChatFormatting.GRAY));
        }
        sp.displayClientMessage(msg, false);
    }

    /**
     * Shift-click on the result, all at once: crafts as many times as the network can feed the grid and your
     * inventory can hold, up to one stack of output. The grid keeps its recipe, since each craft is refilled from the
     * network in one step. Returns false when the recipe needs something this path doesn't handle; the caller then
     * crafts one at a time.
     */
    private boolean craftAllAtOnce(Player p) {
        StorageNetwork net = net();
        Level level = p.level();
        if (net == null || !(player instanceof ServerPlayer)) {
            return false;
        }
        CraftingInput input = craftGrid.asCraftInput();
        RecipeHolder<CraftingRecipe> recipe = gridRecipe;
        ItemStack one = craftResult.getItem(0);
        if (recipe == null || one.isEmpty()) {
            return false;
        }
        for (ItemStack r : recipe.value().getRemainingItems(input)) {
            if (!r.isEmpty()) {
                return false;
            }
        }
        int k = one.getCount();
        int maxStack = one.getMaxStackSize();
        // room in your inventory for the output
        long room = 0;
        for (int i = playerStart; i < playerEnd; i++) {
            ItemStack s = slots.get(i).getItem();
            if (s.isEmpty()) {
                room += maxStack;
            } else if (ItemStack.isSameItemSameComponents(s, one)) {
                room += Math.max(0, maxStack - s.getCount());
            }
        }
        // a shift-click makes one stack of output, no more: click again for the next
        long crafts = Math.min(room / k, Math.max(1, maxStack / k));
        // each ingredient key needs one item per slot that holds it, per craft
        java.util.Map<ItemKey, Integer> need = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 9; i++) {
            ItemStack in = craftGrid.getItem(i);
            ItemKey key = in.isEmpty() ? null : ItemKey.of(in);
            if (in.isEmpty() || key == null) {
                continue;
            }
            need.merge(key, 1, Integer::sum);
        }
        if (need.isEmpty()) {
            return false;
        }
        for (java.util.Map.Entry<ItemKey, Integer> n : need.entrySet()) {
            crafts = Math.min(crafts, net.extract(n.getKey(), crafts * n.getValue(), true) / n.getValue());
        }
        if (crafts <= 0) {
            return false;
        }
        for (java.util.Map.Entry<ItemKey, Integer> n : need.entrySet()) {
            if (net.extract(n.getKey(), crafts * n.getValue(), false) != crafts * n.getValue()) {
                return false; // not reached: the simulation above said the items were there
            }
        }
        ItemStack made = one.copyWithCount((int) (crafts * k));
        one.getItem().onCraftedBy(made, level, p);
        ItemStack rest = made.copy();
        moveItemStackTo(rest, playerStart, playerEnd, true);
        if (!rest.isEmpty()) {
            p.getInventory().placeItemBackInInventory(rest);
        }
        slotsChanged(craftGrid);
        return true;
    }

    /**
     * Shift-click: your inventory goes into the network, the crafting grid goes back into the network, and the
     * crafting result crafts up to one full stack into your inventory (refilling the grid as it goes).
     */
    @Override
    public ItemStack quickMoveStack(Player p, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        if (index == resultIndex && craftAllAtOnce(p)) {
            return ItemStack.EMPTY;
        }
        if (index == resultIndex) {
            ItemStack stack = slot.getItem();
            ItemStack copy = stack.copy();
            if (shiftCrafted >= copy.getMaxStackSize()) {
                return ItemStack.EMPTY;
            }
            stack.getItem().onCraftedBy(stack, p.level(), p);
            if (!moveItemStackTo(stack, playerStart, playerEnd, true)) {
                return ItemStack.EMPTY;
            }
            slot.onQuickCraft(stack, copy);
            if (stack.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
            if (stack.getCount() == copy.getCount()) {
                return ItemStack.EMPTY;
            }
            slot.onTake(p, stack);
            shiftCrafted += copy.getCount();
            return copy;
        }
        StorageNetwork net = net();
        if (index >= gridStart && index < resultIndex) {
            ItemStack stack = slot.getItem();
            if (net != null) {
                stack.shrink((int) net.insert(stack, false));
            }
            if (!stack.isEmpty()) {
                moveItemStackTo(stack, playerStart, playerEnd, false);
            }
            slot.setChanged();
            return ItemStack.EMPTY;
        }
        if (net == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        long in = net.insert(stack, false);
        if (in > 0) {
            stack.shrink((int) in);
            slot.setChanged();
        }
        return ItemStack.EMPTY;
    }
}
