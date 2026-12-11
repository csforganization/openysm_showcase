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
        volatile boolean done;
        boolean successful;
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
                write.successful = future.isSuccess();
                write.done = true;
            });
            return write;
        } catch (RuntimeException failure) {
            slot.compareAndSet(write, null);
            throw failure;
        }
    }
}
