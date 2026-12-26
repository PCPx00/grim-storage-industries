package com.xtri6.grimstorage.menu;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.xtri6.grimstorage.GrimStorage;
import com.xtri6.grimstorage.net.Payloads;
import com.xtri6.grimstorage.net.Payloads.TerminalPart;
import com.xtri6.grimstorage.storage.ItemKey;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

/**
 * Keeps an open terminal's item list up to date by sending only what changed. Every item gets a number the first time
 * it is sent; later count changes and removals name that number instead of sending the whole item again.
 */
public final class TerminalSync {
    private TerminalSync() {}

    /** About 192 KB a packet. */
    private static final int BUDGET = 192 * 1024;
    /** One item or fluid with more data than this is left out of the list rather than risking the connection. */
    private static final int MAX_ONE = 1024 * 1024;
    /** The most bytes a count change / a removal can take. */
    private static final int COUNT_BYTES = 27;
    private static final int REMOVED_BYTES = 5;

    /** Server side: what this player's terminal has been told so far. */
    public static final class Sender {
        private record Sent(int id, TerminalMenu.Entry entry) {}

        private final Map<ItemKey, Sent> sent = new HashMap<>();
        /** Items that can't be sent (another mod's data fails to encode, or is enormous). */
        private final Set<ItemKey> unsendable = new HashSet<>();
        private List<TerminalMenu.BulkEntry> sentBulk = List.of();
        private int nextId;

        /** The packets that bring the client from the last update to this one. Empty if nothing changed. */
        public List<TerminalPart> update(int containerId, List<TerminalMenu.Entry> entries, List<TerminalMenu.BulkEntry> bulk,
                                         RegistryAccess access) {
            Packer out = new Packer(containerId, access);
            try {
                Set<ItemKey> present = new HashSet<>(entries.size() * 2);
                for (TerminalMenu.Entry e : entries) {
                    present.add(e.key());
                }
                for (Iterator<Map.Entry<ItemKey, Sent>> it = sent.entrySet().iterator(); it.hasNext();) {
                    Map.Entry<ItemKey, Sent> s = it.next();
                    if (!present.contains(s.getKey())) {
                        out.room(REMOVED_BYTES).removed().add(s.getValue().id());
                        it.remove();
                    }
                }
                unsendable.retainAll(present);
                for (TerminalMenu.Entry e : entries) {
                    Sent old = sent.get(e.key());
                    if (old != null) {
                        if (!same(old.entry(), e)) {
                            out.room(COUNT_BYTES).changed().add(new Payloads.EntryChange(old.id(), e.count(), e.craftable(), e.learned(), e.added()));
                            sent.put(e.key(), new Sent(old.id(), e));
                        }
                    } else if (!unsendable.contains(e.key())) {
                        int size = out.measure(Payloads.ENTRY, e, e.key());
                        if (size < 0) {
                            unsendable.add(e.key());
                            continue;
                        }
                        int id = nextId++;
                        out.room(size + REMOVED_BYTES).added().add(new Payloads.NewEntry(id, e));
                        sent.put(e.key(), new Sent(id, e));
                    }
                }
                // fluids, energy and so on: a short list, sent whole when any of it changed
                if (!bulk.equals(sentBulk)) {
                    sentBulk = List.copyOf(bulk);
                    out.startBulk();
                    for (TerminalMenu.BulkEntry b : bulk) {
                        int size = out.measure(Payloads.BULK, b, b.key());
                        if (size >= 0) {
                            out.room(size).bulk().add(b);
                        }
                    }
                }
                return out.parts;
            } finally {
                out.scratch.release();
            }
        }

        private static boolean same(TerminalMenu.Entry a, TerminalMenu.Entry b) {
            return a.count() == b.count() && a.craftable() == b.craftable() && a.learned() == b.learned() && a.added() == b.added();
        }
    }

    /** Fills packets up to the budget, starting another when one is full. */
    private static final class Packer {
        private final int containerId;
        private final RegistryFriendlyByteBuf scratch;
        private final List<TerminalPart> parts = new ArrayList<>();
        private int size;

        Packer(int containerId, RegistryAccess access) {
            this.containerId = containerId;
            this.scratch = new RegistryFriendlyByteBuf(Unpooled.buffer(), access);
        }

        TerminalPart room(int bytes) {
            if (parts.isEmpty() || size + bytes > BUDGET) {
                next(false);
            }
            size += bytes;
            return parts.get(parts.size() - 1);
        }

        /** The packet that clears the client's fluid list; the new list follows in it and any after it. */
        void startBulk() {
            next(true);
        }

        private void next(boolean clearBulk) {
            parts.add(new TerminalPart(containerId, new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), clearBulk, new ArrayList<>()));
            size = 0;
        }

        /** Encoded size in bytes, or -1 if it can't be sent. */
        <T> int measure(StreamCodec<RegistryFriendlyByteBuf, T> codec, T value, Object what) {
            scratch.clear();
            try {
                codec.encode(scratch, value);
            } catch (RuntimeException ex) {
                GrimStorage.LOGGER.warn("Left {} out of a terminal's list: its data can't be sent to players", what, ex);
                return -1;
            }
            if (scratch.readableBytes() > MAX_ONE) {
                GrimStorage.LOGGER.warn("Left {} out of a terminal's list: it carries {} KB of data", what, scratch.readableBytes() / 1024);
                return -1;
            }
            return scratch.readableBytes();
        }
    }

    /** Client side: collects packets, and shows them all at once when the update is complete. */
    public static final class Receiver {
        private final Map<Integer, TerminalMenu.Entry> rows = new LinkedHashMap<>();
        private List<TerminalMenu.BulkEntry> bulk = new ArrayList<>();
        private boolean dirty;

        public void accept(TerminalPart p) {
            dirty = true;
            p.removed().forEach(rows::remove);
            for (Payloads.EntryChange c : p.changed()) {
                rows.computeIfPresent(c.id(), (id, e) -> new TerminalMenu.Entry(e.key(), c.count(), c.craftable(), c.learned(), c.added()));
            }
            for (Payloads.NewEntry n : p.added()) {
                rows.put(n.id(), n.entry());
            }
            if (p.clearBulk()) {
                bulk = new ArrayList<>();
            }
            bulk.addAll(p.bulk());
        }

        /** Hands the finished lists to the menu. The screen never sees a half-received update. */
        public void commit(TerminalMenu menu) {
            if (dirty) {
                dirty = false;
                menu.clientEntries = new ArrayList<>(rows.values());
                menu.clientBulk = new ArrayList<>(bulk);
            }
        }
    }
}
