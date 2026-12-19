"""Run the module's WuyuDex resolvers on real APKs, on Windows or Linux (no JNI library).

Requires the project's JDK/Android SDK and cached Gradle dependencies. Each APK uses
an independent test worker and emits the same per-feature diagnostics as Android.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', action='append', required=True, type=Path)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--aapt', required=True, type=Path)
    parser.add_argument('--features')
    parser.add_argument('--workers', type=int, default=1)
    parser.add_argument('--heap', default='256m')
    parser.add_argument('--include-build', type=Path)
    parser.add_argument('--gradle', type=Path, help='Use an already verified local Gradle distribution')
    parser.add_argument('--init-script', type=Path, help='Repository routing for this validation run only')
    parser.add_argument('--reuse-module-build-config', action='store_true',
                        help='After the first successful APK, retain generated standardDebug BuildConfig for this batch')
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[2]
    args.output.mkdir(parents=True, exist_ok=True)
    revision = hashlib.sha256()
    for source in sorted((root/'app/src/main/java/dev/ujhhgtg/wekit/wuyudex').rglob('*.kt')):
        revision.update(source.relative_to(root).as_posix().encode())
        revision.update(source.read_bytes())
    results = []
    build_config = root / 'app/build/generated/source/buildConfig/standard/debug/dev/ujhhgtg/wekit/BuildConfig.java'
    pinned_build_config_sha256 = None

    def build_config_sha256():
        return hashlib.sha256(build_config.read_bytes()).hexdigest() if build_config.is_file() else None

    for apk in args.apk:
        apk = apk.resolve()
        output = args.output.resolve()/apk.stem
        output.mkdir(parents=True, exist_ok=True)
        metadata = subprocess.check_output([str(args.aapt), 'dump', 'badging', str(apk)], text=True, encoding='utf8')
        version = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", metadata)
        if not version or version[1] != 'com.tencent.mm':
            raise ValueError(f'Not a supported WeChat APK: {apk}')
        (output/'badging.txt').write_text(metadata, encoding='utf8')
        manifest = subprocess.check_output([str(args.aapt), 'dump', 'xmltree', str(apk), 'AndroidManifest.xml'], text=True, encoding='utf8')
        tag = re.search(r'android:name[^\n]*="com\.tencent\.mm\.BuildInfo\.BUILD_TAG"[^\n]*\n\s*A: android:value[^=]*="([^"]+)"', manifest)
        if not tag:
            raise ValueError(f'Missing BUILD_TAG metadata: {apk}')
        build_tag = tag[1]
        is_google_play = 'GP' in build_tag.upper()
        command = [str(args.gradle.resolve() if args.gradle else root/('gradlew.bat' if os.name == 'nt' else 'gradlew')),
                   ':app:testStandardDebugUnitTest', '-PdexTestWorker=true', '-Pprotect=false',
                   '-Pandroid.overridePathCheck=true', '--offline', '--console=plain',
                   f'-Pwekit.dexTest.apk={apk}', f'-Pwekit.dexTest.report={output / "report.json"}',
                   '-Pwekit.dexTest.engineVersion=wuyu-dex-4', f'-Pwekit.dexTest.engineRevision={revision.hexdigest()}',
                   f'-Pwekit.dexTest.versionCode={version[2]}', f'-Pwekit.dexTest.versionName={version[3]}',
                   f'-Pwekit.dexTest.buildTag={build_tag}', f'-Pwekit.dexTest.isGooglePlay={str(is_google_play).lower()}',
                   f'-Pwekit.dexTest.workers={args.workers}', f'-Pwekit.testHeap={args.heap}']
        if args.features:
            command.append(f'-Pwekit.dexTest.features={args.features}')
        if args.include_build:
            command += ['--include-build', str(args.include_build.resolve())]
        if args.init_script:
            command += ['--init-script', str(args.init_script.resolve())]
        reused_build_config = args.reuse_module_build_config and pinned_build_config_sha256 is not None
        if reused_build_config:
            observed = build_config_sha256()
            if observed != pinned_build_config_sha256:
                # Stop before invoking Gradle; never silently use missing or changed generated constants.
                raise RuntimeError(
                    f'Batch BuildConfig is missing or changed before {apk.name}: '
                    f'expected {pinned_build_config_sha256}, found {observed}; '
                    'start a new batch with a full first build'
                )
            command += ['-x', ':app:generateStandardDebugBuildConfig']
        print(f'Running {apk.name}, WuyuDex {revision.hexdigest()[:12]}', flush=True)
        report = output/'report.json'
        if report.exists():
            report.replace(output/'report.previous.json')
        # Windows keeps mapped DEX files locked until the worker process exits. A JVM
        # deleteOnExit hook runs before those mappings disappear, so it is insufficient.
        # Own a per-worker directory beside the report and remove it from this parent
        # process after Gradle has joined the worker. Never sweep the user's TEMP folder.
        with tempfile.TemporaryDirectory(prefix='dex-scratch-', dir=output) as scratch:
            scratch_path = Path(scratch).resolve()
            if scratch_path.parent != output.resolve():
                raise RuntimeError('Parser scratch directory escaped its report directory')
            command.append(f'-Pwekit.dexTest.scratch={scratch_path}')
            with (output/'gradle.log').open('w', encoding='utf8') as log:
                result = subprocess.run(command, cwd=root, stdout=log, stderr=subprocess.STDOUT)
        report = output/'report.json'
        observed_build_config_sha256 = build_config_sha256()
        item = {'apk': str(apk), 'version': version[3], 'exit_code': result.returncode, 'report': str(report),
                'command': command, 'reused_module_build_config': reused_build_config,
                'module_build_config_path': str(build_config),
                'module_build_config_sha256': observed_build_config_sha256}
        if report.is_file():
            detail = json.loads(report.read_text(encoding='utf8'))
            item['counts'] = detail.get('counts')
            item['outcome'] = detail.get('outcome')
        if args.reuse_module_build_config and result.returncode == 0 and item.get('outcome') == 'PASS':
            if observed_build_config_sha256 is None or (
                pinned_build_config_sha256 is not None and observed_build_config_sha256 != pinned_build_config_sha256
            ):
                item['outcome'] = 'INFRASTRUCTURE_FAILURE'
                item['build_config_validation_error'] = (
                    'Generated BuildConfig is missing or changed after Gradle; '
                    f'expected {pinned_build_config_sha256}, found {observed_build_config_sha256}'
                )
            else:
                # The first successful APK was built normally. Only this batch can reuse its constants.
                pinned_build_config_sha256 = observed_build_config_sha256
        results.append(item)
        (args.output/'summary.json').write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding='utf8')
        print(json.dumps(item, ensure_ascii=False), flush=True)
        if item.get('build_config_validation_error'):
            return 1
    return 1 if any(item['exit_code'] or item.get('outcome') != 'PASS' for item in results) else 0


if __name__ == '__main__':
    sys.exit(main())
