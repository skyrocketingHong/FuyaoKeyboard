"""Stage verified QAIRT runtime, build headers and optional generic SenseVoice model."""
from pathlib import Path
import hashlib
import os
import shutil
import sys
import tempfile

root = Path(__file__).resolve().parents[1]
sdk = Path(os.environ['QNN_SDK_ROOT'])
if len(sys.argv) > 2:
    raise SystemExit('Usage: stage-qnn.py [path/to/libmodel.so | --text-only]')
upgrade = sys.argv[1:] == ['--text-only']
model = Path(sys.argv[1]) if len(sys.argv) == 2 and not upgrade else None
target = root / 'app/voice-pack'
if upgrade and (target.is_symlink() or not target.is_dir() or (target / 'include').exists()):
    raise SystemExit('--text-only needs an existing runtime pack without an include directory')


def check(file, sha):
    if file.is_symlink() or not file.is_file():
        raise ValueError(file.name)
    with file.open('rb') as stream:
        if hashlib.file_digest(stream, 'sha256').hexdigest() != sha:
            raise ValueError('SHA-256 mismatch for ' + file.name)


with tempfile.TemporaryDirectory(dir=target.parent) as work:
    tmp = Path(work)
    libs = tmp / 'jniLibs/arm64-v8a'
    libs.mkdir(parents=True)
    manifest = Path(__file__).with_name('qnn.sha256').read_text().splitlines()
    manifest.extend(Path(__file__).with_name('qnn-headers.sha256').read_text().splitlines())
    for line in manifest:
        sha, path = line.split()
        if model is None and path == 'libmodel.so':
            continue
        file = model if path == 'libmodel.so' else sdk / path
        if path.startswith('include/'):
            dst = tmp / path
        else:
            dst = libs / file.name if path.endswith('.so') else tmp / 'assets/voice' / file.name
            if upgrade:
                installed = target / dst.relative_to(tmp)
                if installed.parent.resolve() != installed.parent:
                    raise ValueError('unexpected symbolic link in runtime pack')
                if installed.exists() or installed.is_symlink() or file.name != 'libQnnHtpPrepare.so':
                    check(installed, sha)
                    continue
        check(file, sha)
        dst.parent.mkdir(exist_ok=True, parents=True)
        shutil.copyfile(file, dst)
        check(dst, sha)
    if upgrade:
        prepare = libs / 'libQnnHtpPrepare.so'
        if prepare.exists():
            os.link(prepare, target / prepare.relative_to(tmp))
        (tmp / 'include').rename(target / 'include')
    elif target.exists():
        raise FileExistsError('Move app/voice-pack aside before replacing it')
    else:
        tmp.rename(target)
