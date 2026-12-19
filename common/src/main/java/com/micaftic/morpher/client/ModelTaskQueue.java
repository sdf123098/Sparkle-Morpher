package com.micaftic.morpher.client;

import java.util.ArrayDeque;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/** One decoder already owns the memory gate. Choose work only when it becomes free. */
final class ModelTaskQueue {
    private record Job(String key, BooleanSupplier visible, Runnable work, Runnable stale) {}
    private final ArrayDeque<Job> pending = new ArrayDeque<>();
    private final Executor worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "SM-Model-Parse-1");
        thread.setDaemon(true);
        return thread;
    });

    synchronized boolean submit(String key, BooleanSupplier visible, Runnable work, Runnable stale) {
        if (pending.size() >= 256) {
            if (visible != null) return false;
            // Reuse the evicted preview's worker ticket. Never discard a demanded load.
            var it = pending.descendingIterator();
            while (it.hasNext()) {
                Job preview = it.next();
                if (preview.visible() == null) continue;
                it.remove();
                pending.addLast(new Job(key, null, work, stale));
                preview.stale().run();
                return true;
            }
            return false;
        }
        pending.addLast(new Job(key, visible, work, stale));
        worker.execute(this::runNext);
        return true;
    }

    synchronized void select(String key) {
        if (key == null) return;
        var it = pending.descendingIterator();
        while (it.hasNext()) {
            Job job = it.next();
            if (key.equals(job.key())) {
                it.remove();
                pending.addFirst(new Job(key, null, job.work(), job.stale()));
                return;
            }
        }
    }

    private void runNext() {
        Job job;
        synchronized (this) {
            job = pending.removeFirst();
            // Release a hidden preview lease before a simultaneous click can observe it.
            if (job.visible() != null && !job.visible().getAsBoolean()) {
                job.stale().run();
                return;
            }
        }
        job.work().run();
    }
}
