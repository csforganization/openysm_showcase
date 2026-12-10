#!/usr/bin/env python3
"""Load the native codec from one standalone platform server distribution on its target host."""
import argparse
import json
import os
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZipFile

RESOURCES = {
    "windows-x64": "win/amd64/libzstd-jni-1.6.0-1.dll",
    "linux-x64": "linux/amd64/libzstd-jni-1.6.0-1.so",
    "macos-x64": "darwin/x86_64/libzstd-jni-1.6.0-1.dylib",
}

JAVA_PROBE = """
import java.net.JarURLConnection;
import java.nio.file.Path;
import java.util.Arrays;
import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.util.Native;

class Probe {
    public static void main(String[] args) throws Exception {
        if (System.getProperty("ZstdNativePath") != null || Native.isLoaded()) {
            throw new AssertionError("Probe did not start with an unloaded codec");
        }
        var resource = Native.class.getResource("/" + args[1]);
        if (resource == null || !(resource.openConnection() instanceof JarURLConnection jar)
                || !Path.of(jar.getJarFileURL().toURI()).toRealPath().equals(Path.of(args[0]).toRealPath())) {
            throw new AssertionError("Native must be located in the tested server archive: " + resource);
        }
        byte[] expected = new byte[64 * 1024];
        for (int i = 0; i < expected.length; i++) expected[i] = (byte) (i % 31);
        byte[] encoded = Zstd.compress(expected);
        if (!Native.isLoaded() || encoded.length >= expected.length
                || !Arrays.equals(expected, Zstd.decompress(encoded, expected.length))) {
            throw new AssertionError("Packaged Zstandard failed codec round trip");
        }
        System.out.println("Packaged server codec loaded; verified 64 KiB Zstandard round trip: " + args[1]);
    }
}
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server", type=Path)
    args = parser.parse_args()
    archive = args.server.resolve(strict=True)
    java_home = os.environ.get("JAVA_HOME")
    executable = "java.exe" if os.name == "nt" else "java"
    java = str(Path(java_home, "bin", executable)) if java_home else executable

    with ZipFile(archive) as bundle:
        metadata = json.loads(bundle.read("fabric.mod.json"))
        target = metadata.get("custom", {}).get("openysm_showcase:target")
        if metadata.get("id") != "openysm_showcase_server" or target not in RESOURCES:
            parser.error("expected a platform-specific OpenYSM Showcase server JAR")
        core, = metadata["jars"]
        from io import BytesIO
        with ZipFile(BytesIO(bundle.read(core["file"]))) as embedded:
            codec = embedded.read("META-INF/jars/zstd-jni-1.6.0-1.jar")

    with tempfile.TemporaryDirectory(prefix="showcase-server-codec-") as directory:
        work = Path(directory)
        bindings = work / "zstd-java.jar"
        bindings.write_bytes(codec)
        (work / "no-native-libraries").mkdir()
        (work / "Probe.java").write_text(JAVA_PROBE, encoding="utf-8")
        env = {key: value for key, value in os.environ.items()
               if key not in ("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH")}
        subprocess.run([java, "--enable-native-access=ALL-UNNAMED", "-Xcheck:jni",
                        f"-Djava.io.tmpdir={work}", f"-Djava.library.path={work / 'no-native-libraries'}",
                        "-cp", os.pathsep.join(map(str, (bindings, archive))),
                        "Probe.java", str(archive), RESOURCES[target]], cwd=work, env=env, check=True)


if __name__ == "__main__":
    main()
