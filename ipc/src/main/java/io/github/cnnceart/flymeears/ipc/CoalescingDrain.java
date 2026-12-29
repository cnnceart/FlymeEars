package io.github.cnnceart.flymeears.ipc;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/** Coalesces bursts of wakeups into one executor task while never dropping the final wakeup. */
final class CoalescingDrain implements Runnable {
    private final Executor executor;
    private final Runnable work;
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private final AtomicBoolean requested = new AtomicBoolean();

    CoalescingDrain(Executor executor, Runnable work) {
        this.executor = executor;
        this.work = work;
    }

    void request() {
        requested.set(true);
        scheduleIfNeeded();
    }

    void cancel() {
        requested.set(false);
    }

    private void scheduleIfNeeded() {
        if (scheduled.compareAndSet(false, true)) executor.execute(this);
    }

    @Override public void run() {
        try {
            while (requested.getAndSet(false)) work.run();
        } finally {
            scheduled.set(false);
            if (requested.get()) scheduleIfNeeded();
        }
    }
}
