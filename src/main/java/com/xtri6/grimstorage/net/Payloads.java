package com.xtri6.grimstorage.net;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.xtri6.grimstorage.GrimStorage;
import com.xtri6.grimstorage.item.WirelessTerminalItem;
import com.xtri6.grimstorage.menu.BlockMenus;
import com.xtri6.grimstorage.menu.ControllerMenu;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.storage.BulkKey;
import com.xtri6.grimstorage.storage.CraftingJob;
import com.xtri6.grimstorage.storage.BulkKind;
import com.xtri6.grimstorage.storage.ItemKey;
import com.xtri6.grimstorage.storage.StorageNetwork;

import net.minecraft.core.BlockPos;
import net.minecraft.ChatFormatting;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Every custom packet. Client-bound handlers only touch the player's open menu (a common class), so none of
 * this references client-only code and it is safe on a dedicated server.
 */
public final class Payloads {
    private Payloads() {}

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> id(String name) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(GrimStorage.MODID, name));
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("5");
        r.playToClient(TerminalContents.TYPE, TerminalContents.CODEC, Payloads::onTerminalContents);
        r.playToClient(TerminalPart.TYPE, TerminalPart.CODEC, Payloads::onTerminalPart);
        r.playToClient(TerminalMachines.TYPE, TerminalMachines.CODEC, Payloads::onTerminalMachines);
        r.playToClient(ControllerStatus.TYPE, ControllerStatus.CODEC, Payloads::onControllerStatus);
        r.playToClient(TerminalJobs.TYPE, TerminalJobs.CODEC, Payloads::onTerminalJobs);
        r.playToClient(AccessInfo.TYPE, AccessInfo.CODEC, Payloads::onAccessInfo);
        r.playToClient(Preview.TYPE, Preview.CODEC, Payloads::onPreview);
        r.playToClient(Uses.TYPE, Uses.CODEC, Payloads::onUses);
        r.playToServer(UsesRequest.TYPE, UsesRequest.CODEC, Payloads::onUsesRequest);
        r.playToServer(CanMakeRequest.TYPE, CanMakeRequest.CODEC, Payloads::onCanMakeRequest);
        r.playToClient(CanMake.TYPE, CanMake.CODEC, Payloads::onCanMake);
        r.playToServer(UseCraft.TYPE, UseCraft.CODEC, Payloads::onUseCraft);
        r.playToClient(CraftAlert.TYPE, CraftAlert.CODEC, Payloads::onCraftAlert);
        r.playToServer(PreviewRequest.TYPE, PreviewRequest.CODEC, Payloads::onPreviewRequest);
        r.playToServer(MaxRequest.TYPE, MaxRequest.CODEC, Payloads::onMaxRequest);
        r.playToClient(Max.TYPE, Max.CODEC, Payloads::onMax);
        r.playToServer(AccessEdit.TYPE, AccessEdit.CODEC, Payloads::onAccessEdit);
        r.playToServer(TerminalClick.TYPE, TerminalClick.CODEC, Payloads::onTerminalClick);
        r.playToServer(TerminalCraft.TYPE, TerminalCraft.CODEC, Payloads::onTerminalCraft);
        r.playToServer(CancelJob.TYPE, CancelJob.CODEC, Payloads::onCancelJob);
        r.playToServer(JobCommand.TYPE, JobCommand.CODEC, Payloads::onJobCommand);
        r.playToServer(SetStockTarget.TYPE, SetStockTarget.CODEC, Payloads::onSetStockTarget);
        r.playToServer(DumpInventory.TYPE, DumpInventory.CODEC, Payloads::onDumpInventory);
        r.playToServer(OpenWireless.TYPE, OpenWireless.CODEC, Payloads::onOpenWireless);
        r.playToServer(ClearGrid.TYPE, ClearGrid.CODEC, Payloads::onClearGrid);
        r.playToServer(ToggleExport.TYPE, ToggleExport.CODEC, Payloads::onToggleExport);
        r.playToServer(TerminalBulkClick.TYPE, TerminalBulkClick.CODEC, Payloads::onTerminalBulkClick);
        r.playToServer(TerminalXp.TYPE, TerminalXp.CODEC, Payloads::onTerminalXp);
        r.playToServer(BusSetting.TYPE, BusSetting.CODEC, Payloads::onBusSetting);
        r.playToServer(SetGhosts.TYPE, SetGhosts.CODEC, Payloads::onSetGhosts);
        r.playToServer(FillGrid.TYPE, FillGrid.CODEC, Payloads::onFillGrid);
        r.playToServer(WriteCard.TYPE, WriteCard.CODEC, Payloads::onWriteCard);
        r.playToServer(PreferRecipe.TYPE, PreferRecipe.CODEC, Payloads::onPreferRecipe);
    }

    // ------------------------------------------------------------------ server -> client

    public static final StreamCodec<RegistryFriendlyByteBuf, TerminalMenu.Entry> ENTRY = StreamCodec.composite(
            ItemKey.STREAM_CODEC, TerminalMenu.Entry::key, ByteBufCodecs.VAR_LONG, TerminalMenu.Entry::count,
            ByteBufCodecs.BOOL, TerminalMenu.Entry::craftable, ByteBufCodecs.BOOL, TerminalMenu.Entry::learned, ByteBufCodecs.VAR_LONG,
            TerminalMenu.Entry::added, TerminalMenu.Entry::new);
    public static final StreamCodec<RegistryFriendlyByteBuf, TerminalMenu.BulkEntry> BULK = StreamCodec.composite(
            BulkKey.STREAM_CODEC, TerminalMenu.BulkEntry::key, ByteBufCodecs.VAR_LONG, TerminalMenu.BulkEntry::amount,
            TerminalMenu.BulkEntry::new);

    /**
     * The terminal's totals. Sent after any {@link TerminalPart}s of the same update: when it arrives the update is
     * complete, and the screen switches to the new lists.
     */
    public record TerminalContents(int containerId, boolean online, long used, long capacity, long[] bulkStats)
            implements CustomPacketPayload {
        public static final Type<TerminalContents> TYPE = id("terminal_contents");
        public static final StreamCodec<RegistryFriendlyByteBuf, TerminalContents> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId);
                    buf.writeBoolean(p.online);
                    buf.writeVarLong(p.used);
                    buf.writeVarLong(p.capacity);
                    buf.writeVarInt(p.bulkStats.length);
                    for (long l : p.bulkStats) {
                        buf.writeVarLong(l);
                    }
                },
                buf -> {
                    int id = buf.readVarInt();
                    boolean online = buf.readBoolean();
                    long used = buf.readVarLong();
                    long cap = buf.readVarLong();
                    long[] stats = new long[buf.readVarInt()];
                    for (int i = 0; i < stats.length; i++) {
                        stats[i] = buf.readVarLong();
                    }
                    return new TerminalContents(id, online, used, cap, stats);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** An item the terminal hasn't been told about yet, and the number later updates use for it. */
    public record NewEntry(int id, TerminalMenu.Entry entry) {
        public static final StreamCodec<RegistryFriendlyByteBuf, NewEntry> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, NewEntry::id, ENTRY, NewEntry::entry, NewEntry::new);
    }

    /** New numbers for an item the terminal already has. */
    public record EntryChange(int id, long count, boolean craftable, boolean learned, long added) {
        public static final StreamCodec<RegistryFriendlyByteBuf, EntryChange> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, EntryChange::id, ByteBufCodecs.VAR_LONG, EntryChange::count, ByteBufCodecs.BOOL, EntryChange::craftable,
                ByteBufCodecs.BOOL, EntryChange::learned, ByteBufCodecs.VAR_LONG, EntryChange::added, EntryChange::new);
    }

    /** One slice of a terminal update, made and read by {@link com.xtri6.grimstorage.menu.TerminalSync}. */
    public record TerminalPart(int containerId, List<NewEntry> added, List<EntryChange> changed, List<Integer> removed, boolean clearBulk,
                               List<TerminalMenu.BulkEntry> bulk) implements CustomPacketPayload {
        public static final Type<TerminalPart> TYPE = id("terminal_part");
        public static final StreamCodec<RegistryFriendlyByteBuf, TerminalPart> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TerminalPart::containerId, NewEntry.CODEC.apply(ByteBufCodecs.list()), TerminalPart::added,
                EntryChange.CODEC.apply(ByteBufCodecs.list()), TerminalPart::changed,
                ByteBufCodecs.VAR_INT.<RegistryFriendlyByteBuf>cast().apply(ByteBufCodecs.list()), TerminalPart::removed,
                ByteBufCodecs.BOOL, TerminalPart::clearBulk, BULK.apply(ByteBufCodecs.list()), TerminalPart::bulk, TerminalPart::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** A machine on the network (or {@code count} of the same), and the items it makes by their terminal numbers. */
    public record MachineView(int icon, Component name, int count, List<BlockPos> where, List<Integer> items, List<BulkKey> bulk) {
        public static final StreamCodec<RegistryFriendlyByteBuf, MachineView> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, MachineView::icon, ComponentSerialization.STREAM_CODEC, MachineView::name,
                ByteBufCodecs.VAR_INT, MachineView::count,
                BlockPos.STREAM_CODEC.<RegistryFriendlyByteBuf>cast().apply(ByteBufCodecs.list()), MachineView::where,
                ByteBufCodecs.VAR_INT.<RegistryFriendlyByteBuf>cast().apply(ByteBufCodecs.list()), MachineView::items,
                BulkKey.STREAM_CODEC.apply(ByteBufCodecs.list()), MachineView::bulk, MachineView::new);
    }

    /** The network's machines, for the Craftable tab. {@code first} starts the list over. */
    public record TerminalMachines(int containerId, boolean first, List<MachineView> machines) implements CustomPacketPayload {
        public static final Type<TerminalMachines> TYPE = id("terminal_machines");
        public static final StreamCodec<RegistryFriendlyByteBuf, TerminalMachines> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TerminalMachines::containerId, ByteBufCodecs.BOOL, TerminalMachines::first,
                MachineView.CODEC.apply(ByteBufCodecs.list()), TerminalMachines::machines, TerminalMachines::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record JobInfo(UUID id, ItemStack icon, long amount, Component status, float progress, String source, int priority,
                          boolean paused) {
        public static final StreamCodec<RegistryFriendlyByteBuf, JobInfo> CODEC = StreamCodec.of(
                (buf, j) -> {
                    UUIDUtil.STREAM_CODEC.encode(buf, j.id);
                    ItemStack.STREAM_CODEC.encode(buf, j.icon);
                    buf.writeVarLong(j.amount);
                    ComponentSerialization.STREAM_CODEC.encode(buf, j.status);
                    buf.writeFloat(j.progress);
                    buf.writeUtf(j.source);
                    buf.writeVarInt(j.priority);
                    buf.writeBoolean(j.paused);
                },
                buf -> new JobInfo(UUIDUtil.STREAM_CODEC.decode(buf), ItemStack.STREAM_CODEC.decode(buf), buf.readVarLong(),
                        ComponentSerialization.STREAM_CODEC.decode(buf), buf.readFloat(), buf.readUtf(), buf.readVarInt(), buf.readBoolean()));
    }

    /** Pause / resume a job or move it in the queue (see {@link StorageNetwork.JobAction}). */
    public record JobCommand(int containerId, UUID job, int action) implements CustomPacketPayload {
        public static final Type<JobCommand> TYPE = id("job_command");
        public static final StreamCodec<RegistryFriendlyByteBuf, JobCommand> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, JobCommand::containerId, UUIDUtil.STREAM_CODEC, JobCommand::job, ByteBufCodecs.VAR_INT,
                JobCommand::action, JobCommand::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** One step of a running job, for the terminal's crafting tab. */
    public record StepView(ItemStack output, boolean processing, long total, long finished, long inMachines, Component machine) {
        public static final StreamCodec<RegistryFriendlyByteBuf, StepView> CODEC = StreamCodec.composite(
                ItemStack.STREAM_CODEC, StepView::output, ByteBufCodecs.BOOL, StepView::processing, ByteBufCodecs.VAR_LONG, StepView::total,
                ByteBufCodecs.VAR_LONG, StepView::finished, ByteBufCodecs.VAR_LONG, StepView::inMachines,
                ComponentSerialization.STREAM_CODEC, StepView::machine, StepView::new);
    }

    /** A running job with every step, for the terminal's crafting tab. */
    public record JobView(JobInfo info, List<StepView> steps) {
        public static final StreamCodec<RegistryFriendlyByteBuf, JobView> CODEC = StreamCodec.composite(
                JobInfo.CODEC, JobView::info, StepView.CODEC.apply(ByteBufCodecs.list()), JobView::steps, JobView::new);
    }

    public record TerminalJobs(int containerId, List<JobView> jobs) implements CustomPacketPayload {
        public static final Type<TerminalJobs> TYPE = id("terminal_jobs");
        public static final StreamCodec<RegistryFriendlyByteBuf, TerminalJobs> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TerminalJobs::containerId, JobView.CODEC.apply(ByteBufCodecs.list()), TerminalJobs::jobs, TerminalJobs::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record ControllerStatus(int containerId, boolean active, Component problem, long used, long capacity, long singular, int types,
                                   int cells, int drives, int members, List<JobInfo> jobs, long[] bulkStats) implements CustomPacketPayload {
        public static final Type<ControllerStatus> TYPE = id("controller_status");
        public static final StreamCodec<RegistryFriendlyByteBuf, ControllerStatus> CODEC = StreamCodec.of(
                (buf, s) -> {
                    buf.writeVarInt(s.containerId);
                    buf.writeBoolean(s.active);
                    ComponentSerialization.STREAM_CODEC.encode(buf, s.problem);
                    buf.writeVarLong(s.used);
                    buf.writeVarLong(s.capacity);
                    buf.writeVarLong(s.singular);
                    buf.writeVarInt(s.types);
                    buf.writeVarInt(s.cells);
                    buf.writeVarInt(s.drives);
                    buf.writeVarInt(s.members);
                    buf.writeVarInt(s.jobs.size());
                    for (JobInfo j : s.jobs) {
                        JobInfo.CODEC.encode(buf, j);
                    }
                    buf.writeVarInt(s.bulkStats.length);
                    for (long l : s.bulkStats) {
                        buf.writeVarLong(l);
                    }
                },
                buf -> {
                    int id = buf.readVarInt();
                    boolean active = buf.readBoolean();
                    Component problem = ComponentSerialization.STREAM_CODEC.decode(buf);
                    long used = buf.readVarLong();
                    long cap = buf.readVarLong();
                    long singular = buf.readVarLong();
                    int types = buf.readVarInt();
                    int cells = buf.readVarInt();
                    int drives = buf.readVarInt();
                    int members = buf.readVarInt();
                    int n = buf.readVarInt();
                    List<JobInfo> jobs = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) {
                        jobs.add(JobInfo.CODEC.decode(buf));
                    }
                    long[] bulk = new long[buf.readVarInt()];
                    for (int i = 0; i < bulk.length; i++) {
                        bulk[i] = buf.readVarLong();
                    }
                    return new ControllerStatus(id, active, problem, used, cap, singular, types, cells, drives, members, jobs, bulk);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onTerminalPart(TerminalPart p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.clientSync.accept(p);
        }
    }

    private static void onTerminalContents(TerminalContents p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.clientSync.commit(m);
            m.clientOnline = p.online();
            m.clientUsed = p.used();
            m.clientCapacity = p.capacity();
            if (p.bulkStats().length == m.clientBulkStats.length) {
                m.clientBulkStats = p.bulkStats();
            }
            m.clientRevision++;
        }
    }

    private static void onTerminalMachines(TerminalMachines p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.clientSync.accept(m, p);
        }
    }

    private static void onTerminalJobs(TerminalJobs p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.clientJobs = p.jobs();
        }
    }

    private static void onControllerStatus(ControllerStatus p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof ControllerMenu m && m.containerId == p.containerId()) {
            m.clientStatus = p;
        }
    }

    // ------------------------------------------------------------------ client -> server

    /** {@code number}: the one the item has in the terminal's list, or -1 with the item itself in {@code key}. */
    public record TerminalClick(int containerId, int number, ItemStack key, int action) implements CustomPacketPayload {
        public static final Type<TerminalClick> TYPE = id("terminal_click");
        public static final StreamCodec<RegistryFriendlyByteBuf, TerminalClick> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TerminalClick::containerId, ByteBufCodecs.VAR_INT, TerminalClick::number, ItemStack.OPTIONAL_STREAM_CODEC, TerminalClick::key,
                ByteBufCodecs.VAR_INT, TerminalClick::action, TerminalClick::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record TerminalCraft(int containerId, ItemStack key, int amount) implements CustomPacketPayload {
        public static final Type<TerminalCraft> TYPE = id("terminal_craft");
        public static final StreamCodec<RegistryFriendlyByteBuf, TerminalCraft> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TerminalCraft::containerId, ItemStack.STREAM_CODEC, TerminalCraft::key,
                ByteBufCodecs.VAR_INT, TerminalCraft::amount, TerminalCraft::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record CancelJob(int containerId, UUID job) implements CustomPacketPayload {
        public static final Type<CancelJob> TYPE = id("cancel_job");
        public static final StreamCodec<RegistryFriendlyByteBuf, CancelJob> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CancelJob::containerId, UUIDUtil.STREAM_CODEC, CancelJob::job, CancelJob::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record SetStockTarget(int containerId, int rule, int target) implements CustomPacketPayload {
        public static final Type<SetStockTarget> TYPE = id("set_stock_target");
        public static final StreamCodec<RegistryFriendlyByteBuf, SetStockTarget> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SetStockTarget::containerId, ByteBufCodecs.VAR_INT, SetStockTarget::rule,
                ByteBufCodecs.VAR_INT, SetStockTarget::target, SetStockTarget::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** The wireless terminal key: open the terminal in whichever hand is holding one. */
    public record OpenWireless() implements CustomPacketPayload {
        public static final Type<OpenWireless> TYPE = id("open_wireless");
        public static final StreamCodec<RegistryFriendlyByteBuf, OpenWireless> CODEC = StreamCodec.unit(new OpenWireless());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record DumpInventory() implements CustomPacketPayload {
        public static final Type<DumpInventory> TYPE = id("dump_inventory");
        public static final StreamCodec<RegistryFriendlyByteBuf, DumpInventory> CODEC = StreamCodec.unit(new DumpInventory());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record ToggleExport(int containerId, int kind) implements CustomPacketPayload {
        public static final Type<ToggleExport> TYPE = id("toggle_export");
        public static final StreamCodec<RegistryFriendlyByteBuf, ToggleExport> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ToggleExport::containerId, ByteBufCodecs.VAR_INT, ToggleExport::kind, ToggleExport::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onToggleExport(ToggleExport p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof BlockMenus.Filter m && m.containerId == p.containerId()
                && p.kind() >= 0 && p.kind() < BulkKind.values().length) {
            m.toggleExport(BulkKind.values()[p.kind()]);
        }
    }

    /** Experience view: 0 = take one level, 1 = take ten levels, 2 = store all of your XP. */
    public record TerminalXp(int containerId, int action) implements CustomPacketPayload {
        public static final Type<TerminalXp> TYPE = id("terminal_xp");
        public static final StreamCodec<RegistryFriendlyByteBuf, TerminalXp> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TerminalXp::containerId, ByteBufCodecs.VAR_INT, TerminalXp::action, TerminalXp::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onTerminalXp(TerminalXp p, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.handleXp(sp, p.action());
        }
    }

    /** Import/Export Bus screen: a button was pressed (see {@link com.xtri6.grimstorage.menu.BlockMenus.Bus#press}). */
    public record BusSetting(int containerId, int button) implements CustomPacketPayload {
        public static final Type<BusSetting> TYPE = id("bus_setting");
        public static final StreamCodec<RegistryFriendlyByteBuf, BusSetting> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, BusSetting::containerId, ByteBufCodecs.VAR_INT, BusSetting::button, BusSetting::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onBusSetting(BusSetting p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof BlockMenus.Bus m && m.containerId == p.containerId()) {
            m.press(p.button(), (net.minecraft.server.level.ServerPlayer) ctx.player());
        }
    }

    /** A click in the terminal's fluid/chemical view, with whatever container is on the cursor. */
    public record TerminalBulkClick(int containerId, int kind, java.util.Optional<BulkKey> key) implements CustomPacketPayload {
        public static final Type<TerminalBulkClick> TYPE = id("terminal_bulk_click");
        public static final StreamCodec<RegistryFriendlyByteBuf, TerminalBulkClick> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TerminalBulkClick::containerId, ByteBufCodecs.VAR_INT, TerminalBulkClick::kind,
                ByteBufCodecs.optional(BulkKey.STREAM_CODEC), TerminalBulkClick::key, TerminalBulkClick::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onTerminalBulkClick(TerminalBulkClick p, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()
                && p.kind() >= 0 && p.kind() < BulkKind.values().length) {
            m.handleBulkClick(sp, BulkKind.values()[p.kind()], p.key().orElse(null));
        }
    }

    /** A craft you ordered is done (or has been stuck for a while). */
    public record CraftAlert(ItemStack icon, long amount, boolean done, Component detail) implements CustomPacketPayload {
        public static final Type<CraftAlert> TYPE = id("craft_alert");
        public static final StreamCodec<RegistryFriendlyByteBuf, CraftAlert> CODEC = StreamCodec.composite(
                ItemStack.STREAM_CODEC, CraftAlert::icon, ByteBufCodecs.VAR_LONG, CraftAlert::amount, ByteBufCodecs.BOOL, CraftAlert::done,
                ComponentSerialization.STREAM_CODEC, CraftAlert::detail, CraftAlert::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onCraftAlert(CraftAlert p, IPayloadContext ctx) {
        if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) {
            com.xtri6.grimstorage.client.CraftToast.show(p);
        }
    }

    /** Terminal: what ordering this would do, before you confirm. */
    public record PreviewRequest(int containerId, ItemStack key, int amount) implements CustomPacketPayload {
        public static final Type<PreviewRequest> TYPE = id("preview_request");
        public static final StreamCodec<RegistryFriendlyByteBuf, PreviewRequest> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, PreviewRequest::containerId, ItemStack.STREAM_CODEC, PreviewRequest::key, ByteBufCodecs.VAR_INT,
                PreviewRequest::amount, PreviewRequest::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** One line of a preview: an item and an amount, with what makes it (for steps). */
    public record PreviewLine(ItemStack item, long amount, Component by) {
        public static final StreamCodec<RegistryFriendlyByteBuf, PreviewLine> CODEC = StreamCodec.composite(
                ItemStack.OPTIONAL_STREAM_CODEC, PreviewLine::item, ByteBufCodecs.VAR_LONG, PreviewLine::amount, ComponentSerialization.STREAM_CODEC,
                PreviewLine::by, PreviewLine::new);
    }

    public record Preview(int containerId, int amount, boolean ok, List<PreviewLine> steps, List<PreviewLine> used, List<PreviewLine> missing,
                          int seconds) implements CustomPacketPayload {
        public static final Type<Preview> TYPE = id("preview");
        public static final StreamCodec<RegistryFriendlyByteBuf, Preview> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId);
                    buf.writeVarInt(p.amount);
                    buf.writeBoolean(p.ok);
                    PreviewLine.CODEC.apply(ByteBufCodecs.list()).encode(buf, p.steps);
                    PreviewLine.CODEC.apply(ByteBufCodecs.list()).encode(buf, p.used);
                    PreviewLine.CODEC.apply(ByteBufCodecs.list()).encode(buf, p.missing);
                    buf.writeVarInt(p.seconds);
                },
                buf -> new Preview(buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), PreviewLine.CODEC.apply(ByteBufCodecs.list()).decode(buf),
                        PreviewLine.CODEC.apply(ByteBufCodecs.list()).decode(buf), PreviewLine.CODEC.apply(ByteBufCodecs.list()).decode(buf),
                        buf.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Asks what the network can make out of an item. */
    public record UsesRequest(int containerId, ItemStack key) implements CustomPacketPayload {
        public static final Type<UsesRequest> TYPE = id("uses_request");
        public static final StreamCodec<RegistryFriendlyByteBuf, UsesRequest> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, UsesRequest::containerId, ItemStack.STREAM_CODEC, UsesRequest::key, UsesRequest::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * One recipe that takes the item. {@code made} is what a run makes, the main thing first; {@code other} is what
     * else it takes (a fluid or chemical has an empty item and its name in {@code by}); {@code runs} is how often
     * storage covers it now.
     */
    public record UseView(Component machine, ItemStack machineIcon, int machines, long perRun, long runs, boolean ready,
                          List<PreviewLine> made, List<PreviewLine> other) {
        public static final StreamCodec<RegistryFriendlyByteBuf, UseView> CODEC = StreamCodec.of(
                (buf, u) -> {
                    ComponentSerialization.STREAM_CODEC.encode(buf, u.machine);
                    ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, u.machineIcon);
                    buf.writeVarInt(u.machines);
                    buf.writeVarLong(u.perRun);
                    buf.writeVarLong(u.runs);
                    buf.writeBoolean(u.ready);
                    PreviewLine.CODEC.apply(ByteBufCodecs.list()).encode(buf, u.made);
                    PreviewLine.CODEC.apply(ByteBufCodecs.list()).encode(buf, u.other);
                },
                buf -> new UseView(ComponentSerialization.STREAM_CODEC.decode(buf), ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readVarInt(),
                        buf.readVarLong(), buf.readVarLong(), buf.readBoolean(), PreviewLine.CODEC.apply(ByteBufCodecs.list()).decode(buf),
                        PreviewLine.CODEC.apply(ByteBufCodecs.list()).decode(buf)));
    }

    /** What the network can make out of an item. {@code list} names this answer when one of its lines is ordered. */
    public record Uses(int containerId, int list, long free, int total, List<UseView> uses) implements CustomPacketPayload {
        public static final Type<Uses> TYPE = id("uses");
        public static final StreamCodec<RegistryFriendlyByteBuf, Uses> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Uses::containerId, ByteBufCodecs.VAR_INT, Uses::list, ByteBufCodecs.VAR_LONG, Uses::free,
                ByteBufCodecs.VAR_INT, Uses::total, UseView.CODEC.apply(ByteBufCodecs.list()), Uses::uses, Uses::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Orders one line of a {@link Uses} answer, using up {@code amount} of the item (0: all there is). */
    public record UseCraft(int containerId, int list, int line, int amount) implements CustomPacketPayload {
        public static final Type<UseCraft> TYPE = id("use_craft");
        public static final StreamCodec<RegistryFriendlyByteBuf, UseCraft> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, UseCraft::containerId, ByteBufCodecs.VAR_INT, UseCraft::list, ByteBufCodecs.VAR_INT, UseCraft::line,
                ByteBufCodecs.VAR_INT, UseCraft::amount, UseCraft::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** The Craftable tab is open: what can be made right now? Answered only when that changed. */
    public record CanMakeRequest(int containerId) implements CustomPacketPayload {
        public static final Type<CanMakeRequest> TYPE = id("can_make_request");
        public static final StreamCodec<RegistryFriendlyByteBuf, CanMakeRequest> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CanMakeRequest::containerId, CanMakeRequest::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record CanMake(int containerId, java.util.BitSet items) implements CustomPacketPayload {
        public static final Type<CanMake> TYPE = id("can_make");
        public static final StreamCodec<RegistryFriendlyByteBuf, CanMake> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CanMake::containerId,
                StreamCodec.of(net.minecraft.network.FriendlyByteBuf::writeBitSet, net.minecraft.network.FriendlyByteBuf::readBitSet), CanMake::items,
                CanMake::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onCanMakeRequest(CanMakeRequest p, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            java.util.BitSet now = m.canMake();
            if (now != null) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp, new CanMake(p.containerId(), now));
            }
        }
    }

    private static void onCanMake(CanMake p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.clientCanMake = p.items();
        }
    }

    private static void onUsesRequest(UsesRequest p, IPayloadContext ctx) {
        ItemKey key = ItemKey.of(p.key());
        if (key != null && ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            Uses uses = m.uses(key);
            if (uses != null) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp, uses);
            }
        }
    }

    private static void onUses(Uses p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.clientUses = p;
        }
    }

    private static void onUseCraft(UseCraft p, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.handleUseCraft(sp, p.list(), p.line(), p.amount());
        }
    }

    /** The order window: how many of this can be made at most? Answered when that number is new. */
    public record MaxRequest(int containerId, ItemStack key) implements CustomPacketPayload {
        public static final Type<MaxRequest> TYPE = id("max_request");
        public static final StreamCodec<RegistryFriendlyByteBuf, MaxRequest> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, MaxRequest::containerId, ItemStack.STREAM_CODEC, MaxRequest::key, MaxRequest::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record Max(int containerId, ItemStack key, int max) implements CustomPacketPayload {
        public static final Type<Max> TYPE = id("max");
        public static final StreamCodec<RegistryFriendlyByteBuf, Max> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Max::containerId, ItemStack.STREAM_CODEC, Max::key, ByteBufCodecs.VAR_INT, Max::max, Max::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onMaxRequest(MaxRequest p, IPayloadContext ctx) {
        ItemKey key = ItemKey.of(p.key());
        if (key != null && ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.findMax(key);
        }
    }

    private static void onMax(Max p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.clientMax = p.max();
            m.clientMaxOf = ItemKey.of(p.key());
        }
    }

    private static void onPreviewRequest(PreviewRequest p, IPayloadContext ctx) {
        ItemKey key = ItemKey.of(p.key());
        if (key != null && ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            Preview preview = m.preview(key, Math.max(1, Math.min(1_000_000, p.amount())));
            com.xtri6.grimstorage.GrimStorage.LOGGER.debug("craft preview for {} x{}: {}", key, p.amount(), preview == null ? "no network" : preview.ok());
            if (preview != null) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp, preview);
            }
        }
    }

    private static void onPreview(Preview p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.clientPreview = p;
        }
    }

    /** Controller screen: who owns the network and who else may use it. */
    public record AccessInfo(int containerId, String owner, boolean canManage, boolean open, List<String> trusted) implements CustomPacketPayload {
        public static final Type<AccessInfo> TYPE = id("access_info");
        public static final StreamCodec<RegistryFriendlyByteBuf, AccessInfo> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, AccessInfo::containerId, ByteBufCodecs.STRING_UTF8, AccessInfo::owner, ByteBufCodecs.BOOL, AccessInfo::canManage,
                ByteBufCodecs.BOOL, AccessInfo::open, ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list(256)), AccessInfo::trusted, AccessInfo::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Controller screen: trust or untrust a player, open or close the network, or claim it. */
    public record AccessEdit(int containerId, int action, String name) implements CustomPacketPayload {
        public static final int TRUST = 0;
        public static final int UNTRUST = 1;
        public static final int TOGGLE_OPEN = 2;
        public static final int CLAIM = 3;
        public static final Type<AccessEdit> TYPE = id("access_edit");
        public static final StreamCodec<RegistryFriendlyByteBuf, AccessEdit> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, AccessEdit::containerId, ByteBufCodecs.VAR_INT, AccessEdit::action, ByteBufCodecs.stringUtf8(32), AccessEdit::name,
                AccessEdit::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onAccessInfo(AccessInfo p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof ControllerMenu m && m.containerId == p.containerId()) {
            m.clientAccess = p;
        }
    }

    private static void onAccessEdit(AccessEdit p, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof ControllerMenu m && m.containerId == p.containerId()) {
            m.editAccess(sp, p.action(), p.name());
        }
    }

    /** JEI: set ghost slots (filters, card editors). */
    public record SetGhosts(int containerId, boolean clear, List<Integer> slots, List<ItemStack> stacks) implements CustomPacketPayload {
        public static final Type<SetGhosts> TYPE = id("set_ghosts");
        public static final StreamCodec<RegistryFriendlyByteBuf, SetGhosts> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SetGhosts::containerId, ByteBufCodecs.BOOL, SetGhosts::clear,
                ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(64)), SetGhosts::slots,
                ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(64)), SetGhosts::stacks, SetGhosts::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** JEI's + button on the terminal: fill the crafting grid; each slot lists the items that would do. */
    public record FillGrid(int containerId, boolean topUp, List<List<ItemStack>> options) implements CustomPacketPayload {
        public static final Type<FillGrid> TYPE = id("fill_grid");
        public static final StreamCodec<RegistryFriendlyByteBuf, FillGrid> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, FillGrid::containerId, ByteBufCodecs.BOOL, FillGrid::topUp,
                ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(64)).apply(ByteBufCodecs.list(9)), FillGrid::options, FillGrid::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Terminal: write the crafting grid's recipe onto a Recipe Card from the player's inventory. */
    public record WriteCard(int containerId) implements CustomPacketPayload {
        public static final Type<WriteCard> TYPE = id("write_card");
        public static final StreamCodec<RegistryFriendlyByteBuf, WriteCard> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, WriteCard::containerId, WriteCard::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onSetGhosts(SetGhosts p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof com.xtri6.grimstorage.menu.GrimMenu m && m.containerId == p.containerId()) {
            m.setGhosts(p.clear(), p.slots(), p.stacks());
        }
    }

    private static void onFillGrid(FillGrid p, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.fillGrid(sp, p.options(), p.topUp());
        }
    }

    /** A recipe viewer's + button: the crafting recipe that was picked, in case its items can make something else too. */
    public record PreferRecipe(int containerId, net.minecraft.resources.ResourceLocation recipe) implements CustomPacketPayload {
        public static final Type<PreferRecipe> TYPE = id("prefer_recipe");
        public static final StreamCodec<RegistryFriendlyByteBuf, PreferRecipe> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, PreferRecipe::containerId, net.minecraft.resources.ResourceLocation.STREAM_CODEC, PreferRecipe::recipe,
                PreferRecipe::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onPreferRecipe(PreferRecipe p, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu.containerId == p.containerId()
                && sp.level().getRecipeManager().byKey(p.recipe()).filter(h -> h.value() instanceof net.minecraft.world.item.crafting.CraftingRecipe).isPresent()) {
            if (sp.containerMenu instanceof TerminalMenu m) {
                m.prefer(sp, p.recipe());
            } else if (sp.containerMenu instanceof com.xtri6.grimstorage.menu.CardMenus.Recipe) {
                com.xtri6.grimstorage.menu.GridRecipes.prefer(sp, p.recipe());
            }
        }
    }

    private static void onWriteCard(WriteCard p, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.writeCard(sp);
        }
    }

    public record ClearGrid(int containerId) implements CustomPacketPayload {
        public static final Type<ClearGrid> TYPE = id("clear_grid");
        public static final StreamCodec<RegistryFriendlyByteBuf, ClearGrid> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ClearGrid::containerId, ClearGrid::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void onClearGrid(ClearGrid p, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.clearGrid(sp);
        }
    }

    private static void onTerminalClick(TerminalClick p, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m && m.containerId == p.containerId()) {
            m.handleClick(sp, p.number(), ItemKey.of(p.key()), p.action());
        }
    }

    private static void onTerminalCraft(TerminalCraft p, IPayloadContext ctx) {
        ItemKey key = ItemKey.of(p.key());
        if (key != null && ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof TerminalMenu m
                && m.containerId == p.containerId()) {
            m.handleCraft(sp, key, p.amount());
        }
    }

    private static void onCancelJob(CancelJob p, IPayloadContext ctx) {
        StorageNetwork net = menuNetwork(ctx, p.containerId());
        if (net != null && mayControlJob(ctx.player(), net, p.job())) {
            net.cancel(p.job());
        }
    }

    private static void onJobCommand(JobCommand p, IPayloadContext ctx) {
        StorageNetwork net = menuNetwork(ctx, p.containerId());
        StorageNetwork.JobAction[] all = StorageNetwork.JobAction.values();
        if (net != null && p.action() >= 0 && p.action() < all.length && mayControlJob(ctx.player(), net, p.job())) {
            net.jobAction(p.job(), all[p.action()]);
        }
    }

    private static StorageNetwork menuNetwork(IPayloadContext ctx, int containerId) {
        if (ctx.player().containerMenu instanceof ControllerMenu m && m.containerId == containerId) {
            return m.network();
        } else if (ctx.player().containerMenu instanceof TerminalMenu m && m.containerId == containerId) {
            return m.network();
        }
        return null;
    }

    /**
     * Only the player who ordered a job may cancel, pause or re-order it. The network owner and server
     * operators can always manage every job on the network.
     */
    private static boolean mayControlJob(Player player, StorageNetwork net, UUID jobId) {
        if (!(player instanceof ServerPlayer sp)) {
            return false;
        }
        String name = sp.getGameProfile().getName();
        // the owner by UUID, so a name change doesn't lock them out
        if (sp.hasPermissions(2) || sp.getUUID().equals(net.controller().owner())) {
            return true;
        }
        for (CraftingJob job : net.jobs()) {
            if (job.id().equals(jobId)) {
                return job.source() == null || job.source().isEmpty() || job.source().equals(name);
            }
        }
        return false;
    }

    private static void onSetStockTarget(SetStockTarget p, IPayloadContext ctx) {
        if (ctx.player().containerMenu instanceof BlockMenus.StockKeeper m && m.containerId == p.containerId()) {
            m.setTarget(p.rule(), p.target());
        }
        if (ctx.player().containerMenu instanceof BlockMenus.Emitter m && m.containerId == p.containerId()) {
            m.setAmount(p.target());
        }
    }

    /** The "dump inventory" key: sends your main inventory (not hotbar or armor) into the network. */
    private static void onOpenWireless(OpenWireless p, IPayloadContext ctx) {
        if (!(ctx.player() instanceof ServerPlayer sp)) {
            return;
        }
        for (InteractionHand hand : InteractionHand.values()) {
            if (sp.getItemInHand(hand).getItem() instanceof WirelessTerminalItem item) {
                // same checks and messages as right-clicking the terminal
                item.use(sp.level(), sp, hand);
                return;
            }
        }
    }

    private static void onDumpInventory(DumpInventory p, IPayloadContext ctx) {
        if (!(ctx.player() instanceof ServerPlayer sp)) {
            return;
        }
        StorageNetwork net = WirelessTerminalItem.findCarried(sp);
        if (net == null) {
            sp.displayClientMessage(Component.translatable("message.grimstorage.dump.no_terminal").withStyle(ChatFormatting.RED), true);
            return;
        }
        int moved = 0;
        for (int i = 9; i < 36; i++) {
            ItemStack s = sp.getInventory().getItem(i);
            if (s.isEmpty() || s.getItem() instanceof WirelessTerminalItem) {
                continue;
            }
            long in = net.insert(s, false);
            if (in > 0) {
                moved += (int) in;
                s.shrink((int) in);
            }
        }
        sp.getInventory().setChanged();
        sp.displayClientMessage(Component.translatable("message.grimstorage.dump.done", moved).withStyle(ChatFormatting.AQUA), true);
    }
}
