#!/usr/bin/env python3
"""Compare immutable dev.33/dev.34 Showcase artifacts using local caches only.

Run from any directory: python3 scripts/benchmark-showcase-split.py
Starts one normal dedicated server at a time in its own loopback-only network
namespace. Temporary worlds, Java caches and generated models are removed.
"""

import argparse
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import platform
import queue
import re
import shutil
import signal
import socket
import statistics
import subprocess
import sys
import tempfile
import threading
import time
import zipfile

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
EVIDENCE = ROOT / '.upstream-probe/split-performance'
sys.path.insert(0, str(ROOT / 'scripts/showcase-multiplayer'))
from run import MINIMUM_FABRIC, classpath, launch_inputs, sanitized_env, setup_instance, terminate
from scenario import make_model

VERSION = '+mc26.2.jar'
BASELINE = ROOT / ('dist/openysm-showcase-fabric-1.2.0-dev.33' + VERSION)
DIST = ROOT / 'build/showcase-distributions'
CLIENT = DIST / ('openysm-showcase-client-fabric-1.2.0-dev.34' + VERSION)
SERVER = DIST / ('openysm-showcase-server-fabric-1.2.0-dev.34' + VERSION)
PINNED = {
    BASELINE: '8c3c7a703bd042e911df31798223bedccd7780a7a2087ab140952a7b61088f56',
    CLIENT: 'b3c28a08115482ff38ab9516c7a671921a0e8d11e5f1656ef9a58a0f72e432e0',
    SERVER: 'f8577774e9a10a81b98e30c6fcf9a1bc4b277e26144613c65f1845a103539666',
}
LAYOUT = {
    'dev33': (BASELINE, 'openysm_showcase', 'server-models', 'cache/server_catalog.json'),
    'dev34': (SERVER, 'openysm_showcase_server', 'public-models', 'cache/catalog.json'),
}
SCAN = re.compile(r'\[YSM\] Loaded (\d+) models in (\d+)ms')
READY = re.compile(r'\bDone \([^)]+\)!')
RELOAD_DONE = re.compile(r'message\.openysm_showcase\.model\.reload\.complete|All models have been reloaded')
JVM_FLAGS = ('--enable-native-access=ALL-UNNAMED', '-XX:ActiveProcessorCount=4',
             '-Dfile.encoding=UTF-8', '-Xms256m', '-Xmx2g')
PROPERTIES = ('server-ip=127.0.0.1\nonline-mode=false\nenable-query=false\nenable-rcon=false\n'
              'enable-status=false\nlevel-type=minecraft:flat\nlevel-seed=249670925\n'
              'view-distance=3\nsimulation-distance=3\nspawn-protection=0\n'
              'generate-structures=false\nsync-chunk-writes=true\n'
              'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},'
              '{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}],'
              '"biome":"minecraft:plains","features":false,"lakes":false,"structure_overrides":[]}\n')


def digest(path):
    with path.open('rb') as file:
        return hashlib.file_digest(file, 'sha256').hexdigest()


def verify_artifacts():
    for path, expected in PINNED.items():
        if digest(path) != expected:
            raise RuntimeError(f'Artifact SHA-256 does not match the pinned test input: {path}')


def port_number():
    # This process has already created a fresh network namespace containing only lo.
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', 0))
        port = listener.getsockname()[1]
    if port == 25565:
        raise RuntimeError('Refusing to run on reserved port 25565')
    return port


def snapshot(catalog, source, expected_count):
    entries = json.loads(catalog.read_text())['models']
    prefix = source + '|'
    authored = {key.removeprefix(prefix): value for key, value in entries.items() if key.startswith(prefix)}
    expected = {f'bench-{i:03d}' for i in range(expected_count)}
    if set(authored) != expected:
        raise RuntimeError(f'Authored model identities differ: {list(entries)}')
    return {key: value['cacheModified'] for key, value in authored.items()}


