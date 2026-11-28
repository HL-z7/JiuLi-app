"""Prepare pinned PRoot libraries; never execute downloaded packages on the host."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tarfile
import urllib.request

ROOT = Path(__file__).resolve().parents[1]


def download(asset):
    cache = ROOT / '.runtime-cache' / asset['sha256']
    cache.parent.mkdir(exist_ok=True)
    if not cache.exists():
        print('Download', asset['url'], flush=True)
        with urllib.request.urlopen(asset['url'], timeout=90) as response:
            data = response.read(32 * 1024 * 1024 + 1)
        if len(data) > 32 * 1024 * 1024:
            raise ValueError('Package too large')
        if hashlib.sha256(data).hexdigest() != asset['sha256']:
            raise ValueError('SHA-256 mismatch: ' + asset['url'])
        cache.write_bytes(data)
    data = cache.read_bytes()
    if hashlib.sha256(data).hexdigest() != asset['sha256']:
        raise ValueError('Corrupt download cache')
    return data


def deb_payload(data):
    if data[:8] != b'!<arch>\n':
        raise ValueError('Not a Debian ar archive')
    pos = 8
    while pos < len(data):
        header = data[pos:pos + 60]
        size = int(header[48:58].strip())
        name = header[:16].decode().strip().rstrip('/')
        pos += 60
        body = data[pos:pos + size]
        pos += size + size % 2
        if name.startswith('data.tar'):
            return body
    raise ValueError('Missing data.tar')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--ndk', required=True)
    options = parser.parse_args()
    ndk = Path(options.ndk)
    host = 'windows-x86_64' if os.name == 'nt' else 'linux-x86_64'
    clang = ndk / 'toolchains/llvm/prebuilt' / host / 'bin' / ('clang.exe' if os.name == 'nt' else 'clang')
    lock = json.loads((ROOT / 'runtime/sources.lock.json').read_text())
    names = {'proot': 'libproot.so', 'loader': 'libproot-loader.so', 'loader32': 'libproot-loader32.so',
             'libtalloc.so.2': 'libtalloc.so', 'libandroid-shmem.so': 'libandroid-shmem.so'}
    manifest = {}
    for abi, spec in lock['architectures'].items():
        output = ROOT / 'app/src/main/jniLibs' / abi
        output.mkdir(parents=True, exist_ok=True)
        for asset in spec['packages']:
            payload = deb_payload(download(asset))
            with tarfile.open(fileobj=io.BytesIO(payload), mode='r:*') as archive:
                for member in archive:
                    name = Path(member.name).name
                    if name.startswith('libtalloc.so.') and member.isfile():
                        data = archive.extractfile(member).read()
                        for alias in ('libtalloc.so', 'libtalloc.so.2', name):
                            (output / alias).write_bytes(data)
                    elif name in names and member.isfile():
                        (output / names[name]).write_bytes(archive.extractfile(member).read())
        for required in ('libproot.so', 'libproot-loader.so', 'libtalloc.so', 'libandroid-shmem.so'):
            if not (output / required).is_file():
                raise ValueError(f'Missing {abi}/{required}')
        # Android only extracts lib*.so; shorten DT_NEEDED and SONAME without moving ELF sections.
        for library in ('libproot.so', 'libtalloc.so'):
            file = output / library
            data = file.read_bytes()
            if b'libtalloc.so.2\x00' not in data:
                raise ValueError('Expected libtalloc SONAME not found')
            file.write_bytes(data.replace(b'libtalloc.so.2\x00', b'libtalloc.so\x00\x00\x00'))
        target = 'aarch64-linux-android26' if abi == 'arm64-v8a' else 'x86_64-linux-android26'
        subprocess.run([str(clang), '--target=' + target, '-O2', '-fPIE', '-pie', '-Wl,-z,max-page-size=16384',
                        str(ROOT / 'native/process_runner.c'), '-o', str(output / 'libprocess-runner.so')], check=True)
        subprocess.run([str(clang), '--target=' + target, '-O2', '-fPIE', '-pie', '-Wl,-z,max-page-size=16384',
                        str(ROOT / 'native/terminal_runner.c'), '-o', str(output / 'libterminal-runner.so')], check=True)
        manifest[abi] = {f.name: hashlib.sha256(f.read_bytes()).hexdigest() for f in output.glob('*.so')}
    embedded_lock = ROOT / 'app/src/main/assets/runtime/sources.lock.json'
    embedded_lock.write_text(json.dumps(lock, indent=2) + '\n')
    (ROOT / 'app/src/main/assets/runtime/native.json').write_text(json.dumps(manifest, indent=2) + '\n')
    print('Prepared ARM64 and x86_64 native assets', flush=True)


if __name__ == '__main__':
    main()
