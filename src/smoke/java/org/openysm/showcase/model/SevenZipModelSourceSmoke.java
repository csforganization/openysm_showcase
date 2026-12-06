package org.openysm.showcase.model;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public final class SevenZipModelSourceSmoke {
    public static void main(String[] args) throws Exception {
        Path scratch = Files.createTempDirectory("openysm-archive-smoke-").toRealPath();
        Path archive = scratch.resolve("混合.7Z");
        try {
            String model = "模型!/资源";
            byte[] authored = "{\"model\":\"原样保留\"}".getBytes(StandardCharsets.UTF_8);
            try (var output = new SevenZOutputFile(archive.toFile())) {
                write(output, model + "/模型.json", authored);
                write(output, model + "/空文件", new byte[0]);
            }
            Path extracted;
            try (var source = SevenZipModelSource.open(archive)) {
                extracted = source.root();
                check(Arrays.equals(Files.readAllBytes(extracted.resolve(model + "/模型.json")), authored));
                check(Files.size(extracted.resolve(model + "/空文件")) == 0);
                check(Files.isRegularFile(archive));
            }
            check(Files.notExists(extracted) && Files.isRegularFile(archive));
            System.out.println("7z model archive smoke passed (Unicode nested assets, empty file and staging cleanup)");
        } finally {
            Files.deleteIfExists(archive);
            Files.delete(scratch);
        }
    }

    private static void write(SevenZOutputFile output, String name, byte[] bytes) throws Exception {
        var entry = new SevenZArchiveEntry();
        entry.setName(name);
        output.putArchiveEntry(entry);
        output.write(bytes);
        output.closeArchiveEntry();
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("7z model asset or cleanup mismatch");
    }
}
