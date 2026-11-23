"""Refresh pinned official package metadata; review the diff before accepting it."""
import gzip
import json
from pathlib import Path
import urllib.request

root = Path(__file__).resolve().parents[1]
lock_file = root / 'runtime/sources.lock.json'
lock = json.loads(lock_file.read_text())
for abi, architecture in [('arm64-v8a', 'aarch64'), ('x86_64', 'x86_64')]:
    url = f'https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-{architecture}/Packages.gz'
    with urllib.request.urlopen(url, timeout=90) as response:
        text = gzip.decompress(response.read()).decode()
    records = {}
    for paragraph in text.split('\n\n'):
        fields = dict(line.split(': ', 1) for line in paragraph.splitlines() if ': ' in line and not line.startswith(' '))
        if fields.get('Package') in ('proot', 'libtalloc', 'libandroid-shmem'):
            records[fields['Package']] = fields
    lock['architectures'][abi]['packages'] = [
        {'name': name, 'url': 'https://packages.termux.dev/apt/termux-main/' + record['Filename'].removeprefix('./'), 'sha256': record['SHA256']}
        for name, record in sorted(records.items())]
    if len(records) != 3:
        raise ValueError('Incomplete Termux index')
shas = dict((line.split()[1], line.split()[0]) for line in (root / 'runtime/node-shasums.txt').read_text().splitlines())
for abi, arch in [('arm64-v8a', 'arm64'), ('x86_64', 'x64')]:
    name = next(name for name in shas if name.endswith(f'-linux-{arch}.tar.gz'))
    version = name.split('-')[1]
    lock['architectures'][abi]['node'] = {'url': f'https://nodejs.org/dist/{version}/{name}', 'sha256': shas[name]}
lock_file.write_text(json.dumps(lock, indent=2) + '\n')
(root / 'app/src/main/assets/runtime/sources.lock.json').write_bytes(lock_file.read_bytes())
print(json.dumps(lock, indent=2))