@contextmanager
def process_logs(command, directory, env):
    with subprocess.Popen(command, cwd=directory, env=env, stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                          encoding='utf-8', errors='replace') as process:
        events = queue.Queue()

        def read():
            for line in process.stdout:
                events.put((time.monotonic_ns(), line.rstrip()))
            events.put((time.monotonic_ns(), None))

        reader = threading.Thread(target=read, daemon=True)
        reader.start()
        try:
            yield process, events
        finally:
            terminate(process)
            reader.join(timeout=3)


def run_server(label, instance, corpus, extra, common, mods, java, env, model_count, warm_scans, port, log):
    jar, folder, source, catalog_path = LAYOUT[label]
    setup_instance(instance, (jar, mods))
    config = instance / 'config' / folder
    model_root = config / source
    shutil.copytree(corpus, model_root)
    (instance / 'eula.txt').write_text('eula=true\n')
    (instance / 'server.properties').write_text(PROPERTIES + f'server-port={port}\n')
    command = [java, *JVM_FLAGS, f'-Duser.home={instance / "home"}', f'-Djava.io.tmpdir={instance}',
               *[f'-Dminecraft.api.{name}.host=http://127.0.0.1:1' for name in ('session', 'services', 'profiles')],
               *common, 'nogui']
    catalog = config / catalog_path
    start = time.monotonic_ns()
    with process_logs(command, instance, env) as (process, events):
        buffered = []

        def expect(pattern, timeout=120):
            until = time.monotonic() + timeout
            while True:
                try:
                    at, line = events.get(timeout=max(0, until - time.monotonic()))
                except queue.Empty as exc:
                    raise RuntimeError(f'Timeout waiting for {pattern.pattern}') from exc
                if line is None:
                    raise RuntimeError(f'Server exited {process.poll()} before {pattern.pattern}')
                buffered.append(f'{(at - start) / 1e6:10.3f} ms {line}')
                if match := pattern.search(line):
                    return at, match

        def console(text):
            buffered.append(f'{(time.monotonic_ns() - start) / 1e6:10.3f} ms > {text}')
            process.stdin.write(text + '\n')
            process.stdin.flush()

        def reload():
            sent = time.monotonic_ns()
            console('openysm_showcase model reload')
            _, row = expect(SCAN, timeout=30)
            done, _ = expect(RELOAD_DONE, timeout=10)
            return int(row[1]), int(row[2]), round((done - sent) / 1e6, 3)

        staged = re.compile(r'(?P<scan>' + SCAN.pattern + r')|(?P<ready>' + READY.pattern + r')')
        try:
            startup_scan = done = None
            while startup_scan is None or done is None:
                at, match = expect(staged)
                if match.group('scan'):
                    startup_scan = SCAN.search(match.group('scan'))
                else:
                    done = at
            stats = {'label': label, 'ready_ms': round((done - start) / 1e6, 3),
                     'cold_catalog_ms': int(startup_scan[2]), 'cold_models': int(startup_scan[1]),
                     'warm_catalog_ms': [], 'warm_console_ms': []}
            warm = snapshot(catalog, source, model_count)
            for _ in range(warm_scans):
                count, scan_ms, console_ms = reload()
                if count != stats['cold_models'] or snapshot(catalog, source, model_count) != warm:
                    raise RuntimeError('Unchanged corpus did not retain all authored cached models')
                stats['warm_catalog_ms'].append(scan_ms)
                stats['warm_console_ms'].append(console_ms)
            shutil.copytree(extra, model_root / extra.name)
            count, stats['added_catalog_ms'], stats['added_console_ms'] = reload()
            if count != stats['cold_models'] + 1:
                raise RuntimeError('Adding one model did not produce exactly one new catalog entry')
            after = snapshot(catalog, source, model_count + 1)
            if not all(after[key] == old for key, old in warm.items()):
                raise RuntimeError('Adding one model unexpectedly rewrote an unchanged model cache')
            console('stop')
            expect(re.compile(r'All dimensions are saved'))
            if process.wait(timeout=30):
                raise RuntimeError('Dedicated server failed to save and exit')
            return stats
        finally:
            # Keep key markers on success and enough tail context for a failed isolated run.
            markers = re.compile(r'Loading Minecraft|Starting Minecraft server on|\[YSM\]|Begin build cache|Done \(|reload\.|All models have been reloaded| > |dimensions are saved|/ERROR\]')
            chosen = [line for line in buffered if markers.search(line)]
            if sys.exc_info()[0] is not None:
                chosen.extend(['---- failure tail ----', *buffered[-40:]])
            log.write_text('\n'.join(chosen) + '\n')


