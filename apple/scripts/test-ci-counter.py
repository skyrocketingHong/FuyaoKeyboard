"""Exercise counter persistence without touching a repository variable or local counter."""
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

source = Path(__file__).resolve().parent
with tempfile.TemporaryDirectory() as directory:
    root = Path(directory)
    scripts = root / "apple/scripts"
    scripts.mkdir(parents=True)
    (root / "android").symlink_to(source.parents[1] / "android")
    for name in ("ci-counter.sh", "reserve-build-number.py"):
        shutil.copy(source / name, scripts)
    variable = root / "variable"
    variable.write_text("0 - 0")
    gh = root / "gh"
    gh.write_text("""#!/bin/bash
set -eu
if [[ $2 == --silent ]]; then
    [[ $4 == PATCH && $5 == repos/example/test/actions/variables/APPLE_BUILD_COUNTER ]] || exit 1
    if [[ $FAULT == mismatch ]]; then
        echo "stale receipt" > variable
    else
        echo "${9#value=}" > variable
    fi
else
    [[ $2 == repos/example/test/actions/variables/APPLE_BUILD_COUNTER && $4 == .value ]] || exit 1
    cat variable
fi
""")
    gh.chmod(0o700)
    counter = root / "apple/.build-counter"
    config = root / "build/apple/ci-version.xcconfig"

    def issue(run, attempt=1, phase="beta", success=True, fault="", event="push"):
        counter.unlink(missing_ok=True)
        config.unlink(missing_ok=True)
        environment = dict(GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="github-hosted",
                           GITHUB_EVENT_NAME=event, GITHUB_RUN_ID=str(run), GITHUB_SHA="a" * 40,
                           GITHUB_REPOSITORY="example/test", GITHUB_RUN_ATTEMPT=str(attempt),
                           FUYAO_BUILD_PHASE=phase, GITHUB_ENV=str(root / "env"), FAULT=fault,
                           PATH=f"{root}:{os.environ['PATH']}")
        result = subprocess.run(["/bin/bash", scripts / "ci-counter.sh"], env=environment,
                                capture_output=True, text=True)
        assert (result.returncode == 0) == success, result.stderr
        return config.read_text() if success else None

    issue(1, event="pull_request", success=False)
    assert variable.read_text() == "0 - 0"
    first = issue(2)
    assert first == issue(2, attempt=2)
    assert "CURRENT_PROJECT_VERSION = 1\n" in first
    issue(2, attempt=3, phase="release", success=False)
    assert "CURRENT_PROJECT_VERSION = 2\n" in issue(3, phase="release")
    issue(2, attempt=4, success=False)
    issue(4, fault="mismatch", success=False)
    issue(5, success=False)
