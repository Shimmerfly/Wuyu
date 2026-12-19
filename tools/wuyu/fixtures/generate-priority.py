"""Regenerate the duplicate-class DEX fixtures using javac and Android SDK D8.

Example: python generate-priority.py --d8 /path/to/build-tools/37.0.0/lib/d8.jar
"""
import argparse
from pathlib import Path
import subprocess
import tempfile
import zipfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--d8', type=Path, required=True)
    parser.add_argument('--java', default='java')
    parser.add_argument('--javac', default='javac')
    args = parser.parse_args()
    sources = Path(__file__).resolve().parent
    resources = sources.parents[2] / 'app/src/test/resources/wuyudex'
    for variant in ('first', 'second'):
        with tempfile.TemporaryDirectory(prefix='wuyu-priority-fixture-') as temporary:
            scratch = Path(temporary)
            classes = scratch / 'classes'
            classes.mkdir()
            subprocess.run([
                args.javac, '--release', '8', '-Xlint:-options', '-d', str(classes),
                *(str(path) for path in sorted((sources / f'priority-{variant}').glob('*.java'))),
            ], check=True)
            archive = scratch / 'fixture.zip'
            subprocess.run([
                args.java, '-cp', str(args.d8.resolve()), 'com.android.tools.r8.D8',
                '--min-api', '28', '--output', str(archive),
                *(str(path) for path in sorted(classes.rglob('*.class'))),
            ], check=True)
            with zipfile.ZipFile(archive) as dex:
                (resources / f'priority-{variant}.dex').write_bytes(dex.read('classes.dex'))


if __name__ == '__main__':
    main()
