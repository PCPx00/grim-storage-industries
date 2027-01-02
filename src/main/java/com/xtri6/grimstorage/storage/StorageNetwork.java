package com.xtri6.grimstorage.storage;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import com.xtri6.grimstorage.Registration;
import com.xtri6.grimstorage.block.NetworkMember;
import com.xtri6.grimstorage.block.entity.AssemblerBlockEntity;
import com.xtri6.grimstorage.block.entity.ControllerBlockEntity;
import com.xtri6.grimstorage.block.entity.DriveBlockEntity;
import com.xtri6.grimstorage.block.entity.QuantumLinkBlockEntity;
import com.xtri6.grimstorage.block.entity.StockKeeperBlockEntity;
import com.xtri6.grimstorage.block.entity.VoidFilterBlockEntity;
import com.xtri6.grimstorage.item.BulkCellItem;
import com.xtri6.grimstorage.item.CreativeEnergyBatteryItem;
import com.xtri6.grimstorage.item.CardData;
import com.xtri6.grimstorage.item.StorageCellItem;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Everything connected to one controller: its storage, its crafting patterns and its running jobs. */
public final class StorageNetwork {
    private static final int CRAFT_COST = 10;

    private record CellRef(CellTier tier, CellContents<ItemKey> contents, @Nullable ItemKey lock) {}

    private final ControllerBlockEntity controller;
    private MinecraftServer server;
    private long builtEpoch = -1;
    private boolean valid;
    /** True when the network hit {@link com.xtri6.grimstorage.ServerConfig#maxBlocks()} and some blocks were left out. */
    private boolean truncated;
    private Component problem = Component.empty();

    final Set<GlobalPos> members = new HashSet<>();
    private final List<DriveBlockEntity> drives = new ArrayList<>();
    /** Chests (and any other inventory) linked into storage by Chest Links. */
    final List<com.xtri6.grimstorage.block.entity.ChestLinkBlockEntity> links = new ArrayList<>();
    private Map<ItemKey, Long> linkSnapshot = new HashMap<>();
    /** Items in linked chests whose amount changed since {@link #contents()} last looked. */
    private final Set<ItemKey> linkTouched = new HashSet<>();
    private long linkRevision;
    private long linkEpoch = -1;
    final List<AssemblerBlockEntity> assemblers = new ArrayList<>();
    final List<MachineLink> processors = new ArrayList<>();
    private final List<StockKeeperBlockEntity> keepers = new ArrayList<>();
    private final List<VoidFilterBlockEntity> voids = new ArrayList<>();
    final NetworkRecipes recipes = new NetworkRecipes();

    private final CraftingQueue queue = new CraftingQueue(this);
    final List<ItemStack> overflow = new ArrayList<>();
    private long craftBudget;
    /** Wireless buses on this network, and whether it paid for them this tick. */
    private int wirelessBuses;
    private boolean wirelessPowered = true;
    private long tickCount;

    private Map<ItemKey, Long> cache = Map.of();
    private long cacheVersion = -1;
    private long cacheEpoch = -1;
    /** Everything stored, kept up to date item by item instead of being counted from scratch. */
    private final Map<ItemKey, Long> live = new HashMap<>();
    private final Map<ItemKey, Long> liveView = Collections.unmodifiableMap(live);
    private long liveVersion = -1;
    private long liveEpoch = -1;
    /** Items in the order they last changed, for sending terminals only what is new. */
    private final java.util.LinkedHashMap<ItemKey, Long> changeLog = new java.util.LinkedHashMap<>();
    private static final int MAX_LOG = 8192;
    private long changeSeq;
    /** Changes up to here are no longer in the log. */
    private long logFloor;
    private long statsVersion = -1;

    /** Crafts the Soul Assemblers manage per second, all together. */
    public double craftsPerSecond() {
        return craftSpeed() * 20.0 / CRAFT_COST;
    }

    /** Crafting points a tick: the Soul Assemblers, or the terminal's own crafting table (as fast as a plain one). */
    private long craftSpeed() {
        long speed = 0;
        for (AssemblerBlockEntity a : assemblers) {
            if (!a.isRemoved()) {
                speed += a.speed();
            }
        }
        return speed > 0 || !com.xtri6.grimstorage.BalanceConfig.tableCrafting() ? speed
                : Math.max(1, Math.round(com.xtri6.grimstorage.BalanceConfig.assemblerSpeed()));
    }

    /** Tells the player who ordered a job that it is done (or stuck), with a toast. */
    private void alert(CraftingJob job, boolean done) {
        if (!done) {
            DebugLog.note("job stuck a minute: " + job.amount() + "x " + job.target() + " for " + job.source() + ": " + job.status().getString());
        }
        if (server == null) {
            return;
        }
        net.minecraft.server.level.ServerPlayer p = server.getPlayerList().getPlayerByName(job.source());
        if (p != null) {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(p, new com.xtri6.grimstorage.net.Payloads.CraftAlert(
                    job.target().toStack(1), job.amount(), done, done ? Component.empty() : job.status()));
        }
    }

