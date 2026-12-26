package org.openysm.showcase.test;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import org.openysm.showcase.model.ServerModelManager;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/** Disposable dedicated-server test mod. No metrics or forced collections run in production. */
public final class DirectoryReloadProbe implements ModInitializer {
    private final java.lang.management.ThreadMXBean threads = ManagementFactory.getThreadMXBean();
    private final com.sun.management.OperatingSystemMXBean process =
            (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    private final AtomicInteger finished = new AtomicInteger();
    private int started;
    private int settle;
    private int tick;
    private int startTick;
    private int scanTicks;
    private long scanStart;
    private long dispatch;
    private long elapsed;
    private long callerCpu;
    private long scanCpu;

    @Override public void onInitialize() {
        if (!threads.isCurrentThreadCpuTimeSupported() || !threads.isThreadCpuTimeEnabled()
                || process.getProcessCpuTime() < 0) throw new IllegalStateException("Missing CPU counters");
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            tick++;
            if (tick < 40) return;
            if (settle == 0) {
                int next = started + 1;
                if (!Files.exists(Path.of("measure-" + next))) return;
                started = next;
                startTick = tick;
                settle = -1;
                scanCpu = process.getProcessCpuTime();
                callerCpu = threads.getCurrentThreadCpuTime();
                scanStart = System.nanoTime();
                if (!ServerModelManager.loadModels(result -> finished.set(result.isSuccess() ? next : -next))) {
                    throw new AssertionError("Fresh directory reload rejected");
                }
                dispatch = System.nanoTime() - scanStart;
                callerCpu = threads.getCurrentThreadCpuTime() - callerCpu;
                return;
            }
            if (settle == -1) {
                if (finished.get() < 0) throw new AssertionError("Reload failed");
                if (finished.get() != started) return;
                elapsed = System.nanoTime() - scanStart;
                // Includes background scan workers, other ticks, JIT and GC before this observation.
                // Exclude the forced collection used below to measure retained heap.
                scanCpu = process.getProcessCpuTime() - scanCpu;
                scanTicks = tick - startTick;
                settle = 20;
                return;
            }
            if (--settle != 0) return;
            var memory = ManagementFactory.getMemoryMXBean();
            memory.gc();
            long used = memory.getHeapMemoryUsage().getUsed();
            System.out.println("DIRECTORY_RESULT " + started + " " + ServerModelManager.getServerModelInfo().size()
                    + " " + used + " " + dispatch + " " + elapsed + " " + scanTicks
                    + " " + callerCpu + " " + scanCpu);
        });
    }
}
