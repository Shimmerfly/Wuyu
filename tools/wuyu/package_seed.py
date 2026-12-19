"""Generate/reuse a seed for the experimental package without changing the normal application ID.

Usage: python tools/wuyu/package_seed.py path/to/package-seed.txt
Use the printed property with the normal release pipeline. Keep this seed for future updates.
"""
import argparse
import hashlib
from pathlib import Path
import secrets

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('seed_file', type=Path)
args = parser.parse_args()
path = args.seed_file.resolve()
if not path.exists():
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open('x', encoding='utf-8') as output:
        output.write(secrets.token_hex(32) + '\n')
seed = path.read_text(encoding='utf-8').strip()
if not 16 <= len(seed) <= 256:
    parser.error('Seed must contain 16 to 256 characters')
digest = hashlib.sha256(seed.encode('utf-8')).hexdigest()
print(f'applicationId=app.p{digest[:12]}.m{digest[12:32]}')
print(f'-PwuyuRandomPackageSeed={seed}')