    /** Whether this player may use the network (see {@link NetworkAccess}). */
    public boolean allows(net.minecraft.world.entity.player.Player player) {
        return controller.allows(player);
    }

    public String ownerName() {
        return controller.ownerName();
    }

    public ControllerBlockEntity controller() {
        return controller;
    }

    public StorageNetwork(ControllerBlockEntity controller) {
        this.controller = controller;
    }

    // ------------------------------------------------------------------ structure

    public long builtEpoch() {
        return builtEpoch;
    }

    public boolean isActive() {
        return valid && !controller.isRemoved();
    }

    public Component problem() {
        return problem;
    }

    public int memberCount() {
        return members.size();
    }

    public int driveCount() {
        return drives.size();
    }

    public boolean hasAssemblers() {
        return !assemblers.isEmpty();
    }

    public MinecraftServer server() {
        return server;
    }

    public void dispose() {
        for (GlobalPos p : members) {
            NetworkManager.unindex(p, this);
        }
        members.clear();
        valid = false;
    }

    public void rebuild(ServerLevel origin) {
        this.server = origin.getServer();
        dispose();
        drives.clear();
        assemblers.clear();
        processors.clear();
        keepers.clear();
        voids.clear();
        links.clear();
        wirelessBuses = 0;

        int controllers = 0;
        record Node(ServerLevel level, BlockPos pos) {}
        Deque<Node> queue = new ArrayDeque<>();
        Set<GlobalPos> seen = new HashSet<>();
        BlockPos start = controller.getBlockPos();
        queue.add(new Node(origin, start));
        seen.add(GlobalPos.of(origin.dimension(), start));

        // Wireless devices bound to this network join it when a range card gives them reach to the controller.
        // Infinite reach goes any distance, and into other dimensions when the server allows it.
        for (BlockEntity device : WirelessDevices.bound(controller.networkId())) {
            if (!(device.getLevel() instanceof ServerLevel deviceLevel)
                    || !(device instanceof com.xtri6.grimstorage.block.entity.WirelessDevice wireless)) {
                continue;
            }
            int reach = wireless.wirelessRange();
            if (reach <= 0) {
                continue;
            }
            boolean sameDimension = deviceLevel.dimension() == controller.getLevel().dimension();
            if (sameDimension) {
                if (!wireless.infiniteReach() && device.getBlockPos().distSqr(start) > (double) reach * reach) {
                    continue;
                }
            } else if (!(wireless.infiniteReach() && com.xtri6.grimstorage.BalanceConfig.wirelessCrossDimension())) {
                continue;
            }
            GlobalPos key = GlobalPos.of(deviceLevel.dimension(), device.getBlockPos());
            if (seen.add(key)) {
                queue.add(new Node(deviceLevel, device.getBlockPos()));
            }
        }

        int limit = com.xtri6.grimstorage.ServerConfig.maxBlocks();
        while (!queue.isEmpty() && members.size() < limit) {
            Node node = queue.poll();
            ServerLevel level = node.level();
            BlockPos pos = node.pos();
            if (!(level.getBlockState(pos).getBlock() instanceof NetworkMember)) {
                continue;
            }
            members.add(GlobalPos.of(level.dimension(), pos));
            BlockEntity be = level.getBlockEntity(pos);
            if (be instanceof com.xtri6.grimstorage.block.entity.WirelessDevice) {
                wirelessBuses++;
            }
            if (be instanceof ControllerBlockEntity) {
                controllers++;
            } else if (be instanceof DriveBlockEntity d) {
                drives.add(d);
            } else if (be instanceof AssemblerBlockEntity a) {
                assemblers.add(a);
            } else if (be instanceof MachineLink p) {
                processors.add(p);
            } else if (be instanceof StockKeeperBlockEntity k) {
                keepers.add(k);
            } else if (be instanceof VoidFilterBlockEntity v) {
                voids.add(v);
            } else if (be instanceof com.xtri6.grimstorage.block.entity.ChestLinkBlockEntity c) {
                links.add(c);
            } else if (be instanceof QuantumLinkBlockEntity q) {
                GlobalPos partner = q.linkedPartner(server);
                if (partner != null && seen.add(partner)) {
                    queue.add(new Node(server.getLevel(partner.dimension()), partner.pos()));
                }
            }
            BlockState here = level.getBlockState(pos);
            for (Direction dir : Direction.values()) {
                BlockPos next = pos.relative(dir);
                GlobalPos key = GlobalPos.of(level.dimension(), next);
                if (!seen.contains(key) && level.isLoaded(next) && NetworkMember.linked(here, dir, level.getBlockState(next))) {
                    seen.add(key);
                    queue.add(new Node(level, next));
                }
            }
        }

        truncated = !queue.isEmpty();
        valid = controllers == 1;
        if (controllers > 1) {
            problem = Component.translatable("gui.grimstorage.problem.controllers");
        } else if (truncated) {
            problem = Component.translatable("gui.grimstorage.problem.too_big", limit);
        } else {
            problem = Component.empty();
        }
        for (GlobalPos p : members) {
            NetworkManager.index(p, this);
        }
        recipes.rebuild(assemblers, processors);
        restoreSaved();
        cacheEpoch = -1;
        statsVersion = -1;
        builtEpoch = NetworkManager.epoch();
    }

