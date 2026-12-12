#!/usr/bin/env python3
"""Check the server's isolated Zstandard fallback and the no-JNI Java path in separate JVMs."""
import argparse
import json
import os
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZipFile

SERVER_TARGETS = {"windows-x64", "linux-x64", "macos-x64"}

JAVA_PROBE = """
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.openysm.showcase.fabric.ServerZstd;
import org.openysm.showcase.internal.zstd.ModelZstd;
import org.openysm.showcase.internal.zstd.ZstdOutputStream;

class Probe {
    public static void main(String[] args) throws Exception {
        boolean net = args[0].startsWith("net");
        boolean jni = !args[0].endsWith("java");
        if (net) ModelZstd.enableZstdNet();
        ModelZstd.enableServer(ServerZstd::open);
        byte[] expected = new byte[64 * 1024];
        for (int i = 0; i < expected.length; i++) expected[i] = (byte) (i % 31);
        var encoded = new ByteArrayOutputStream();
        try (var output = ModelZstd.output(encoded)) {
            if (jni == (output instanceof ZstdOutputStream)) throw new AssertionError("Wrong codec: " + output);
            boolean isolated = output.getClass().getClassLoader() instanceof ServerZstd;
            if (isolated != args[0].endsWith("private")) throw new AssertionError("Wrong JNI provider: " + output);
            output.write(expected);
        }
        var cross = Path.of("frame.zst");
        byte[] frame = Files.exists(cross) ? Files.readAllBytes(cross) : encoded.toByteArray();
        try (var input = ModelZstd.input(new ByteArrayInputStream(frame))) {
            if (encoded.size() >= expected.length || !Arrays.equals(expected, input.readAllBytes())) {
                throw new AssertionError("Packaged Zstandard failed codec round trip");
            }
        }
        Files.write(cross, encoded.toByteArray());
        System.out.println("Verified packaged Zstandard: " + args[0]);
    }
}
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server", type=Path)
    parser.add_argument("--zstdnet", type=Path, help="Also check priority using the binding from this ZstdNet mod")
    args = parser.parse_args()
    archive = args.server.resolve(strict=True)
    java_home = os.environ.get("JAVA_HOME")
    executable = "java.exe" if os.name == "nt" else "java"
    java = str(Path(java_home, "bin", executable)) if java_home else executable

    with tempfile.TemporaryDirectory(prefix="showcase-server-codec-") as directory:
        work = Path(directory)
        core = work / "core.jar"
        with ZipFile(archive) as bundle:
            metadata = json.loads(bundle.read("fabric.mod.json"))
            target = metadata.get("custom", {}).get("openysm_showcase:target")
            if metadata.get("id") != "openysm_showcase_server" or target not in SERVER_TARGETS:
                parser.error("expected a platform-specific OpenYSM Showcase server JAR")
            entry, = metadata["jars"]
            core.write_bytes(bundle.read(entry["file"]))
        (work / "no-native-libraries").mkdir()
        (work / "Probe.java").write_text(JAVA_PROBE, encoding="utf-8")
        env = {key: value for key, value in os.environ.items()
               if key not in ("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH")}
        cp = [str(core), str(archive)]

        def probe(mode, *options):
            subprocess.run([java, "--enable-native-access=ALL-UNNAMED", f"-Djava.io.tmpdir={work}",
                            f"-Djava.library.path={work / 'no-native-libraries'}", *options,
                            "-cp", os.pathsep.join(cp), "Probe.java", mode], cwd=work, env=env, check=True)

        probe("private")
        probe("java", f"-DZstdNativePath={work / 'missing-library'}")
        probe("net-missing-private")
        if args.zstdnet:
            binding = work / "zstdnet-binding.jar"
            with ZipFile(args.zstdnet) as mod:
                name, = (entry["file"] for entry in json.loads(mod.read("fabric.mod.json"))["jars"]
                         if Path(entry["file"]).name.startswith("zstd-jni-"))
                binding.write_bytes(mod.read(name))
            cp.append(str(binding))
            probe("net")
            probe("net-java", f"-DZstdNativePath={work / 'missing-library'}")


if __name__ == "__main__":
    main()
