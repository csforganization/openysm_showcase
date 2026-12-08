#!/usr/bin/env python3
"""Compare source and cached YSM models using the packaged runtime. Reports contain only anonymous rows."""

import argparse
from collections import Counter
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
from types import SimpleNamespace

from benchmark import ROOT, cache_snapshot, digest, extract_runtime_libraries, runtime_libraries


ROW = re.compile(r"MODEL\t(\d+)\t(folder|zip-folder|ysm|zip-ysm|zip|cache)\t(-?\d+)\t(\d+)\t([A-Za-z0-9_]+)\t(\d+)\t(\d+)")
BASELINE = ROOT / "dist/openysm-showcase-fabric-1.2.0-dev.2+mc26.2.jar"


def custom_snapshot(root):
    if root is None:
        return {}
    snapshot = {}
    for path in root.rglob("*"):
        attrs = path.lstat()
        snapshot[str(path.relative_to(root))] = (attrs.st_mode, attrs.st_size, attrs.st_mtime_ns, attrs.st_ctime_ns)
    return snapshot


def measure(args, jar, scratch, deps, env):
    scratch.mkdir()
    fingerprint = digest(jar)
    classpath = os.pathsep.join(map(str, [jar, *deps, *extract_runtime_libraries(jar, scratch)]))
    classes = scratch / "classes"
    classes.mkdir()
    sources = [Path(__file__).with_name(name) for name in ("ShowcasePackBenchmark.java", "ShowcaseModelCorpus.java")]
    compiled = subprocess.run([args.javac, "--release", "25", "-cp", classpath, "-d", str(classes), *map(str, sources)],
                              cwd=scratch, env=env, capture_output=True, text=True, timeout=45, check=False)
    if compiled.returncode:
        # Compiler diagnostics are produced before the model corpus is opened.
        raise RuntimeError(f"Compatibility fixture failed to compile.\n{compiled.stderr}")
    options = [args.java, "--enable-native-access=ALL-UNNAMED", "-Xmx2g", "-XX:ActiveProcessorCount=4", "-Djava.awt.headless=true",
               f"-Djava.io.tmpdir={scratch}", "-cp", os.pathsep.join((str(classes), classpath)), "ShowcaseModelCorpus",
               str(scratch), str(args.custom or ""), str(args.cache or "")]
    result = subprocess.run(options, cwd=scratch, env=env, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                            text=True, timeout=240, check=False)
    if result.returncode:
        category = next((line.split("\t")[1] for line in result.stdout.splitlines() if re.fullmatch(r"ERROR\t[A-Za-z0-9_]+", line)), None)
        raise RuntimeError(f"Compatibility JVM exited {result.returncode} ({category or 'startup'}).")
    rows = []
    for expected, line in enumerate(result.stdout.splitlines(), 1):
        row = ROW.fullmatch(line)
        if row is None or int(row[1]) != expected:
            raise RuntimeError("Unexpected compatibility fixture output")
        rows.append(dict(sample=expected, source=row[2], envelope=int(row[3]), body_version=int(row[4]),
                         result=row[5], packed_bytes=int(row[6]), unpacked_bytes=int(row[7])))
    if not rows or fingerprint != digest(jar):
        raise RuntimeError("Empty corpus or modified artifact")
    return dict(sha256=fingerprint, total=len(rows), results=dict(Counter(row["result"] for row in rows)), samples=rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--custom", type=Path, help="Read-only source models directory")
    parser.add_argument("--cache", type=Path, help="Read-only server cache directory with a legacy or sibling keys/server_index")
    parser.add_argument("--baseline", type=Path, default=BASELINE)
    parser.add_argument("--candidate", type=Path)
    parser.add_argument("--java", default="java")
    parser.add_argument("--javac", default="javac")
    parser.add_argument("--dep", type=Path, action="append", help="Runtime library JAR, repeat if using another dependency cache")
    parser.add_argument("--scratch", type=Path, default=Path("/dev/shm"))
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    if args.custom is None and args.cache is None:
        parser.error("specify at least one read-only corpus")
    args.scratch = args.scratch.resolve(strict=True)
    args.output = args.output.resolve()
    for name in ("custom", "cache"):
        root = getattr(args, name)
        if root is not None:
            directory = root.resolve(strict=True)
            if args.output.is_relative_to(directory) or args.scratch.is_relative_to(directory):
                parser.error("scratch and reports must be outside the corpus")
            setattr(args, name, directory)
    deps = runtime_libraries(SimpleNamespace(cache=True, dep=args.dep))
    java_env = {key: value for key, value in os.environ.items()
                if key not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH")}
    snapshot = (custom_snapshot(args.custom), cache_snapshot(args.cache))
    with tempfile.TemporaryDirectory(prefix="openysm-model-compat-", dir=args.scratch) as work:
        work = Path(work).resolve()
        report = {"baseline": measure(args, args.baseline.resolve(strict=True), work / "baseline", deps, java_env)}
        if args.candidate:
            report["candidate"] = measure(args, args.candidate.resolve(strict=True), work / "candidate", deps, java_env)
        if snapshot != (custom_snapshot(args.custom), cache_snapshot(args.cache)):
            raise RuntimeError("Model corpus changed during verification")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=True, indent=2) + "\n", encoding="utf-8")
    for label, outcome in report.items():
        print(label, outcome["total"], json.dumps(outcome["results"], sort_keys=True))


if __name__ == "__main__":
    main()