    /** Things the network can make from Recipe Cards or Processing Cards (not only learned machine recipes). */
    public Set<ItemKey> explicitCraftables() {
        return recipes.explicit();
    }

    /** Every machine that makes something, for the terminal's machine list. */
    public List<MachineKind> machines() {
        return recipes.machines();
    }

    public List<Pattern> patternsFor(ItemKey key) {
        return recipes.items().getOrDefault(key, List.of());
    }

    /** Every crafting table recipe, or null when the pack has them switched off. */
    @Nullable
    TableRecipes tableRecipes() {
        if (server == null || !com.xtri6.grimstorage.BalanceConfig.tableCrafting()) {
            return null;
        }
        TableRecipes all = TableRecipes.of(server.overworld());
        if (!all.ready()) {
            all.read(Long.MAX_VALUE);
        }
        return all;
    }

    @Nullable
    private TableRecipes.Reach reach;
    @Nullable
    private TableRecipes reachOf;
    private long reachVersion = -1;
    private java.util.BitSet reachKinds = new java.util.BitSet();
    private long reachEpoch = -1;

    /** What can be made from what is stored right now, with crafting table recipes, cards and machines. */
    TableRecipes.Reach reach(TableRecipes all) {
        long version = contentVersion();
        if (reach == null || reachOf != all || reachVersion != version || reachEpoch != builtEpoch) {
            java.util.BitSet kinds = TableRecipes.numbers(contents().keySet());
            if (reach == null || reachOf != all || reachEpoch != builtEpoch || !kinds.equals(reachKinds)) {
                // only when a new kind of item came in or one ran out: amounts make no difference here
                reach = all.reach(kinds, recipes.items().values());
                reachKinds = kinds;
            }
            reachOf = all;
            reachVersion = version;
            reachEpoch = builtEpoch;
        }
        return reach;
    }

    private java.util.BitSet canMake = new java.util.BitSet();
    private long canMakeVersion = -1;
    private long canMakeEpoch = -1;
    @Nullable
    private TableRecipes.Reach canMakeOf;
    private java.util.BitSet canMakeKinds = new java.util.BitSet();
    private Set<BulkKey> canMakeBulk = Set.of();

    /**
     * Items the network can make right now, as item numbers: every ingredient of some recipe is stored or can be made
     * in turn. It does not look at amounts; the order window does that. Don't change the set.
     */
    public java.util.BitSet canMake() {
        long version = allContentVersion();
        if (canMakeVersion == version && canMakeEpoch == builtEpoch) {
            return canMake;
        }
        TableRecipes table = tableRecipes();
        TableRecipes.Reach r = table == null ? null : reach(table);
        java.util.BitSet kinds = r != null ? reachKinds : TableRecipes.numbers(contents().keySet());
        Set<BulkKey> bulk = new HashSet<>();
        for (BulkKind k : BulkKind.values()) {
            bulk.addAll(bulkContents(k).keySet());
        }
        if (canMakeVersion != -1 && canMakeEpoch == builtEpoch && r == canMakeOf && kinds.equals(canMakeKinds) && bulk.equals(canMakeBulk)) {
            canMakeVersion = version;
            return canMake;
        }
        java.util.BitSet out = new java.util.BitSet();
        if (r != null) {
            table.addMakeable(r, out);
        }
        java.util.function.Predicate<net.minecraft.world.item.Item> has = r != null ? r::has : i -> {
            int n = TableRecipes.number(i);
            return kinds.get(n) || out.get(n);
        };
        Set<Pattern> waiting = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        recipes.items().values().forEach(waiting::addAll);
        // one pass is enough with the crafting table's reach; without it, until nothing new turns up
        boolean more = true;
        while (more) {
            more = waiting.removeIf(p -> {
                if (!hasInputs(p, has)) {
                    return false;
                }
                p.outputs().keySet().forEach(k -> out.set(TableRecipes.number(k.item())));
                return true;
            }) && table == null;
        }
        canMake = out;
        canMakeVersion = version;
        canMakeEpoch = builtEpoch;
        canMakeOf = r;
        canMakeKinds = kinds;
        canMakeBulk = bulk;
        return out;
    }

    private boolean hasInputs(Pattern p, java.util.function.Predicate<net.minecraft.world.item.Item> has) {
        for (ItemKey in : p.inputs().keySet()) {
            if (!has.test(in.item()) && p.alternatives().getOrDefault(in, List.of()).stream().noneMatch(a -> has.test(a.item()))) {
                return false;
            }
        }
        for (BulkKey in : p.bulkInputs().keySet()) {
            if (!hasBulk(in) && p.bulkAlternatives().getOrDefault(in, List.of()).stream().noneMatch(this::hasBulk)) {
                return false;
            }
        }
        return true;
    }

