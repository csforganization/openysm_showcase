package org.openysm.showcase.client;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.function.BooleanSupplier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static org.openysm.showcase.network.message.S2CCatalogPart.MAX_BODY_BYTES;

final class DirectoryCacheBody {
    private static final int READ_BLOCK = 64 * 1024;

    private DirectoryCacheBody() {}

    /** An expected length of zero denotes a previously cached body without a live transfer. */
    static byte[] read(Path file, int expectedLength, BooleanSupplier cancelled) throws IOException {
        checkCancelled(cancelled);
        var attributes = Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS);
        long length = attributes.size();
        if (!attributes.isRegularFile() || length <= 0 || length > MAX_BODY_BYTES
                || (expectedLength != 0 && length != expectedLength)) {
            throw new IOException("Invalid directory cache body length or type");
        }
        try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            checkCancelled(cancelled);
            var body = new byte[(int) length];
            int offset = 0;
            while (offset < body.length) {
                int count = Math.min(READ_BLOCK, body.length - offset);
                if (input.readNBytes(body, offset, count) != count) throw new EOFException("Directory cache shrank during read");
                offset += count;
                checkCancelled(cancelled);
            }
            if (input.read() != -1) throw new IOException("Directory cache grew during read");
            return body;
        }
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws InterruptedIOException {
        if (cancelled.getAsBoolean()) throw new InterruptedIOException("Directory cache read cancelled");
    }
}
