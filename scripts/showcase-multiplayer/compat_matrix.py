#!/usr/bin/env python3
"""Run the isolated release-smoke client/server compatibility matrix."""

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[2]
RUNNER = Path(__file__).with_name("run.py")
RELEASES = ROOT / "dist/releases"
DEFAULT_CLIENTS = {
    17: RELEASES / "showcase-client-1.2.2/openysm-showcase-client-fabric-1.2.2+mc26.2.jar",
    19: RELEASES / "showcase-client-1.2.3/openysm-showcase-client-fabric-1.2.3+mc26.2.jar",
}
DEFAULT_SERVERS = {
    17: RELEASES / "showcase-server-1.2.1/openysm-showcase-server-fabric-1.2.1+mc26.2-linux-x64.jar",
    19: RELEASES / "showcase-server-1.2.2/openysm-showcase-server-fabric-1.2.2+mc26.2-linux-x64.jar",
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client-v20", type=Path, help="Candidate 1.2.4-dev.1 v20 client JAR")
    parser.add_argument("--server-v20", type=Path, help="Candidate 1.2.3-dev.1 v20 Linux x64 server JAR")
    subset = parser.add_mutually_exclusive_group()
    subset.add_argument("--legacy-only", action="store_true", help="Run only the four archived v17/v19 combinations")
    subset.add_argument("--candidate-only", action="store_true", help="Run the five pairs involving a new artifact")
    parser.add_argument("--max-workers", type=int, default=2, help="Parallel isolated JVM pairs (default: 2)")
    parser.add_argument("--gradle-home", type=Path, help="Populated Gradle/Loom cache home passed to each worker")
    parser.add_argument("--jdk", type=Path, help="JDK 25 home passed to each worker")
    parser.add_argument("--xvfb", help="Xvfb executable passed to each worker")
    parser.add_argument("--timeout", type=int, default=240)
    args = parser.parse_args()
    if args.max_workers < 1:
        parser.error("--max-workers must be positive")
    if not args.legacy_only and (args.client_v20 is None or args.server_v20 is None):
        parser.error("the full matrix requires --client-v20 and --server-v20; use --legacy-only for archived pairs")

    clients = dict(DEFAULT_CLIENTS)
    servers = dict(DEFAULT_SERVERS)
    if not args.legacy_only:
        clients[20] = args.client_v20.resolve()
        servers[20] = args.server_v20.resolve()
    for path in (*clients.values(), *servers.values()):
        if not path.is_file():
            parser.error(f"missing matrix artifact: {path}")

    cases = [(client, server) for client in clients for server in servers
             if not args.candidate_only or 20 in (client, server)]
    shared = [sys.executable, '-B', str(RUNNER)]
    if args.gradle_home:
        shared += ["--gradle-home", str(args.gradle_home)]
    if args.jdk:
        shared += ["--jdk", str(args.jdk)]
    if args.xvfb:
        shared += ["--xvfb", args.xvfb]
    shared += ["--timeout", str(args.timeout)]

    def invoke(pair):
        client, server = pair
        label = f"c{client}-s{server}"
        command = [*shared, "--mod", str(clients[client]), "--server-mod", str(servers[server]),
                   "--release-smoke", "--compat-pair", label]
        print(f"START {label}: client={clients[client].name}; server={servers[server].name}", flush=True)
        result = subprocess.run(command, cwd=ROOT, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        return label, result.returncode, result.stdout

    failures = []
    with ThreadPoolExecutor(max_workers=args.max_workers) as pool:
        futures = [pool.submit(invoke, pair) for pair in cases]
        for future in as_completed(futures):
            label, code, output = future.result()
            print(f"===== {label} {'PASS' if code == 0 else 'FAIL'} =====", flush=True)
            print(output.rstrip(), flush=True)
            if code:
                failures.append(label)
    if failures:
        return 1
    print(f"COMPATIBILITY MATRIX PASS ({len(cases)} pairs).", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
