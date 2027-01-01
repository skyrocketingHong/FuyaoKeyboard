import unittest
from contextlib import chdir
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import release


class StageSignedPackagesTest(unittest.TestCase):
    def test_relative_packages_are_resolved_from_the_caller(self):
        builds = {"release": ("1A2", 2), "debug": ("1A91", 91)}
        with TemporaryDirectory() as workspace, chdir(workspace):
            folder = Path("packages")
            folder.mkdir()
            expected = {key: Path.cwd() / folder / release.filename(key, builds)
                        for key in release.OUTPUTS}
            for apk in expected.values():
                apk.touch()
            (folder / release.SUMS).touch()

            # Stop at the verification boundary, before any GitHub calls.
            with (
                patch.object(release, "pair", return_value=builds),
                patch.object(release, "verify", side_effect=SystemExit) as verify,
                self.assertRaises(SystemExit),
            ):
                release.stage_signed_packages(folder, "commit")

            verify.assert_called_once_with(expected, "commit", builds)

    def test_symlink_is_rejected_before_resolving_packages(self):
        with TemporaryDirectory() as workspace, chdir(workspace):
            Path("artifacts").mkdir()
            Path("packages").symlink_to("artifacts", target_is_directory=True)
            with self.assertRaisesRegex(SystemExit, "Missing signed CI packages"):
                release.stage_signed_packages(Path("packages"), "commit")


if __name__ == "__main__":
    unittest.main()
