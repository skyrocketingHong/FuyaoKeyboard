import runpy
from pathlib import Path

train = runpy.run_path(str(Path(__file__).with_name("reserve-build-number.py")))["train"]
assert train("27.3.4", "27.3.1", "1B112", 1, "beta") == "1B9112"
assert train("27.3.4", "27.3.1", "1B112", 2, "release") == "1D113"
assert train("27.26.0", "27.25.0", "1Z8", 3, "release") == "1AA3"
assert train("28.0.0", "27.3.1", "1D8", 1, "release") == "2A1"
try:
    train("27.1.1", "27.1.0", "1D8", 1, "release")
except ValueError:
    pass
else:
    raise AssertionError("Accepted an invalid historical train rollback")

import subprocess
import tempfile
import shutil
import sys

with tempfile.TemporaryDirectory() as stage:
    root = Path(stage)
    folder = root / "apple/scripts"
    folder.mkdir(parents=True)
    path = Path(__file__).with_name("reserve-build-number.py").resolve()
    script = shutil.copy(path, folder)
    (root / "android").symlink_to(path.parents[2] / "android")
    def issue(*args):
        return subprocess.check_output([sys.executable, script, *args])
    expected = issue()
    assert issue("--reserve") == issue("--reuse") == expected
    assert issue() != expected
    jobs = [subprocess.Popen([sys.executable, script, "--reserve"], stdout=subprocess.PIPE) for _ in range(4)]
    outputs = [job.communicate()[0] for job in jobs]
    assert all(job.returncode == 0 for job in jobs) and len(set(outputs)) == 4
    assert (root / "apple/.build-counter").read_text().startswith("5 ")
