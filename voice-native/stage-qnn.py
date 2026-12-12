"""Stage a local QAIRT installation and optionally the generic SenseVoice library."""
from pathlib import Path
import hashlib
import os
import shutil
import sys
import tempfile

root = Path(__file__).resolve().parents[1]
sdk = Path(os.environ['QNN_SDK_ROOT'])
if len(sys.argv) > 2:
    raise SystemExit('Usage: stage-qnn.py [path/to/libmodel.so]')
model = Path(sys.argv[1]) if len(sys.argv) == 2 else None
target = root / 'app/voice-pack'
with tempfile.TemporaryDirectory(dir=target.parent) as work:
    tmp = Path(work)
    libs = tmp / 'jniLibs/arm64-v8a'
    libs.mkdir(parents=True)
    for line in Path(__file__).with_name('qnn.sha256').read_text().splitlines():
        sha, path = line.split()
        if model is None and Path(path).name in ('libmodel.so', 'libQnnHtpPrepare.so'):
            continue
        file = model if path == 'libmodel.so' else sdk / path
        if file.is_symlink() or not file.is_file():
            raise ValueError(path)
        dst = libs / file.name if path.endswith('.so') else tmp / 'assets/voice' / file.name
        dst.parent.mkdir(exist_ok=True, parents=True)
        shutil.copyfile(file, dst)
        with dst.open('rb') as src:
            if hashlib.file_digest(src, 'sha256').hexdigest() != sha:
                raise ValueError('SHA-256 mismatch for ' + path)
    if target.exists():
        raise FileExistsError('Move app/voice-pack aside before replacing it')
    tmp.rename(target)