    private boolean hasBulk(BulkKey key) {
        return !patternsFor(key).isEmpty() || countBulk(key) > 0;
    }

    /** Machine recipes that make this fluid or chemical. */
    public List<Pattern> patternsFor(BulkKey key) {
        return recipes.bulk().getOrDefault(key, List.of());
    }

    /** Fluids and chemicals some machine on the network can make. */
    public Set<BulkKey> bulkCraftables() {
        return recipes.bulk().keySet();
    }

    public Set<ItemKey> craftables() {
        return recipes.items().keySet();
    }

    // ------------------------------------------------------------------ storage

    /** Item cells in this network's drives, kept between rebuilds (a cell going in or out rebuilds the network). */
    private List<CellRef> cellCache = List.of();
    private final Map<BulkKind, List<BulkRef>> bulkCache = new java.util.EnumMap<>(BulkKind.class);
    private long cellCacheEpoch = -1;
    /** Goes up each time the cached cell list is rebuilt, so content versions never repeat across rebuilds. */
    private long cellListRevision;

    /** Drops the cached cell lists when the network was rebuilt (or is about to be). */
    private boolean cellCacheStale() {
        long epoch = NetworkManager.epoch();
        if (epoch != builtEpoch) {
            // a drive changed and the rebuild hasn't run yet: read the drives directly this time
            return true;
        }
        if (cellCacheEpoch != epoch) {
            cellCacheEpoch = epoch;
            cellCache = scanCells();
            bulkCache.clear();
            cellListRevision++;
        }
        return false;
    }

    private List<CellRef> cells() {
        return cellCacheStale() ? scanCells() : cellCache;
    }

    private List<CellRef> scanCells() {
        List<CellRef> out = new ArrayList<>();
        if (server == null) {
            return out;
        }
        CellStorage storage = CellStorage.get(server);
        for (DriveBlockEntity drive : drives) {
            if (drive.isRemoved()) {
                continue;
            }
            for (ItemStack stack : drive.cellStacks()) {
                if (stack.getItem() instanceof StorageCellItem cell) {
                    UUID id = stack.get(Registration.CELL_ID.get());
                    if (id != null) {
                        CardData.Locked lock = stack.get(Registration.CELL_LOCK.get());
                        out.add(new CellRef(cell.tier(), storage.contents(id), lock == null ? null : ItemKey.of(lock.stack())));
                    }
                }
            }
        }
        return out;
    }