def transport(work, common, java, env, body):
    def run(codec_jar):
        command = [java, *JVM_FLAGS, f'-Djava.io.tmpdir={work}', '-cp', classpath([codec_jar, *common]),
                   str(ROOT / 'scripts/showcase-multiplayer/SplitTransportProbe.java'), str(body)]
        result = subprocess.run(command, cwd=work, env=env, check=True, timeout=90,
                                text=True, stdout=subprocess.PIPE)
        return json.loads(result.stdout)

    with zipfile.ZipFile(CLIENT) as client, zipfile.ZipFile(SERVER) as server:
        def nested(archive):
            manifest = json.loads(archive.read('fabric.mod.json'))
            candidates = [archive.read(item['file']) for item in manifest['jars'] if 'core' in item['file']]
            if len(candidates) != 1:
                raise RuntimeError('Unexpected number of embedded core candidates')
            return candidates[0]
        data = nested(client)
        if data != nested(server):
            raise RuntimeError('Client and server contain different core JARs')
    core = work / 'split-core.jar'
    core.write_bytes(data)
    rows = []
    for a, b in [(BASELINE, core), (core, BASELINE), (BASELINE, core)]:
        for jar in (a, b):
            rows.append({'label': 'dev33' if jar == BASELINE else 'dev34', **run(jar)})
    if not all({k: v for k, v in row.items() if k != 'label'} ==
               {k: v for k, v in rows[0].items() if k != 'label'} for row in rows):
        raise RuntimeError(f'Look transport samples differ: {rows}')
    return {'embedded_core_sha256': digest(core), 'samples': rows}


def make_corpus(work, count, size):
    fixtures = work / 'fixtures'
    for index in range(count + 1):
        make_model(fixtures, name=f'bench-{index:03d}', storage='synthetic', source_dir='public',
                   size=size, seed=121000 + index)
    corpus = fixtures / 'config/synthetic/public'
    extra = fixtures / f'bench-{count:03d}'
    (corpus / extra.name).rename(extra)
    hashed = [(file.relative_to(corpus).as_posix(), file.stat().st_size, digest(file))
              for file in sorted(corpus.rglob('*')) if file.is_file()]
    return corpus, extra, {'models': count, 'texture_side_px': size, 'files': len(hashed),
                           'bytes': sum(row[1] for row in hashed),
                           'manifest_sha256': hashlib.sha256(json.dumps(hashed).encode()).hexdigest(),
                           'added_texture_sha256': digest(extra / 'surface.png')}


