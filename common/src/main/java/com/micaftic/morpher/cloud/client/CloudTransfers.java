package com.micaftic.morpher.cloud.client;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** One queue per authenticated runtime. Only authorized selections join a shared payload. */
public final class CloudTransfers {
    public enum Phase { QUEUED, CONNECTING, READING, RECEIVING, VERIFYING, SAVING, LOADING, SAVED, FAILED }
    public record View(Phase phase, long bytes, long total, long speed, String error, String metrics) {
        View(Phase phase, long bytes, long total, long speed, String error) {
            this(phase,bytes,total,speed,error,format(phase,bytes,total,speed));
        }
        private static String format(Phase phase, long bytes, long total, long speed) {
            if (phase != Phase.RECEIVING) return "";
            String size = total > 0 ? String.format(Locale.ROOT, "%.1f%% %s/%s", 100.0 * bytes / total, units(bytes), units(total)) : units(bytes);
            return size + " ↓ " + units(speed) + "/s";
        }
        public static String units(long n) {
            if (n < 1024) return n + " B";
            return String.format(Locale.ROOT, "%.2f %s", n < 1048576 ? n / 1024.0 : n / 1048576.0, n < 1048576 ? "KB" : "MB");
        }
    }
    static final class Meter {
        private record Sample(long at, long bytes) {}
        private final Deque<Sample> samples = new ArrayDeque<>();
        private long started, received, total = -1;
        private long nextRefresh;
        private View cached;
        volatile Phase phase = Phase.QUEUED;
        volatile String error = "";
        private CompletableFuture<?> transport;
        private boolean cancelled;
        synchronized void attach(CompletableFuture<?> request) {
            transport = request;
            if (cancelled) request.cancel(true);
        }
        synchronized void cancel() {
            cancelled = true;
            if (transport != null) transport.cancel(true);
        }
        synchronized void release() { transport = null; }
        synchronized void start(long now) { started = now; }
        synchronized void progress(long bytes, long expected, long now) {
            received = bytes;
            total = expected >= bytes && expected > 0 ? expected : -1;
            phase = Phase.RECEIVING;
            long change = bytes - (samples.isEmpty() ? 0 : samples.getLast().bytes());
            if (change > 0) {
                if (!samples.isEmpty() && now - samples.getLast().at() < 50_000_000L) {
                    now = samples.removeLast().at();
                }
                samples.addLast(new Sample(now, bytes));
            }
            trim(now);
        }
        private long expired;
        private void trim(long now) {
            while (!samples.isEmpty() && now - samples.getFirst().at() >= 2_000_000_000L)
                expired = samples.removeFirst().bytes();
        }
        synchronized View view(long now) {
            if (cached != null && cached.phase() == phase && now < nextRefresh
                    && (samples.isEmpty() || now - samples.getFirst().at() < 2_000_000_000L)) return cached;
            trim(now);
            long interval = Math.min(now - started, 2_000_000_000L);
            long speed = phase == Phase.RECEIVING && interval > 0 ? (long)((received - expired) * 1e9 / interval) : 0;
            nextRefresh = now + 200_000_000L;
            return cached = new View(phase, received, total, speed, error);
        }
    }
    private static final class Job {
        final Meter meter = new Meter();
        int subscriptions;
        final CompletableFuture<CloudAssetClient.MemoryAsset> result = new CompletableFuture<>();
        final Function<Meter, CompletableFuture<CloudAssetClient.MemoryAsset>> work;
        CompletableFuture<CloudAssetClient.MemoryAsset> running;
        Job(Function<Meter, CompletableFuture<CloudAssetClient.MemoryAsset>> work) { this.work = work; }
    }
    private final Map<String,Job> jobs = new HashMap<>();
    private final LinkedHashMap<String,Meter> history = new LinkedHashMap<>();
    private final Deque<String> waiting = new ArrayDeque<>();
    public record Entry(CloudAssetSummary model, View view, boolean refresh, CompletableFuture<?> handle) {
        public void cancel() { handle.cancel(true); }
    }
    private record Selection(CloudAssetSummary model, boolean refresh) {}
    private final Map<CompletableFuture<?>, Selection> pending = new LinkedHashMap<>();
    private final Map<CloudAssetRef, Entry> failures = new LinkedHashMap<>();

    synchronized void track(CloudAssetSummary summary, boolean refresh, CompletableFuture<?> answer) {
        pending.put(answer, new Selection(summary, refresh));
        failures.remove(summary.ref());
        answer.whenComplete((value, error) -> settle(summary, refresh, answer, error));
    }

    private synchronized void settle(CloudAssetSummary summary, boolean refresh, CompletableFuture<?> answer, Throwable error) {
        if (pending.remove(answer) == null) return;
        if (error == null || answer.isCancelled()) {
            failures.remove(summary.ref());
            return;
        }
        while (error.getCause() != null && error instanceof CompletionException) error = error.getCause();
        failures.put(summary.ref(), new Entry(summary,
                new View(Phase.FAILED,0,-1,0,String.valueOf(error.getMessage())),refresh,null));
        if (failures.size() > 64) failures.remove(failures.keySet().iterator().next());
    }

