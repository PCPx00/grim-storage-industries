package com.xtri6.grimstorage.storage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** A network's crafting jobs, in the order they get the Soul Assemblers and machines. */
final class CraftingQueue {
    private final StorageNetwork net;
    private final List<CraftingJob> jobs = new ArrayList<>();

    CraftingQueue(StorageNetwork net) {
        this.net = net;
    }

    List<CraftingJob> jobs() {
        return Collections.unmodifiableList(jobs);
    }

    long craftingAmount(ItemKey key) {
        long n = 0;
        for (CraftingJob j : jobs) {
            if (j.target().equals(key)) {
                n += j.amount();
            }
        }
        return n;
    }

    /** Plans and starts a job; returns the plan so callers can report what is missing. */
    CraftingPlanner.Plan request(ItemKey key, long amount, String source, boolean table) {
        CraftingPlanner.Plan plan = CraftingPlanner.plan(net, key, amount, table);
        if (plan.ok() && canStartJob(source)) {
            CraftingJob job = new CraftingJob(key, amount, source, plan);
            jobs.add(job);
            sortJobs();
        }
        return plan;
    }

    /** Starts a plan for one exact recipe. */
    void start(CraftingPlanner.Plan plan, ItemKey target, long amount, String source) {
        if (plan.ok() && canStartJob(source)) {
            jobs.add(new CraftingJob(target, amount, source, plan));
            sortJobs();
        }
    }

    /** How many of an item running jobs will still take out of storage (less what they make of it themselves). */
    long pendingUse(ItemKey key) {
        long all = 0;
        for (CraftingJob j : jobs) {
            long n = 0;
            for (CraftingJob.StepState s : j.steps()) {
                Pattern p = s.pattern();
                if (p != null) {
                    n += s.remaining() * p.inputs().getOrDefault(key, 0L);
                    n -= (s.remaining() + s.inMachines()) * p.outputs().getOrDefault(key, 0L);
                }
            }
            all += Math.max(0, n);
        }
        return all;
    }

    boolean canStartJob() {
        return jobs.size() < com.xtri6.grimstorage.ServerConfig.maxJobs();
    }

    /** Room on the network, and this player has not used up their share of it. */
    boolean canStartJob(String player) {
        return canStartJob() && jobsOf(player) < com.xtri6.grimstorage.ServerConfig.maxJobsPerPlayer();
    }

    int jobsOf(String player) {
        int n = 0;
        for (CraftingJob j : jobs) {
            if (j.source().equals(player)) {
                n++;
            }
        }
        return n;
    }

    void cancel(UUID id) {
        jobs.removeIf(j -> {
            if (j.id().equals(id)) {
                j.cancel();
                return true;
            }
            return false;
        });
    }

    /**
     * Pauses / resumes a job, or moves it in the queue. Jobs higher in the queue get the Soul Assemblers and the
     * machines first; a job moved up gets a higher priority than the one it passes.
     */
    void jobAction(UUID id, StorageNetwork.JobAction action) {
        int i = -1;
        for (int n = 0; n < jobs.size(); n++) {
            if (jobs.get(n).id().equals(id)) {
                i = n;
                break;
            }
        }
        if (i < 0) {
            return;
        }
        CraftingJob job = jobs.get(i);
        switch (action) {
            case CANCEL -> cancel(id);
            case PAUSE -> job.setPaused(!job.paused());
            case UP -> {
                if (i > 0) {
                    job.setPriority(Math.max(job.priority(), jobs.get(i - 1).priority() + 1));
                }
            }
            case DOWN -> {
                if (i + 1 < jobs.size()) {
                    job.setPriority(Math.min(job.priority(), jobs.get(i + 1).priority() - 1));
                }
            }
            case TOP -> job.setPriority(jobs.get(0).priority() + (i == 0 ? 0 : 1));
        }
        sortJobs();
    }

    /** Highest priority first; the same priority keeps the order they were asked for. */
    private void sortJobs() {
        jobs.sort(Comparator.comparingInt(CraftingJob::priority).reversed());
    }

    /** Called by a Machine Bus when a machine hands back a fluid or chemical it made. */
    void onProcessingOutput(BulkKey key, long amount) {
        long left = amount;
        for (CraftingJob job : jobs) {
            if (left <= 0) {
                break;
            }
            left -= job.claim(key, left);
        }
    }

    /** Called by processing interfaces when a machine hands back an output. */
    void onProcessingOutput(ItemKey key, long amount) {
        long left = amount;
        for (CraftingJob job : jobs) {
            if (left <= 0) {
                break;
            }
            left -= job.claim(key, left);
        }
    }

    ListTag save(HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (CraftingJob j : jobs) {
            if (!j.cancelled()) {
                list.add(j.save(registries));
            }
        }
        return list;
    }

    void load(ListTag saved, HolderLookup.Provider registries) {
        for (Tag t : saved) {
            CraftingJob job = CraftingJob.load((CompoundTag) t, registries);
            if (job != null) {
                jobs.add(job);
            }
        }
        sortJobs();
        resolve();
    }

    /** Jobs loaded with the world look for their recipes. */
    void resolve() {
        for (CraftingJob j : jobs) {
            if (j.unresolved()) {
                j.resolve(net);
            }
        }
    }

    /** {@code alert} is told about jobs that just finished (true) or have been stuck for a minute (false). */
    void tick(BiConsumer<CraftingJob, Boolean> alert) {
        Iterator<CraftingJob> it = jobs.iterator();
        while (it.hasNext()) {
            CraftingJob job = it.next();
            if (job.paused()) {
                continue;
            }
            job.tick(net);
            if (job.finished()) {
                it.remove();
                if (!job.cancelled()) {
                    alert.accept(job, true);
                }
            } else if (job.shouldWarnStuck()) {
                alert.accept(job, false);
            }
        }
    }
}
