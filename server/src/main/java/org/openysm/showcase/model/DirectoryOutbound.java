package org.openysm.showcase.model;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.util.AttributeKey;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** At most one outstanding Showcase directory write per transport, even across catalog replacement. */
final class DirectoryOutbound {
    private static final AttributeKey<Write> IN_FLIGHT = AttributeKey.valueOf("openysm_showcase:directory_write");

    private DirectoryOutbound() {}

    static final class Write {
        private boolean done;
        private boolean successful;

        private synchronized void finish(boolean success) {
            successful = success;
            done = true;
            notifyAll();
        }

        // Only worker threads wait. Wake on completion instead of polling every 5 ms per packet.
        synchronized boolean await(BooleanSupplier live) {
            try {
                while (!done && live.getAsBoolean()) wait(100);
                return done && successful;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    static Write submit(Channel channel, BooleanSupplier live, Consumer<ChannelFutureListener> send) {
        if (channel == null || !channel.isActive() || !channel.isWritable()) return null;
        var slot = channel.attr(IN_FLIGHT);
        var write = new Write();
        if (!slot.compareAndSet(null, write)) return null;
        try {
            if (!channel.isActive() || !channel.isWritable() || !live.getAsBoolean()) {
                slot.compareAndSet(write, null);
                return null;
            }
            send.accept(future -> {
                // Only the transport completion can release an accepted write, not the worker timeout.
                slot.compareAndSet(write, null);
                write.finish(future.isSuccess());
            });
            return write;
        } catch (RuntimeException failure) {
            slot.compareAndSet(write, null);
            throw failure;
        }
    }
}