def medians(samples):
    metrics = ('ready_ms', 'cold_catalog_ms', 'warm_catalog_ms', 'warm_console_ms',
               'added_catalog_ms', 'added_console_ms')
    return {label: {key: statistics.median(
        statistics.median(row[key]) if isinstance(row[key], list) else row[key]
        for row in samples if row['label'] == label) for key in metrics} for label in LAYOUT}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--pairs', type=int, default=4)
    parser.add_argument('--models', type=int, default=16)
    parser.add_argument('--texture-size', type=int, default=512)
    parser.add_argument('--warm-scans', type=int, default=3)
    parser.add_argument('--gradle-home', type=Path, default=ROOT / '.upstream-probe/gradle-home')
    parser.add_argument('--jdk', type=Path, default=os.environ.get('JAVA_HOME'))
    parser.add_argument('--phase', choices=('all', 'server', 'transport'), default='all')
    parser.add_argument('--output', default='run', help='new output subdirectory name in .upstream-probe/split-performance')
    parser.add_argument('--outside-net', help=argparse.SUPPRESS)
    args = parser.parse_args()
    if not re.fullmatch('[a-zA-Z0-9][a-zA-Z0-9_.-]*', args.output):
        parser.error('--output must be a simple directory name')
    if args.pairs < 1 or args.models < 1 or args.models >= 999 or args.warm_scans < 1 or not 128 <= args.texture_size <= 1024:
        parser.error('Require positive sample counts, 1–998 models, and a texture size of 128–1024')
    current = os.readlink('/proc/self/ns/net')
    if not args.outside_net:
        os.execvp('unshare', ['unshare', '-Urn', '--', sys.executable, str(Path(__file__).resolve()),
                              *sys.argv[1:], '--outside-net', current])
    if current == args.outside_net:
        raise RuntimeError('The test requires a private network namespace')
    # /sys/class/net may be from the mount namespace: ask netlink for this namespace's device list.
    links = json.loads(subprocess.check_output(['ip', '-j', 'link']))
    if [row['ifname'] for row in links] != ['lo']:
        raise RuntimeError('The test namespace must have only loopback networking')
    subprocess.run(['ip', 'link', 'set', 'lo', 'up'], check=True)
    verify_artifacts()
    output = EVIDENCE / args.output
    output.mkdir()  # Do not overwrite past evidence.
    java = str(args.jdk.resolve(strict=True) / 'bin/java') if args.jdk else shutil.which('java')
    env = sanitized_env()
    java_version = subprocess.check_output([java, '-version'], stderr=subprocess.STDOUT, text=True).strip()
    if not java_version.startswith('openjdk version "25.'):
        raise RuntimeError(f'Benchmark requires OpenJDK 25, found: {java_version}')

    def interrupt(*_):
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, interrupt)
    with tempfile.TemporaryDirectory(prefix='scratch-', dir=EVIDENCE) as temporary:
        work = Path(temporary)
        _, server_cp, api, _, _, _, _, entry = launch_inputs(args.gradle_home.resolve(strict=True), work, MINIMUM_FABRIC)
        corpus, extra, manifest = make_corpus(work, args.models, args.texture_size)
        report = {'fabric': MINIMUM_FABRIC[:2], 'java': java_version, 'machine': platform.machine(),
                  'jvm_flags': JVM_FLAGS, 'properties': PROPERTIES, 'corpus': manifest,
                  'head': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip(),
                  'jars': {str(path.relative_to(ROOT)): {'sha256': expected, 'bytes': path.stat().st_size}
                           for path, expected in PINNED.items()}}
        samples = []
        if args.phase in ('all', 'server'):
            port = port_number()
            for pair in range(args.pairs):
                labels = list(LAYOUT) if pair % 2 == 0 else list(reversed(LAYOUT))
                for label in labels:
                    name = f'{pair + 1:02d}-{label}'
                    with tempfile.TemporaryDirectory(prefix='instance-', dir=work) as private:
                        sample = run_server(label, Path(private) / 'server', corpus, extra,
                                            ('-cp', classpath(server_cp), entry['server']), api, java, env,
                                            args.models, args.warm_scans, port, output / (name + '.log'))
                    print(name, json.dumps(sample), flush=True)
                    samples.append({'pair': pair + 1, **sample})
            if len({sample['cold_models'] for sample in samples}) != 1:
                raise RuntimeError('Versions indexed different numbers of models')
            report.update(port=port, samples=samples, medians=medians(samples))
        if args.phase in ('all', 'transport'):
            report['transport'] = transport(work, server_cp, java, env,
                                            corpus / 'bench-000/surface.png')
        verify_artifacts()
        with (output / 'results.json').open('x') as file:
            json.dump(report, file, indent=2)
            file.write('\n')
    print(f'Evidence: {output}', flush=True)


if __name__ == '__main__':
    main()