    /** When each item last came in (network ticks), for the terminal's "recently added" sort. */
    private final java.util.LinkedHashMap<ItemKey, Long> added = new java.util.LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<ItemKey, Long> e) {
            return size() > 4096;
        }
    };

    public long lastAdded(ItemKey key) {
        Long t = added.get(key);
        return t == null ? 0 : t;
    }

    /** Puts items in. Returns how many were accepted. */
    public long insert(@Nullable ItemKey key, long amount, boolean simulate) {
        if (!isActive() || key == null || amount <= 0) {
            return 0;
        }
        long left = amount;
        List<CellRef> cells = cells();
        for (CellRef c : cells) {
            if (left > 0 && c.tier().singular() && key.equals(c.lock())) {
                left -= c.contents().insert(key, left, c.tier().capacity(), simulate);
            }
        }
        left -= insertLinks(key, left, simulate, true, true);
        left -= insertLinks(key, left, simulate, true, false);
        for (CellRef c : cells) {
            if (left > 0 && !c.tier().singular() && c.contents().count(key) > 0) {
                left -= c.contents().insert(key, left, c.tier().capacity(), simulate);
            }
        }
        left -= insertLinks(key, left, simulate, false, true);
        for (CellRef c : cells) {
            if (left > 0 && !c.tier().singular()) {
                left -= c.contents().insert(key, left, c.tier().capacity(), simulate);
            }
        }
        left -= insertLinks(key, left, simulate, false, false);
        if (!simulate && left < amount) {
            added.put(key, tickCount + 1);
        }
        if (left > 0) {
            for (VoidFilterBlockEntity v : voids) {
                if (!v.isRemoved() && v.voids(key)) {
                    left = 0;
                    break;
                }
            }
        }
        return amount - left;
    }

    /** Chest Links set to fill first (or the rest), where the item already is (or anywhere). */
    private long insertLinks(ItemKey key, long amount, boolean simulate, boolean firstOnes, boolean onlyIfPresent) {
        long done = 0;
        for (com.xtri6.grimstorage.block.entity.ChestLinkBlockEntity l : links) {
            if (amount - done <= 0) {
                break;
            }
            if (l.fillFirst() == firstOnes) {
                long in = l.insert(key, amount - done, simulate, onlyIfPresent);
                done += in;
                if (!simulate && l.canExtract()) {
                    linkChanged(key, in);
                }
            }
        }
        return done;
    }

    /** Something moved in or out of a linked chest by our own hand. */
    private void linkChanged(ItemKey key, long by) {
        if (by == 0) {
            return;
        }
        long now = linkSnapshot.getOrDefault(key, 0L) + by;
        if (now > 0) {
            linkSnapshot.put(key, now);
        } else {
            linkSnapshot.remove(key);
        }
        linkTouched.add(key);
        linkRevision++;
    }

    /** Looks inside every linked inventory again (they can change behind our back: hoppers, players). */
    private void refreshLinks() {
        Map<ItemKey, Long> map = new HashMap<>();
        for (com.xtri6.grimstorage.block.entity.ChestLinkBlockEntity l : links) {
            l.snapshot().forEach((k, v) -> map.merge(k, v, Long::sum));
        }
        if (!map.equals(linkSnapshot)) {
            map.forEach((k, v) -> {
                if (!v.equals(linkSnapshot.get(k))) {
                    linkTouched.add(k);
                }
            });
            for (ItemKey k : linkSnapshot.keySet()) {
                if (!map.containsKey(k)) {
                    linkTouched.add(k);
                }
            }
            linkSnapshot = map;
            linkRevision++;
        }
    }

    /** Items of this kind in chests linked as "only put in", which the network can see but not take. */
    public long lockedInLinks(ItemKey key) {
        long n = 0;
        for (com.xtri6.grimstorage.block.entity.ChestLinkBlockEntity l : links) {
            if (!l.isRemoved() && l.mode() == com.xtri6.grimstorage.block.entity.ChestLinkBlockEntity.INSERT_ONLY) {
                n += l.rawCount(key);
            }
        }
        return n;
    }

    /** Changes whenever anything stored changes, cells or linked chests. */
    public long contentVersion() {
        long v = cellListRevision * 0x9E3779B97F4A7C15L + linkRevision;
        for (CellRef c : cells()) {
            v = v * 31 + c.contents().version();
        }
        return v;
    }

    /** Same idea for everything this network holds, fluids, energy and the rest included (for cell tooltips). */
    public long allContentVersion() {
        long v = contentVersion();
        for (BulkKind k : BulkKind.values()) {
            for (BulkRef c : bulkCells(k)) {
                v = v * 31 + c.contents().version();
            }
        }
        return v;
    }

    public long insert(ItemStack stack, boolean simulate) {
        return insert(ItemKey.of(stack), stack.getCount(), simulate);
    }

    /** Takes items out. Returns how many were taken. */
    /**
     * The stored item this one stands for. Usually the same, but some mods' item data never equals a copy of itself;
     * then it is the stored one that is written to disk the same way.
     */
    public ItemKey find(ItemKey key) {
        if (server == null || key.stack().getComponentsPatch().isEmpty() || contents().containsKey(key)) {
            return key;
        }
        net.minecraft.nbt.Tag saved = null;
        for (ItemKey k : contents().keySet()) {
            if (k.item() != key.item()) {
                continue;
            }
            try {
                if (saved == null) {
                    saved = key.saved(server.registryAccess());
                }
                if (saved.equals(k.saved(server.registryAccess()))) {
                    return k;
                }
            } catch (RuntimeException e) {
                // data that can't be written: nothing to compare
                return key;
            }
        }
        return key;
    }

    public long extract(@Nullable ItemKey key, long amount, boolean simulate) {
        if (!isActive() || key == null || amount <= 0) {
            return 0;
        }
        long left = amount;
        List<CellRef> cells = cells();
        for (CellRef c : cells) {
            if (left > 0 && !c.tier().singular()) {
                left -= c.contents().extract(key, left, simulate);
            }
        }
        long fromLinks = 0;
        for (com.xtri6.grimstorage.block.entity.ChestLinkBlockEntity l : links) {
            if (left - fromLinks <= 0) {
                break;
            }
            long got = l.extract(key, left - fromLinks, simulate);
            fromLinks += got;
            if (!simulate) {
                linkChanged(key, -got);
            }
        }
        left -= fromLinks;
        for (CellRef c : cells) {
            if (left > 0 && c.tier().singular()) {
                left -= c.contents().extract(key, left, simulate);
            }
        }
        return amount - left;
    }

    public long count(@Nullable ItemKey key) {
        return key == null ? 0 : contents().getOrDefault(key, 0L);
    }

    /** Everything stored, merged across cells. Only items that changed since the last call are counted again. */
    public Map<ItemKey, Long> contents() {
        if (isActive() && !cellCacheStale()) {
            long version = contentVersion();
            if (version != liveVersion || builtEpoch != liveEpoch) {
                updateLive(builtEpoch != liveEpoch);
                liveVersion = version;
                liveEpoch = builtEpoch;
            }
            return liveView;
        }
        return countAll();
    }

    private void updateLive(boolean all) {
        Set<ItemKey> touched = new HashSet<>(linkTouched);
        linkTouched.clear();
        List<CellRef> cells = cells();
        for (CellRef c : cells) {
            Set<ItemKey> t = c.contents().takeTouched(this);
            if (t == null) {
                all = true;
            } else {
                touched.addAll(t);
            }
        }
        if (all) {
            live.clear();
            for (CellRef c : cells) {
                c.contents().view().forEach((k, v) -> live.merge(k, v, Long::sum));
            }
            linkSnapshot.forEach((k, v) -> live.merge(k, v, Long::sum));
            changeLog.clear();
            logFloor = ++changeSeq;
            return;
        }
        for (ItemKey k : touched) {
            long n = linkSnapshot.getOrDefault(k, 0L);
            for (CellRef c : cells) {
                n += c.contents().count(k);
            }
            if (n > 0) {
                live.put(k, n);
            } else {
                live.remove(k);
            }
            changeLog.remove(k);
            changeLog.put(k, ++changeSeq);
        }
        while (changeLog.size() > MAX_LOG) {
            logFloor = changeLog.pollFirstEntry().getValue();
        }
    }

    /** Marks this moment, for {@link #changedSince}. Call {@link #contents()} first. */
    public long changeSeq() {
        return changeSeq;
    }

    /** Items whose amount changed after {@code seq}, or null if everything should be looked at. Call {@link #contents()} first. */
    @Nullable
    public Set<ItemKey> changedSince(long seq) {
        if (seq < logFloor || !isActive() || cellCacheStale()) {
            return null;
        }
        Set<ItemKey> out = new HashSet<>();
        for (Map.Entry<ItemKey, Long> e : changeLog.sequencedEntrySet().reversed()) {
            if (e.getValue() <= seq) {
                break;
            }
            out.add(e.getKey());
        }
        return out;
    }

    /** Counts everything from scratch: only while a changed drive waits for the network to rebuild. */
    private Map<ItemKey, Long> countAll() {
        long version = contentVersion();
        if (version != cacheVersion || builtEpoch != cacheEpoch) {
            Map<ItemKey, Long> map = new HashMap<>();
            if (isActive()) {
                for (CellRef c : cells()) {
                    c.contents().view().forEach((k, v) -> map.merge(k, v, Long::sum));
                }
                linkSnapshot.forEach((k, v) -> map.merge(k, v, Long::sum));
            }
            cache = Collections.unmodifiableMap(map);
            cacheVersion = version;
            cacheEpoch = builtEpoch;
        }
        return cache;
    }

    /** {used, capacity, cells, singularity contents}. Singularity cells have no capacity, so they are counted apart. */
    public long[] stats() {
        long used = 0, cap = 0, count = 0, singular = 0;
        for (CellRef c : cells()) {
            if (c.tier().singular()) {
                singular += c.contents().total();
            } else {
                used += c.contents().total();
                cap += c.tier().capacity();
            }
            count++;
        }
        for (com.xtri6.grimstorage.block.entity.ChestLinkBlockEntity l : links) {
            long[] u = l.usage();
            used += u[0];
            cap += u[1];
        }
        return new long[] {used, cap, count, singular};
    }

    /** Inserts, and keeps anything that does not fit to retry later rather than losing it. */
    public void insertOrBuffer(ItemStack stack) {
        if (stack.isEmpty()) {
            return;
        }
        long in = insert(stack, false);
        if (in < stack.getCount()) {
            overflow.add(stack.copyWithCount(stack.getCount() - (int) in));
        }
    }

    public boolean hasOverflow() {
        return !overflow.isEmpty();
    }

    // ------------------------------------------------------------------ fluids, chemicals, energy, Source

    private record BulkRef(BulkCellItem cell, CellContents<BulkKey> contents) {
        long capacity() {
            return cell.capacity();
        }
    }

    private List<BulkRef> bulkCells(BulkKind kind) {
        if (cellCacheStale()) {
            return scanBulkCells(kind);
        }
        return bulkCache.computeIfAbsent(kind, this::scanBulkCells);
    }

    private List<BulkRef> scanBulkCells(BulkKind kind) {
        List<BulkRef> out = new ArrayList<>();
        if (server == null) {
            return out;
        }
        CellStorage storage = CellStorage.get(server);
        for (DriveBlockEntity drive : drives) {
            if (drive.isRemoved()) {
                continue;
            }
            for (ItemStack stack : drive.cellStacks()) {
                if (stack.getItem() instanceof BulkCellItem cell && cell.kind() == kind) {
                    UUID id = stack.get(Registration.CELL_ID.get());
                    if (id != null) {
                        out.add(new BulkRef(cell, storage.bulk(id, kind)));
                    }
                }
            }
        }
        return out;
    }

    /** A creative energy battery in this network: it hands out and takes in any amount of FE. */
    private boolean creativeEnergy(BulkKind kind) {
        return kind == BulkKind.ENERGY && bulkCells(kind).stream().anyMatch(c -> c.cell() instanceof CreativeEnergyBatteryItem);
    }

    /** Puts a fluid/chemical/energy/Source amount in. Returns how much was accepted. */
    public long insertBulk(@Nullable BulkKey key, long amount, boolean simulate) {
        if (!isActive() || key == null || amount <= 0) {
            return 0;
        }
        if (creativeEnergy(key.kind())) {
            return amount;
        }
        long left = amount;
        List<BulkRef> cells = bulkCells(key.kind());
        for (BulkRef c : cells) {
            if (left > 0 && c.contents().count(key) > 0) {
                left -= c.contents().insert(key, left, c.capacity(), simulate);
            }
        }
        for (BulkRef c : cells) {
            if (left > 0) {
                left -= c.contents().insert(key, left, c.capacity(), simulate);
            }
        }
        return amount - left;
    }

    /** Takes a fluid/chemical/energy/Source amount out. Returns how much was taken. */
    public long extractBulk(@Nullable BulkKey key, long amount, boolean simulate) {
        if (!isActive() || key == null || amount <= 0) {
            return 0;
        }
        if (creativeEnergy(key.kind())) {
            return amount;
        }
        long left = amount;
        for (BulkRef c : bulkCells(key.kind())) {
            if (left > 0) {
                left -= c.contents().extract(key, left, simulate);
            }
        }
        return amount - left;
    }

    public long countBulk(@Nullable BulkKey key) {
        if (key == null || !isActive()) {
            return 0;
        }
        if (creativeEnergy(key.kind())) {
            return CreativeEnergyBatteryItem.SUPPLY;
        }
        long n = 0;
        for (BulkRef c : bulkCells(key.kind())) {
            n += c.contents().count(key);
        }
        return n;
    }

    /** Everything of one kind, merged across cells. */
    public Map<BulkKey, Long> bulkContents(BulkKind kind) {
        Map<BulkKey, Long> map = new java.util.LinkedHashMap<>();
        if (isActive() && creativeEnergy(kind)) {
            map.put(BulkKey.flat(kind), CreativeEnergyBatteryItem.SUPPLY);
        } else if (isActive()) {
            for (BulkRef c : bulkCells(kind)) {
                c.contents().view().forEach((k, v) -> map.merge(k, v, Long::sum));
            }
        }
        return map;
    }

    /** {used, capacity} for one kind. With a creative energy battery in, energy is always full. */
    public long[] bulkStats(BulkKind kind) {
        if (isActive() && creativeEnergy(kind)) {
            return new long[] {CreativeEnergyBatteryItem.SUPPLY, CreativeEnergyBatteryItem.SUPPLY};
        }
        long used = 0, cap = 0;
        if (isActive()) {
            for (BulkRef c : bulkCells(kind)) {
                used += c.contents().total();
                cap += c.capacity();
            }
        }
        return new long[] {used, cap};
    }

    // ------------------------------------------------------------------ crafting

    public List<CraftingJob> jobs() {
        return queue.jobs();
    }

    public long craftingAmount(ItemKey key) {
        return queue.craftingAmount(key);
    }

    /** Starts a plan for one exact recipe (see {@link ItemUses}). */
    public void start(CraftingPlanner.Plan plan, ItemKey target, long amount, String source) {
        queue.start(plan, target, amount, source);
    }

    /** How many of an item running jobs will still take out of storage. */
    public long pendingUse(ItemKey key) {
        return queue.pendingUse(key);
    }

    /** Every recipe on the network, by what it makes (one that makes several things is in several lists). */
    List<List<Pattern>> allPatterns() {
        List<List<Pattern>> all = new java.util.ArrayList<>(recipes.items().values());
        all.addAll(recipes.bulk().values());
        return all;
    }

    public CraftingPlanner.Plan plan(ItemKey key, long amount) {
        return CraftingPlanner.plan(this, key, amount);
    }

    /** Plans and starts a job; returns the plan so callers can report what is missing. */
    public CraftingPlanner.Plan request(ItemKey key, long amount, String source) {
        return queue.request(key, amount, source, true);
    }

    /** The same with Recipe Cards and machines only: for jobs no player looked at first. */
    public CraftingPlanner.Plan requestFromCards(ItemKey key, long amount, String source) {
        return queue.request(key, amount, source, false);
    }

    public boolean canStartJob() {
        return queue.canStartJob();
    }

    /** Room on the network, and this player has not used up their share of it. */
    public boolean canStartJob(String player) {
        return queue.canStartJob(player);
    }

    public int jobsOf(String player) {
        return queue.jobsOf(player);
    }

    public void cancel(UUID id) {
        queue.cancel(id);
    }

    /** What the jobs list in a terminal can do to a job. */
    public enum JobAction { CANCEL, PAUSE, UP, DOWN, TOP }

    /** Pauses / resumes a job, or moves it in the queue. */
    public void jobAction(UUID id, JobAction action) {
        queue.jobAction(id, action);
    }

    /** Whether wireless buses have the power they need. Always true when the pack doesn't charge for them. */
    public boolean wirelessPowered() {
        return wirelessPowered;
    }

    int wirelessBuses() {
        return wirelessBuses;
    }

    /** Pays for this tick's wireless buses from the energy cells: all of them, or none. */
    private void payWireless() {
        long cost = (long) wirelessBuses * com.xtri6.grimstorage.BalanceConfig.wirelessBusEnergy();
        BulkKey energy = BulkKey.flat(BulkKind.ENERGY);
        wirelessPowered = cost <= 0 || extractBulk(energy, cost, true) >= cost;
        if (cost > 0 && wirelessPowered) {
            extractBulk(energy, cost, false);
        }
    }

    boolean spendCraft() {
        if (craftBudget >= CRAFT_COST) {
            craftBudget -= CRAFT_COST;
            return true;
        }
        return false;
    }

    void refundCraft() {
        craftBudget += CRAFT_COST;
    }

    /** Called by a Machine Bus when a machine hands back a fluid or chemical it made. */
    public void onProcessingOutput(BulkKey key, long amount) {
        queue.onProcessingOutput(key, amount);
    }

    /** Called by processing interfaces when a machine hands back an output. */
    public void onProcessingOutput(ItemKey key, long amount) {
        queue.onProcessingOutput(key, amount);
    }

    /** Everything about this network worth seeing when something doesn't work, as plain text lines. */
    public List<String> debugReport() {
        return NetworkReport.of(this);
    }

    // ------------------------------------------------------------------ saving jobs with the world

    private boolean restored;
    private int lastSavedJobs = -1;

    /** Jobs and buffered items for the controller to save. */
    public net.minecraft.nbt.CompoundTag saveState(net.minecraft.core.HolderLookup.Provider registries) {
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.put("jobs", queue.save(registries));
        net.minecraft.nbt.ListTag buffered = new net.minecraft.nbt.ListTag();
        for (ItemStack s : overflow) {
            if (!s.isEmpty()) {
                buffered.add(s.save(registries));
            }
        }
        tag.put("overflow", buffered);
        return tag;
    }

    /** The first time the network is built after the world loads: picks up the jobs the controller saved. */
    private void restoreSaved() {
        if (restored || server == null) {
            return;
        }
        restored = true;
        net.minecraft.nbt.CompoundTag saved = controller.takeSavedState();
        if (saved == null) {
            return;
        }
        for (net.minecraft.nbt.Tag t : saved.getList("overflow", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            ItemStack.parse(server.registryAccess(), t).ifPresent(overflow::add);
        }
        queue.load(saved.getList("jobs", net.minecraft.nbt.Tag.TAG_COMPOUND), server.registryAccess());
    }

    // ------------------------------------------------------------------ ticking

    public void tick(ServerLevel level) {
        if (!isActive()) {
            return;
        }
        tickCount++;
        payWireless();
        if (!links.isEmpty() && (tickCount % 10 == 0 || builtEpoch != linkEpoch)) {
            linkEpoch = builtEpoch;
            refreshLinks();
        }

        if (!overflow.isEmpty()) {
            Iterator<ItemStack> it = overflow.iterator();
            List<ItemStack> keep = new ArrayList<>();
            while (it.hasNext()) {
                ItemStack s = it.next();
                long in = insert(s, false);
                if (in < s.getCount()) {
                    keep.add(s.copyWithCount(s.getCount() - (int) in));
                }
            }
            overflow.clear();
            overflow.addAll(keep);
        }

        long speed = craftSpeed();
        craftBudget = Math.min(craftBudget + speed, Math.max(CRAFT_COST, speed * 20));

        if (tickCount % 20 == 0) {
            // jobs loaded with the world find their recipes once the machines around them have loaded
            queue.resolve();
        }
        // running jobs change all the time: keep the controller marked so they are saved with the world
        if ((!jobs().isEmpty() || !overflow.isEmpty() || lastSavedJobs != jobs().size()) && tickCount % 40 == 0) {
            lastSavedJobs = jobs().size();
            controller.setChanged();
        }

        queue.tick(this::alert);

        if (tickCount % 5 == 0) {
            for (MachineLink p : processors) {
                if (!p.linkRemoved() && !p.linkPaused()) {
                    p.pullOutputs(this);
                }
            }
        }
        if (tickCount % 20 == 0) {
            for (StockKeeperBlockEntity k : keepers) {
                if (!k.isRemoved()) {
                    k.check(this, level.getGameTime());
                }
            }
            long version = allContentVersion();
            if (version != statsVersion) {
                statsVersion = version;
                CellStorage storage = CellStorage.get(server);
                for (DriveBlockEntity d : drives) {
                    if (!d.isRemoved()) {
                        d.refreshStats(storage);
                    }
                }
            }
        }
    }
}
