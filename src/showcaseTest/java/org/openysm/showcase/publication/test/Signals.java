package org.openysm.showcase.publication.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class Signals {
    private static final Path ROOT = Path.of(System.getProperty("showcase.test.signals"));

    private Signals() {}

    static Path path(String name) {
        return ROOT.resolve(name);
    }

    static String read(String name) {
        Path path = path(name);
        try {
            return Files.isRegularFile(path) ? Files.readString(path).strip() : "";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static boolean has(String name) {
        return Files.isRegularFile(ROOT.resolve(name));
    }

    static void write(String name, String text) {
        Path temporary = ROOT.resolve(name + ".writing");
        try {
            Files.writeString(temporary, text);
            Files.move(temporary, ROOT.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
