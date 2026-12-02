"""CI versions must remain valid for supported Git branch names."""

import os
from pathlib import Path
import subprocess
import unittest

ROOT = Path(__file__).resolve().parents[2]


class ComputeVersionTests(unittest.TestCase):
    def compute(self, branch, **overrides):
        env = {key: value for key, value in os.environ.items() if not key.startswith("GITHUB_")}
        env.update(
            VERSION_BRANCH=branch, VERSION_SHA="a" * 40, BUILD_TIME="20261202000000", **overrides
        )
        result = subprocess.check_output(
            ["bash", str(ROOT / "tools/ci/compute-version.sh")], env=env, text=True
        )
        return dict(line.split("=", 1) for line in result.splitlines())

    def test_branch_names_produce_valid_local_versions(self):
        cases = {
            "feat/foo--bar": "feat-foo-bar",
            "feat/foo---bar": "feat-foo-bar",
            "feat/foo-.-bar": "feat-foo-bar",
            "feat/foo__--bar": "feat-foo-bar",
            "Release/1.2": "release-1.2",
            "claude/project-thread-bxip99": "claude-project-thread-bxip99",
            "---": "detached",
        }
        base = (ROOT / "VERSION").read_text().strip()
        for branch, expected in cases.items():
            with self.subTest(branch=branch):
                result = self.compute(branch)
                self.assertEqual(result["kind"], "branch")
                self.assertEqual(
                    result["version"],
                    f"{base}+{expected}.aaaaaaaaaaaa.20261202000000",
                )
                # PEP 440 local identifiers allow single separators between segments.
                self.assertRegex(
                    result["version"].split("+", 1)[1], r"^[a-z0-9]+(?:[-_.][a-z0-9]+)*$"
                )

    def test_release_tags_keep_their_version(self):
        result = self.compute("ignored", GITHUB_REF_TYPE="tag", GITHUB_REF_NAME="v0.3.1")
        self.assertEqual(result["kind"], "tag")
        self.assertEqual(result["version"], "0.3.1")
