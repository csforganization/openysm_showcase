#!/usr/bin/env python3
"""Compare OpenYSM package stages in isolated JDK 25 source-launcher JVMs.

From the checkout root, with local runtime libraries already present:
    python3 scripts/showcase-multiplayer/benchmark.py
    python3 scripts/showcase-multiplayer/benchmark.py --cache "$CACHE" --candidate "$JAR"

Use --dep repeatedly with runtime libraries for other installations. No test JAR,
Gradle, Minecraft process, network, or dependency downloads are needed.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import statistics
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
SOURCE = Path(__file__).with_name('ShowcasePackBenchmark.java')
BASELINE = ROOT / 'dist/openysm-showcase-fabric-1.2.0-dev.1+mc26.2.jar'
BASELINE_HASHES = {
    '733027033420af1e5a02edc01ceb00a9f0dcb36c621b0b068c10bef9d72437c8',
    '1d1f2d475bcfdf3d8263dab59853690bb020098d21a96fa506c3821f5838c8b7',
    '90247f8078171a7882fba192ee1ef1e58a1573712b28189a824c41d88c1baa05',
}
CACHED_MODULES = ROOT / '.upstream-probe/gradle-home/caches/modules-2/files-2.1'
MODULES = (
    ('com.google.code.gson', 'gson', '2.14.0'),
    ('com.google.guava', 'failureaccess', '1.0.3'),
    ('com.google.guava', 'guava', '33.6.0-jre'),
    ('io.netty', 'netty-buffer', '4.2.15.Final'),
    ('io.netty', 'netty-common', '4.2.15.Final'),
    ('it.unimi.dsi', 'fastutil', '8.5.18'),
    ('org.apache.commons', 'commons-compress', '1.28.0'),
    ('org.apache.commons', 'commons-lang3', '3.20.0'),
    ('org.joml', 'joml', '1.10.8'),
    ('org.slf4j', 'slf4j-api', '2.0.17'),
)
COUNTS = ('geometries', 'bones', 'cubes', 'faces', 'textures', 'material_layers', 'pixels',
          'animations', 'keyframes', 'controllers', 'controller_states', 'vehicles',
          'projectiles', 'functions', 'sounds', 'action_mappings', 'form_buttons')
SIZES = ('input_cache_bytes', 'input_deserialized_bytes', 'package_packed_bytes',
         'package_unpacked_bytes')
JVM_FLAGS = ('--enable-native-access=ALL-UNNAMED', '-Xms512m', '-Xmx2048m', '-XX:+UseG1GC', '-Djava.awt.headless=true')
MODEL_PROTOCOL = re.compile(r'[0-9a-f]{32}')
ERROR_PROTOCOL = re.compile(r'ERROR\t([a-z_]+)\t([0-9]+)\t([A-Za-z0-9_$]+)')


class BenchmarkError(Exception):
    pass


def digest(path):
    with path.open('rb') as data:
        return hashlib.file_digest(data, 'sha256').hexdigest()


def runtime_libraries(args):
    if args.dep:
        return [path.resolve(strict=True) for path in args.dep]
    libraries = []
    if args.cache:
        minecraft = ROOT / '.upstream-probe/gradle-home/caches/fabric-loom/26.2/minecraft-client.jar'
        if not minecraft.is_file():
            raise BenchmarkError('Missing Minecraft 26.2 runtime library. Supply local libraries with --dep.')
        libraries.append(minecraft)
    for group, module, version in MODULES if args.cache else MODULES[:1]:
        options = sorted((CACHED_MODULES / group / module / version).glob(f'*/{module}-{version}.jar'))
        if not options:
            raise BenchmarkError(f'Missing runtime dependency {module}. Supply local libraries with --dep.')
        libraries.append(options[0])
    return libraries


def extract_runtime_libraries(artifact, scratch):
    extracted = []
    with zipfile.ZipFile(artifact) as source:
        for prefix, required in (('ImageStream', True), ('zstd-jni', False), ('commons-codec', False)):
            pattern = rf'META-INF/jars/{re.escape(prefix)}-[^/]+\.jar'
            members = [name for name in source.namelist() if re.fullmatch(pattern, name)]
            if len(members) > 1 or (required and not members):
                raise BenchmarkError(f'Unexpected number of {prefix} libraries in the mod JAR.')
            if not members:
                continue
            target = scratch / f'{prefix}.jar'
            with source.open(members[0]) as bundled, target.open('xb') as local:
                shutil.copyfileobj(bundled, local)
            extracted.append(target)
    return extracted


def cache_snapshot(root):
    if root is None:
        return None
    # Compare identities and modification times privately. Do not serialize this snapshot.
    def state(path):
        stat = path.stat(follow_symlinks=False)
        return stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtime_ns, stat.st_ctime_ns

    key = root.parent / 'keys' / 'server_index'
    if not key.exists() and not key.is_symlink():
        key = root / 'server_index'
    return state(key), {
        entry.name: state(entry) for entry in (root / 'server').iterdir()
        if MODEL_PROTOCOL.fullmatch(entry.name) and entry.is_file() and not entry.is_symlink()
    }


def parse_selection(lines, args):
    summary, selection = lines[:2]
    if not summary.startswith('INPUT\t') or not selection.startswith('SELECT\t'):
        raise BenchmarkError('Missing sample selection from Java fixture.')
    inputs = dict(zip(('discovered', 'unreadable_before_quota', 'rejected_before_quota', 'selected'),
                      map(int, summary.split('\t')[1:]), strict=True))
    selected = selection.removeprefix('SELECT\t')
    if inputs['selected'] != args.models or not re.fullmatch(r'[0-9,]*', selected):
        raise BenchmarkError('Invalid sample selection from Java fixture.')
    return selected, inputs


def parse_run(stdout, args):
    stages = ('pack', 'validate') if args.skip_read_exact else ('pack', 'validate', 'read_exact')
    models, measurements = {}, {}
    lines = stdout.splitlines()
    selected, inputs = parse_selection(lines, args)
    for line in lines[2:]:
        kind, *fields = line.split('\t')
        if kind == 'MODEL':
            model, *values = map(int, fields)
            metadata = dict(zip(SIZES + COUNTS, values, strict=True))
            models[model] = {key: value if value >= 0 else None for key, value in metadata.items()}
        elif kind == 'TIMING':
            model, repeat = map(int, fields[:2])
            stage = fields[2]
            cpu, wall, packed, unpacked = map(int, fields[3:])
            metadata = models[model]
            if packed != metadata['package_packed_bytes'] or unpacked != metadata['package_unpacked_bytes']:
                raise BenchmarkError('Package sizes changed between repeated passes.')
            if stage not in stages or cpu <= 0 or wall <= 0 or (model, stage, repeat) in measurements:
                raise BenchmarkError('Invalid timing sample from Java fixture.')
            measurements[model, stage, repeat] = {'cpu_ns': cpu, 'wall_ns': wall}
        else:
            raise BenchmarkError('Unexpected Java fixture output.')
    if (set(models) != set(range(1, args.models + 1))
            or len(measurements) != args.models * len(stages) * args.passes):
        raise BenchmarkError('The Java fixture did not return the full sample matrix.')
    for model, metadata in sorted(models.items()):
        metadata['stages'] = {}
        for stage in stages:
            samples = [measurements[model, stage, repeat] for repeat in range(1, args.passes + 1)]
            metadata['stages'][stage] = {
                'median_cpu_ns': statistics.median(sample['cpu_ns'] for sample in samples),
                'median_wall_ns': statistics.median(sample['wall_ns'] for sample in samples),
                'passes': samples,
            }
    totals = {key: sum(metadata[key] for metadata in models.values())
              for key in SIZES if all(metadata[key] is not None for metadata in models.values())}
    median = {stage: {key: statistics.median(metadata['stages'][stage][key] for metadata in models.values())
                      for key in ('median_cpu_ns', 'median_wall_ns')} for stage in stages}
    return selected, {'corpus': inputs, 'totals': totals, 'median_of_model_medians': median,
                      'models': [{'sample': model, **metadata} for model, metadata in sorted(models.items())]}


def run_artifact(args, java, env, artifact, deps, scratch, selected, overlay=None, select_only=False):
    scratch.mkdir()
    classpath = [artifact, *deps, *extract_runtime_libraries(artifact, scratch)]
    if overlay is not None:
        classpath.insert(0, overlay.resolve(strict=True))
    fixture = [java, *JVM_FLAGS, f'-Djava.io.tmpdir={scratch}', '--class-path',
               os.pathsep.join(map(str, classpath)), str(SOURCE), str(args.cache or ''), str(scratch),
               str(args.models), str(args.warmups), str(args.passes),
               str(not args.skip_read_exact).lower(), selected, str(select_only).lower()]
    result = subprocess.run(fixture, cwd=scratch, env=env, stdout=subprocess.PIPE,
                            stderr=subprocess.DEVNULL, text=True, encoding='utf-8', timeout=1200, check=False)
    if result.returncode:
        for line in result.stdout.splitlines():
            match = ERROR_PROTOCOL.fullmatch(line)
            if match:
                phase, model, category = match.groups()
                raise BenchmarkError(f'Java fixture failed at {phase}, sample {model} ({category}).')
        raise BenchmarkError(f'Java fixture exited with status {result.returncode}. Check JDK and --dep libraries.')
    if select_only:
        return parse_selection(result.stdout.splitlines(), args)
    return parse_run(result.stdout, args)


def compare(before, after):
    for original, candidate in zip(before['models'], after['models'], strict=True):
        if any(original[key] != candidate[key] for key in (*SIZES[:2], *COUNTS)):
            raise BenchmarkError('Baseline and candidate disagree on input sizes or retained metadata counts.')
    before_packed = before['totals']['package_packed_bytes']
    after_packed = after['totals']['package_packed_bytes']
    return {
        'packed_bytes_change': after_packed - before_packed,
        'packed_percent_change': round(100 * (after_packed / before_packed - 1), 3),
        'median_of_paired_percent_changes': {
            stage: {key: round(statistics.median(
                100 * (candidate['stages'][stage][key] / original['stages'][stage][key] - 1)
                for original, candidate in zip(before['models'], after['models'], strict=True)), 3)
                for key in ('median_cpu_ns', 'median_wall_ns')}
            for stage in before['median_of_model_medians']
        },
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--baseline', type=Path, default=BASELINE, help='immutable packaged OpenYSM baseline (defaults to 1.2.0-dev.1)')
    candidate = parser.add_mutually_exclusive_group()
    candidate.add_argument('--candidate', type=Path, help='candidate mod JAR')
    candidate.add_argument('--candidate-overlay', type=Path, help='local development class overlay for the baseline JAR')
    parser.add_argument('--cache', type=Path, help='optional read-only corpus cache root. Generate synthetic models when omitted')
    parser.add_argument('--dep', type=Path, action='append', help='runtime library (repeat for the complete classpath)')
    parser.add_argument('--java', default='java', help='JDK 25 java executable')
    parser.add_argument('--models', type=int, default=15, choices=range(1, 33), metavar='1..32')
    parser.add_argument('--warmups', type=int, default=3, help='untimed passes after integrity checks')
    parser.add_argument('--passes', type=int, default=7, help='measured passes per model')
    parser.add_argument('--skip-read-exact', action='store_true', help='omit observer timing and round-trip parity')
    parser.add_argument('--scratch', type=Path, help='RAM-backed workspace directory (defaults to /dev/shm when available)')
    parser.add_argument('--output', type=Path, default=ROOT / '.upstream-probe/showcase-pack-baseline.json')
    args = parser.parse_args()
    if args.warmups < 1 or args.passes < 3:
        parser.error('require at least one warm-up and three measured passes')
    if (args.candidate or args.candidate_overlay) and args.output == parser.get_default('output'):
        args.output = ROOT / '.upstream-probe/showcase-pack-comparison.json'
    try:
        artifact = args.baseline.resolve(strict=True)
        baseline_digest = digest(artifact)
        if baseline_digest not in BASELINE_HASHES:
            raise BenchmarkError('Baseline JAR SHA-256 does not match an archived release.')
        option = args.candidate.resolve(strict=True) if args.candidate else artifact
        candidate_digest = digest(option)
        deps = runtime_libraries(args)
        java = shutil.which(args.java)
        if not java:
            raise BenchmarkError('JDK 25 executable not found.')
        java = str(Path(java).resolve(strict=True))
        # Do not inherit extra flags or classpaths that could change either JVM.
        env = {key: value for key, value in os.environ.items()
               if key not in ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH')}
        runtime = subprocess.run([java, '-version'], env=env, capture_output=True, text=True, check=True)
        version = runtime.stderr.splitlines()[0]
        if not re.search(r'\bversion "25(?:[.\-+"]|$)', version):
            raise BenchmarkError('A JDK 25 executable is required.')
        args.cache = args.cache.resolve(strict=True) if args.cache else None
        snapshot = cache_snapshot(args.cache)
        scratch_root = args.scratch or (Path('/dev/shm') if Path('/dev/shm').is_dir() else None)
        output = args.output.resolve()
        if args.cache and (scratch_root is None or scratch_root.resolve().is_relative_to(args.cache)
                           or output.is_relative_to(args.cache)):
            raise BenchmarkError('Cache mode requires a RAM-backed --scratch and report outside the cache.')
        report = {
            'schema': 1, 'mode': 'cache' if args.cache else 'synthetic', 'java': version,
            'jvm_flags': JVM_FLAGS, 'pack_limits': {'packed_bytes': 8 * 1024**2, 'unpacked_bytes': 32 * 1024**2},
            'warmup_passes': args.warmups, 'measured_passes': args.passes,
            'scratch': 'RAM requested' if scratch_root is not None else 'system temp',
            'cpu_clock': 'ThreadMXBean.getCurrentThreadCpuTime', 'wall_clock': 'System.nanoTime',
            'checks': {
                'pack_validate_descriptor_match': True,
                'round_trip_pixel_runtime_property_asset_and_count_parity': not args.skip_read_exact,
            },
        }
        with tempfile.TemporaryDirectory(prefix='openysm-pack-bench-', dir=scratch_root) as work:
            work = Path(work).resolve()
            selected, discovery = '', None
            if args.cache:
                selected, discovery = run_artifact(args, java, env, artifact, deps, work / 'select', '', select_only=True)
                if cache_snapshot(args.cache) != snapshot:
                    raise BenchmarkError('Cache changed during baseline corpus screening.')
                report['selection'] = discovery
            reused, baseline = run_artifact(args, java, env, artifact, deps, work / 'baseline', selected)
            report['baseline'] = {'sha256': baseline_digest, **baseline}
            if reused != selected or cache_snapshot(args.cache) != snapshot:
                raise BenchmarkError('Cache or selected input set changed during the baseline run.')
            if args.candidate or args.candidate_overlay:
                reused, candidate_run = run_artifact(args, java, env, option, deps, work / 'candidate',
                                                     selected, args.candidate_overlay)
                if reused != selected or cache_snapshot(args.cache) != snapshot:
                    raise BenchmarkError('Cache or selected input set changed during the comparison.')
                if digest(option) != candidate_digest:
                    raise BenchmarkError('Candidate JAR changed during measurement.')
                report['candidate'] = {'sha256': candidate_digest, 'development_overlay': bool(args.candidate_overlay),
                                       **candidate_run}
                report['comparison'] = compare(baseline, candidate_run)
        if digest(artifact) != baseline_digest:
            raise BenchmarkError('Baseline JAR changed during measurement.')
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
        print(f'Recorded {args.models} anonymized {report["mode"]} models, {args.passes} measured passes each.')
    except BenchmarkError as error:
        print(str(error), file=sys.stderr)
        return 1
    except (OSError, ValueError, KeyError, subprocess.SubprocessError, zipfile.BadZipFile) as error:
        # Dependency, OS, or protocol errors can include local paths in exception messages.
        print(f'Benchmark failed ({type(error).__name__}). Check Java, local dependencies, corpus, and report path.',
              file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
