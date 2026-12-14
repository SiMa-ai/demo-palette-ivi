import argparse
import contextlib
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from neatride_service.setup_models import configure


class ModelSetupTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        (self.root / "config").mkdir()
        (self.root / "config/neatride.env.example").write_text(
            "NEATRIDE_MODEL_PATH=models/missing\nWHISPER_MODEL_PATH=\n"
        )

    def model(self, name="models/chat"):
        p = self.root / name
        (p / "devkit").mkdir(parents=True)
        (p / "devkit/vlm_config.json").write_text("{}")
        return p

    def setup(self, **kwargs):
        values = dict(
            root=self.root,
            model_path=None,
            model_id=None,
            model_variant=None,
            model_branch="main",
            model_staging=False,
            asr_path=None,
            kokoro_bundle=None,
            wake_dir=None,
            if_available=False,
        )
        with contextlib.redirect_stdout(io.StringIO()):
            return configure(argparse.Namespace(**(values | kwargs)))

    def test_auto_detects_model_and_quotes_paths(self):
        model = self.model("models/chat with spaces")
        self.setup()
        self.assertIn(f"NEATRIDE_MODEL_PATH='{model}'", (self.root / ".env").read_text())
        self.assertEqual((self.root / ".env").stat().st_mode & 0o777, 0o600)

    def test_existing_settings_preserved_and_idempotent(self):
        model = self.model()
        config = self.root / ".env"
        text = f"# device\nNEATRIDE_MODEL_PATH={model}\nSECRET='unchanged'\n"
        config.write_text(text)
        self.setup()
        self.setup()
        self.assertEqual(config.read_text(), text)

    def test_ambiguous_models_rejected(self):
        self.model("models/one")
        self.model("models/two")
        with self.assertRaisesRegex(ValueError, "Multiple"):
            self.setup()
        self.assertFalse((self.root / ".env").exists())

    def test_invalid_optional_path_preserves_config(self):
        self.model()
        config = self.root / ".env"
        config.write_text("SECRET=unchanged\n")
        with self.assertRaisesRegex(ValueError, "WHISPER_MODEL_PATH"):
            self.setup(asr_path="missing")
        self.assertEqual(config.read_text(), "SECRET=unchanged\n")

    def test_download_uses_supported_cli_and_records_no_download_urls(self):
        model = self.model()
        receipt = {"path": str(model), "run_id": "approved", "download_url": "private"}
        with patch("neatride_service.setup_models.subprocess.run") as run:
            run.return_value = subprocess.CompletedProcess([], 0, json.dumps(receipt), "")
            self.setup(model_id="chat", model_variant="deployed", model_staging=True)
        command = run.call_args.args[0]
        self.assertEqual(command[:3], ["sima-cli", "models", "download"])
        self.assertIn("--json", command)
        self.assertNotIn("--force", command)
        record = json.loads((self.root / "models/setup-receipt.json").read_text())
        self.assertEqual(record["run_id"], "approved")
        self.assertNotIn("download_url", record)

    def test_failed_download_preserves_config(self):
        config = self.root / ".env"
        config.write_text("SECRET=unchanged\n")
        with patch(
            "neatride_service.setup_models.subprocess.run",
            side_effect=subprocess.CalledProcessError(1, ["sima-cli"]),
        ):
            with self.assertRaises(subprocess.CalledProcessError):
                self.setup(model_id="chat", model_variant="deployed")
        self.assertEqual(config.read_text(), "SECRET=unchanged\n")

    def test_no_download_when_installer_has_no_models(self):
        with patch("neatride_service.setup_models.subprocess.run") as run:
            self.assertEqual(self.setup(if_available=True), 0)
        run.assert_not_called()
        self.assertFalse((self.root / ".env").exists())

    def test_bad_download_receipt_does_not_fall_back_to_old_model(self):
        self.model()
        with patch("neatride_service.setup_models.subprocess.run") as run:
            run.return_value = subprocess.CompletedProcess([], 0, '{"path": ""}', "")
            with self.assertRaisesRegex(ValueError, "directory path"):
                self.setup(model_id="chat", model_variant="deployed")
        self.assertFalse((self.root / ".env").exists())
