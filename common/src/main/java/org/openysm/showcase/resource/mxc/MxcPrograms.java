package org.openysm.showcase.resource.mxc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Converts an MXC program to the existing interpreter's input at import time. */
final class MxcPrograms {
    private static final int MAX_ITEM = 256 << 10;
    private static final int MAX_BYTES = 8 << 20;
    private static final int MAX_ITEMS = 65_536;
    private int items;
    private int storedBytes;
    private int sourceBytes;

    String decode(MxcProto program) throws IOException {
        return decode(program, false);
    }

    String instruction(MxcProto program) throws IOException {
        return decode(program, true);
    }

    private String decode(MxcProto program, boolean instruction) throws IOException {
        if (program == null) throw new IOException("Missing MXC program");
        if (++items > MAX_ITEMS) throw new IOException("Too many MXC programs");
        int format = program.integer(1, 0);
        String source;
        if (format == 0 && program.has(3) && !program.has(2)) {
            source = program.text(3, "", MAX_ITEM);
        } else if (format == 1 && program.has(2) && !program.has(3)) {
            byte[] bytes = program.bytes(2, MAX_ITEM);
            storedBytes += bytes.length;
            if (storedBytes > MAX_BYTES) throw new IOException("MXC portable program budget exceeded");
            source = MxcPortableProgram.decode(bytes, instruction);
        } else {
            throw new IOException("Unsupported MXC program representation");
        }
        int bytes = source.getBytes(StandardCharsets.UTF_8).length;
        sourceBytes += bytes;
        if (bytes > MAX_ITEM || sourceBytes > MAX_BYTES) throw new IOException("MXC program source budget exceeded");
        return source;
    }
}
