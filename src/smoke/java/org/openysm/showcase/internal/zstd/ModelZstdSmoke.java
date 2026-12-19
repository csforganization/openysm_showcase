package org.openysm.showcase.internal.zstd;

import org.openysm.showcase.LookPackageSmoke;
import org.openysm.showcase.publication.LookPackageStress;
import org.openysm.showcase.resource.mxc.MxcImportSmoke;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Random;

/** Separate JVMs so a failed native initializer cannot borrow a prior test's loaded library. */
public final class ModelZstdSmoke {
    public static void main(String[] args) throws Exception {
        String mode = args[0];
        if (ModelZstd.backend() != null) throw new AssertionError("Unrelated classpath binding selected");
        if (!mode.equals("java")) ModelZstd.enableZstdNet();
        boolean nativeExpected = mode.equals("jni");
        var selected = ModelZstd.backend();
        if ((selected != null) != nativeExpected) throw new AssertionError("Unexpected backend in " + mode);
        byte[] sample = new byte[5 * 1024 * 1024 + 97];
        new Random(787).nextBytes(sample);
        Arrays.fill(sample, 1024, 2 << 20, (byte) 0);
        var encoded = new ByteArrayOutputStream();
        try (var out = ModelZstd.output(encoded)) {
            out.write(sample);
        }
        byte[] frame = encoded.toByteArray();
        try (var in = ModelZstd.input(new ByteArrayInputStream(frame))) {
            if (!Arrays.equals(sample, in.readAllBytes())) throw new AssertionError("Stream mismatch");
        }
        if (nativeExpected) {
            LookPackageStress.checkNativeDensePacking();
            try (var in = new ZstdInputStream(new ByteArrayInputStream(frame))) {
                if (!Arrays.equals(sample, in.readAllBytes())) throw new AssertionError("JNI to Java mismatch");
            }
            encoded.reset();
            try (var out = new ZstdOutputStream(encoded)) {
                out.write(sample);
            }
            try (var in = ModelZstd.input(new ByteArrayInputStream(encoded.toByteArray()))) {
                if (!Arrays.equals(sample, in.readAllBytes())) throw new AssertionError("Java to JNI mismatch");
            }
        }
        frame[frame.length - 1] ^= 1;
        try (var in = ModelZstd.input(new ByteArrayInputStream(frame))) {
            in.readAllBytes();
            throw new AssertionError("Corrupt checksum accepted");
        } catch (IOException expected) {
            if (ModelZstd.backend() != selected) throw new AssertionError("Bad data changed the backend");
        }
        LookPackageSmoke.main(new String[0]);
        MxcImportSmoke.main(new String[0]);
        if (ModelZstd.backend() != selected) throw new AssertionError("Backend changed during tests");
        System.out.println("Model Zstandard verified: " + mode);
    }
}
