package org.openysm.showcase.client;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One worker orders file operations across catalogs, including retired connections. */
final class DirectoryTransferIo {
    private final Semaphore slots;
    private final ThreadPoolExecutor worker;

    DirectoryTransferIo(int capacity) {
        slots = new Semaphore(capacity);
        // Each admitted transfer may have one queued operation and one queued cleanup.
        worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(2 * capacity), job -> {
                    var thread = new Thread(job, "YSM-Directory-Load");
                    thread.setDaemon(true);
                    return thread;
                });
    }

    Lease tryAcquire() {
        return slots.tryAcquire() ? new Lease() : null;
    }

    /** Client thread only. The next operation is submitted after the previous one posts its result. */
    final class Lease {
        private boolean closed;

        void execute(Runnable task) {
            if (closed) throw new IllegalStateException("Directory transfer already closed");
            worker.execute(task);
        }

        void close(Runnable cleanup) {
            if (closed) return;
            closed = true;
            worker.execute(() -> {
                try {
                    cleanup.run();
                } finally {
                    slots.release();
                }
            });
        }
    }
}