    public synchronized boolean hasFailures() { return !failures.isEmpty(); }

    public synchronized List<Entry> entries() {
        List<Entry> rows = new ArrayList<>();
        pending.forEach((handle, selection) -> {
            View progress = view(selection.model().ref().rawSha256());
            if (progress == null || progress.phase() == Phase.SAVED || progress.phase() == Phase.FAILED)
                progress = new View(Phase.CONNECTING,0,-1,0,"");
            rows.add(new Entry(selection.model(),progress,selection.refresh(),handle));
        });
        Collections.reverse(rows);
        rows.addAll(failures.values());
        return rows;
    }

    public synchronized View status(CloudAssetRef ref) {
        Entry failure = failures.get(ref);
        if (failure != null) return failure.view();
        View v = view(ref.rawSha256());
        return v != null && v.phase() == Phase.FAILED ? null : v;
    }

    private int active;
    private long finishedBytes;
    private long finishedCount;
    private boolean uncertain;
    private String totals = "";
    private long nextSummary;

    synchronized CompletableFuture<CloudAssetClient.MemoryAsset> submit(String hash,
            Function<Meter,CompletableFuture<CloudAssetClient.MemoryAsset>> work) {
        Job job = jobs.get(hash);
        if (job == null) {
            if (jobs.isEmpty()) { finishedBytes = 0; finishedCount = 0; uncertain = false; }
            nextSummary = 0;
            job = new Job(work);
            jobs.put(hash, job);
            history.remove(hash);
            history.put(hash, job.meter);
            waiting.addFirst(hash);
            pump();
        } else if (waiting.remove(hash)) waiting.addFirst(hash);
        job.subscriptions++;
        var subscription = job.result.copy();
        Job shared = job;
        subscription.whenComplete((value, failure) -> {
            if (subscription.isCancelled()) unsubscribe(hash, shared);
        });
        return subscription;
    }
    private synchronized void unsubscribe(String hash, Job job) {
        if (jobs.get(hash) != job || --job.subscriptions != 0) return;
        nextSummary = 0;
        if (waiting.remove(hash)) {
            jobs.remove(hash);
            history.remove(hash);
        } else if (job.running != null) {
            job.meter.cancel();
            job.running.cancel(true);
        }
    }

    public synchronized String summary() {
        if (jobs.isEmpty()) return pending.isEmpty() ? "" : "↓ " + pending.size() + " …";
        long now = System.nanoTime(), speed = 0, received = finishedBytes, total = finishedBytes;
        if (now < nextSummary) return totals;
        nextSummary = now + 200_000_000L;
        boolean known = !uncertain;
        for (Job job : jobs.values()) {
            View view = job.meter.view(now);
            speed += view.speed();
            received += view.bytes();
            if (view.total() <= 0) known = false;
            else total += view.total();
        }
        return totals = "↓ " + jobs.size() + " · " + finishedCount + "/" + (finishedCount + jobs.size()) + " · "
                + (known && total > 0 ? Math.round(100.0 * received / total) + "% · " : "")
                + View.units(received) + " · " + View.units(speed) + "/s";
    }

    private void pump() {
        while (active < 3 && !waiting.isEmpty()) {
            String hash = waiting.removeFirst();
            Job job = jobs.get(hash);
            active++;
            job.meter.phase = Phase.CONNECTING;
            try {
                job.running = job.work.apply(job.meter);
            } catch (RuntimeException failure) {
                job.running = CompletableFuture.failedFuture(failure);
            }
            job.running.whenComplete((asset,error) -> finish(hash,job,asset,error));
        }
    }
    private void finish(String hash, Job job, CloudAssetClient.MemoryAsset asset, Throwable error) {
        synchronized(this) {
            if (!jobs.remove(hash,job)) return;
            active--;
            job.meter.release();
            if (error != null) {
                job.meter.error = String.valueOf(error.getMessage());
                job.meter.phase = Phase.FAILED;
            } else {
                View completed = job.meter.view(System.nanoTime());
                if (completed.bytes() > 0) {
                    finishedBytes += completed.bytes();
                    uncertain |= completed.total() <= 0;
                }
                finishedCount++;
                job.meter.phase = Phase.SAVED;
            }
            nextSummary = 0;
            if (history.size() > 128) {
                var it = history.keySet().iterator();
                while (history.size() > 128 && it.hasNext()) if (!jobs.containsKey(it.next())) it.remove();
            }
            pump();
        }
        if (error == null) job.result.complete(asset);
        else job.result.completeExceptionally(error);
    }
    public synchronized View view(String hash) {
        Meter m = history.get(hash);
        return m == null ? null : m.view(System.nanoTime());
    }
    synchronized void reset() {
        var previous = List.copyOf(jobs.values());
        var handles = List.copyOf(pending.keySet());
        pending.clear();
        failures.clear();
        jobs.clear(); history.clear(); waiting.clear(); active = 0;
        for (var handle : handles) handle.cancel(true);
        for (Job j : previous) {
            j.meter.cancel();
            if (j.running != null) j.running.cancel(true);
            j.result.cancel(true);
        }
    }
}
