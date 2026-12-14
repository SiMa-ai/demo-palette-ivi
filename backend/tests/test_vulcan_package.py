"""Component metadata and installers without a DevKit or connected tablet."""

import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import tarfile
import tempfile
import unittest
import venv

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("vulcan_package", ROOT / "tools/ci/prepare-vulcan-package.py")
package = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(package)


class PackageTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.bin = self.root / "bin"
        self.bin.mkdir()
        self.env = dict(os.environ, HOME=str(self.root), PATH=f"{self.bin}:{os.environ['PATH']}")

    def fake(self, name, body):
        path = self.bin / name
        path.write_text("#!/bin/bash\nset -eu\n" + body)
        path.chmod(0o755)
        return path

    def prepare(self, component, filename):
        directory = self.root / component
        directory.mkdir()
        (directory / filename).write_bytes(b"payload")
        metadata = package.prepare(component, directory, "0.1.0+test", "a" * 40)
        for resource, expected in metadata["resources-checksum"].items():
            self.assertEqual(hashlib.sha256((directory / resource).read_bytes()).hexdigest(), expected)
        return directory, metadata

    def test_backend_metadata_and_support_bundle(self):
        directory, metadata = self.prepare("backend", "neatride-0.1.0-py3-none-any.whl")
        self.assertEqual(metadata["name"], "demo-ivi")
        self.assertEqual(metadata["platforms"][0]["type"], "board")
        self.assertEqual(json.loads((directory / "metadata.json").read_text()), metadata)
        with tarfile.open(directory / "demo-ivi-backend-support.tar.gz") as archive:
            names = archive.getnames()
        self.assertIn("scripts/start-demo.sh", names)
        self.assertIn("scripts/setup-models.sh", names)
        self.assertIn("config/neatride.env.example", names)
        self.assertFalse(any(".env" == Path(name).name or name.startswith("tests/") for name in names))

    def test_apk_metadata_does_not_download_backend_resources(self):
        _, metadata = self.prepare("apk", "demo.apk")
        self.assertEqual(metadata["name"], "demo-ivi-apk")
        self.assertEqual(metadata["platforms"], [{"type": "host", "os": ["linux", "mac"]}])
        self.assertEqual(metadata["resources"], ["demo.apk", "install-apk.sh"])
        self.assertTrue(metadata["apk"]["signed"])
        self.assertEqual(metadata["installation"]["script"], "bash install-apk.sh demo.apk --signed")

    def test_unsigned_apk_is_identified_and_cannot_be_installed(self):
        directory, metadata = self.prepare("apk", "demo-unsigned.apk")
        self.assertFalse(metadata["apk"]["signed"])
        result = subprocess.run(["bash", str(directory / "install-apk.sh"), "demo-unsigned.apk", "--unsigned"],
                                env=self.env, capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unsigned", result.stderr)

    def test_debug_signed_apk_has_an_installable_test_variant(self):
        _, metadata = self.prepare("apk", "demo-ivi-0.1.0-debug.apk")
        self.assertTrue(metadata["apk"]["signed"])
        self.assertEqual(metadata["apk"]["signing"], "debug")
        self.assertIn("debug-signed test build", metadata["description"])
        self.assertTrue(metadata["installation"]["script"].endswith(" --signed"))

    def test_apk_install_selects_tablet_and_preserves_existing_data(self):
        directory, _ = self.prepare("apk", "demo.apk")
        calls = self.root / "adb-calls"
        self.env["ADB_CALLS"] = str(calls)
        self.fake("adb", '''printf '%s\\n' "$*" >> "$ADB_CALLS"
if [[ "$1" == devices ]]; then printf 'List of devices attached\\ntablet1 device\\n';
elif [[ "$3" == shell ]]; then printf '28\\r\\n'; fi
''')
        subprocess.run(["bash", str(directory / "install-apk.sh"), "demo.apk", "--signed"], env=self.env, check=True, capture_output=True)
        commands = calls.read_text()
        self.assertIn("-s tablet1 install -r", commands)
        self.assertNotIn("uninstall", commands)

    def test_apk_install_rejects_ambiguous_devices_and_old_android(self):
        directory, _ = self.prepare("apk", "demo.apk")
        self.fake("adb", '''if [[ "$1" == devices ]]; then printf 'List of devices attached\\na device\\nb device\\n';
else printf '27\\n'; fi
''')
        command = ["bash", str(directory / "install-apk.sh"), "demo.apk", "--signed"]
        result = subprocess.run(command, env=self.env, capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("exactly one", result.stderr)
        self.env["ANDROID_SERIAL"] = "a"
        result = subprocess.run(command, env=self.env, capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Android 9", result.stderr)

    def test_backend_install_preserves_configuration_and_does_not_start_services(self):
        directory, _ = self.prepare("backend", "neatride-0.1.0-py3-none-any.whl")
        support = directory / "demo-ivi-backend-support"
        support.mkdir()
        # Match sima-cli's archive-name extraction directory.
        with tarfile.open(directory / "demo-ivi-backend-support.tar.gz") as archive:
            archive.extractall(support, filter="data")
        self.fake("uname", 'if [[ "$1" == -s ]]; then echo Linux; else echo aarch64; fi\n')
        calls = self.root / "python-calls"
        self.env["PYTHON_CALLS"] = str(calls)
        python = self.fake("runtime-python", '''printf '%s\\n' "$*" >> "$PYTHON_CALLS"
if [[ "${2:-}" == venv ]]; then
  mkdir -p "$4/bin"
  cp "$0" "$4/bin/python"
fi
''')
        self.env["PYNEAT_PYTHON"] = str(python)
        target = self.root / "installed"
        target.mkdir()
        (target / ".env").write_text("existing-private-settings")
        self.env["DEMO_IVI_HOME"] = str(target)
        subprocess.run(["bash", str(directory / "install-backend.sh"), "neatride-0.1.0-py3-none-any.whl"], env=self.env, check=True, capture_output=True)
        self.assertEqual((target / ".env").read_text(), "existing-private-settings")
        self.assertTrue((target / "scripts/start-demo.sh").is_file())
        self.assertIn("-m pip install --upgrade", calls.read_text())
        self.assertNotIn("launcher", calls.read_text())

    def test_backend_install_rejects_host_before_creating_environment(self):
        directory, _ = self.prepare("backend", "neatride-0.1.0-py3-none-any.whl")
        self.fake("uname", 'if [[ "$1" == -s ]]; then echo Linux; else echo x86_64; fi\n')
        target = self.root / "installed"
        self.env["DEMO_IVI_HOME"] = str(target)
        result = subprocess.run(
            ["bash", str(directory / "install-backend.sh"), "neatride-0.1.0-py3-none-any.whl"],
            env=self.env, capture_output=True, text=True,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Modalix", result.stderr)
        self.assertFalse(target.exists())

    def test_backend_environment_can_import_parent_sdk_bindings(self):
        directory, _ = self.prepare("backend", "neatride-0.1.0-py3-none-any.whl")
        support = directory / "demo-ivi-backend-support"
        support.mkdir()
        with tarfile.open(directory / "demo-ivi-backend-support.tar.gz") as archive:
            archive.extractall(support, filter="data")
        sdk = self.root / "sdk"
        venv.EnvBuilder(with_pip=False).create(sdk)
        python = sdk / "bin/python"
        sites = json.loads(subprocess.check_output([
            str(python), "-c", "import json,site;print(json.dumps(site.getsitepackages()))",
        ]))
        (Path(sites[0]) / "pyneat.py").write_text(
            "from types import SimpleNamespace\ngenai = SimpleNamespace(GenAIServer=object)\n"
        )
        # Stub package installation only; exercise real venv creation and SDK imports.
        pip_stub = self.root / "pip-stub"
        pip_stub.mkdir()
        (pip_stub / "pip.py").write_text("pass\n")
        self.fake("uname", 'if [[ "$1" == -s ]]; then echo Linux; else echo aarch64; fi\n')
        target = self.root / "installed"
        env = dict(self.env, PYNEAT_PYTHON=str(python), DEMO_IVI_HOME=str(target),
                   PYTHONPATH=os.pathsep.join((str(pip_stub), str(ROOT / "backend"))))
        subprocess.run(
            ["bash", str(directory / "install-backend.sh"), "neatride-0.1.0-py3-none-any.whl"],
            env=env, check=True, capture_output=True,
        )
        result = subprocess.check_output([
            str(target / ".venv/bin/python"), "-c", "import pyneat;print(pyneat.__file__)",
        ], env=env, text=True)
        self.assertIn(str(sdk), result)

    def test_rejects_missing_or_multiple_payloads(self):
        directory = self.root / "outputs"
        directory.mkdir()
        with self.assertRaises(ValueError):
            package.prepare("apk", directory, "0.1.0", "a" * 40)
        for name in ("one.apk", "two.apk"):
            (directory / name).touch()
        with self.assertRaises(ValueError):
            package.prepare("apk", directory, "0.1.0", "a" * 40)
