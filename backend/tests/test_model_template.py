"""Template configuration must preserve a recoverable original model config."""

import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

path = Path(__file__).resolve().parents[1] / "scripts/configure-command-template.py"
spec = importlib.util.spec_from_file_location("configure_template", path)
template = importlib.util.module_from_spec(spec)
spec.loader.exec_module(template)


class ModelTemplateTests(unittest.TestCase):
    def test_repeated_configuration_restores_exact_original(self):
        with tempfile.TemporaryDirectory() as folder:
            model = Path(folder)
            directory = model / "devkit"
            directory.mkdir()
            original = b'{"pipeline_cfg":{"chat_template":"original"}, "other": 42}\n'
            config = directory / "vlm_config.json"
            config.write_bytes(original)
            (directory / "chat_template.jinja").write_text(template.GENERATION_MARKER)
            template.configure(model)
            template.configure(model)
            data = json.loads(config.read_text())
            self.assertEqual(data["other"], 42)
            self.assertEqual(data["pipeline_cfg"]["chat_template"].count("NEATRIDE_JSON_V1"), 1)
            template.configure(model, restore=True)
            self.assertEqual(config.read_bytes(), original)

    def test_invalid_marker_does_not_modify_config(self):
        with tempfile.TemporaryDirectory() as folder:
            model = Path(folder)
            directory = model / "devkit"
            directory.mkdir()
            config = directory / "vlm_config.json"
            config.write_text('{"pipeline_cfg": {}}')
            (directory / "chat_template.jinja").write_text("unsupported")
            with self.assertRaises(ValueError):
                template.configure(model)
            self.assertEqual(config.read_text(), '{"pipeline_cfg": {}}')
            self.assertFalse((directory / "neatride-original-vlm_config.json").exists())
