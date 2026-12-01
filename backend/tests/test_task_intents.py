import json
import unittest
from neatride_service.messages import (
    task_intent,
    spoken_vision_reply,
    deduplicate_images,
    VisionReplyStream,
)


class IntentTests(unittest.TestCase):
    def test_natural_switch_and_back_phrases(self):
        for text, expected in [
            ("Please switch to homework.", "learning"),
            ("Can you help me with my homework?", "learning"),
            ("Can you please switch to homework?", "learning"),
            ("Go to camera mode", "vision"),
            ("Switch to look around", "vision"),
            ("Back to driving", "assistant"),
            ("I'm done", "assistant"),
        ]:
            with self.subTest(text=text):
                self.assertEqual(task_intent(text), ("switch", expected))
        self.assertEqual(task_intent("go back", "learning"), ("switch", "learning"))

    def test_camera_actions(self):
        self.assertEqual(task_intent("Take a picture, please"), ("capture", None))
        self.assertEqual(task_intent("What can you see?"), ("vision", "vision"))
        self.assertEqual(
            task_intent("Take a new picture and tell me what is on the desk"),
            ("capture_question", None),
        )
        self.assertEqual(task_intent("Do not take a new picture and describe it"), (None, None))
        for text in [
            "Do not take a picture",
            'Explain "go back"',
            "Switch to homework and drive home",
        ]:
            self.assertEqual(task_intent(text), (None, None))

    def test_observed_homework_transcription_is_only_a_standalone_switch(self):
        self.assertEqual(task_intent("Homework health."), ("switch", "learning"))
        self.assertEqual(task_intent("Let's look around."), ("switch", "vision"))
        self.assertEqual(task_intent("Don't say let's look around"), (None, None))
        self.assertEqual(task_intent("Done."), ("switch", "assistant"))
        self.assertEqual(task_intent("Tell me when it is done"), (None, None))
        self.assertEqual(task_intent("Please switch to homework health"), (None, None))
        self.assertEqual(task_intent("Tell me about homework health"), (None, None))

    def test_spoken_reply_envelope(self):
        for raw, reply in [
            ("A red chair.", "A red chair."),
            ('```json\n{"reply":"A chair."}\n```', "A chair."),
            ('{"description":"A desk."}', "A desk."),
            ('{"reply":"A café.","command":"open window"}', "A café."),
        ]:
            result = json.loads(spoken_vision_reply(raw))
            self.assertEqual(result, {"reply": reply})
        for raw in ["", '{"reply":"unfinished', '{"command":"open windows"}']:
            result = json.loads(spoken_vision_reply(raw))
            self.assertEqual(set(result), {"reply"})
            self.assertTrue(result["reply"])


class ImageDedupTests(unittest.TestCase):
    def test_preserves_distinct_images_and_text_without_mutating_input(self):
        def image(url):
            return {"type": "image_url", "image_url": {"url": url}}

        source = [
            {
                "role": "user",
                "content": [{"type": "text", "text": "first"}, image("a"), image("b")],
            },
            {"role": "user", "content": [{"type": "text", "text": "followup"}, image("a")]},
        ]
        result = deduplicate_images(source)
        self.assertEqual(len(source[0]["content"]), 3)
        self.assertEqual(result[0]["content"], [{"type": "text", "text": "first"}, image("b")])
        self.assertEqual(result[1], source[1])

    def test_image_only_duplicate_still_has_valid_content(self):
        image = {"type": "image_url", "image_url": {"url": "a"}}
        result = deduplicate_images(
            [{"role": "user", "content": [image]}, {"role": "user", "content": [image]}]
        )
        self.assertEqual(result[0]["content"][0]["type"], "text")
        self.assertEqual(result[1]["content"], [image])


class VisionStreamingTests(unittest.TestCase):
    def test_split_json_escapes_unicode_and_commands(self):
        stream = VisionReplyStream()
        raw = '{"reply":"A \\"chair\\" and café \u2600", "command":"open windows"}'
        # Character-by-character exercises every possible split boundary.
        output = "".join(stream.push(char) for char in raw) + stream.finish()
        self.assertEqual(json.loads(output), {"reply": 'A "chair" and café ☀'})

    def test_plain_fenced_and_malformed(self):
        for raw in [
            "A table.",
            '```json\n{"reply":"A table."}\n```',
            '{"command":"open windows"}',
            '{"reply":"A table',
        ]:
            stream = VisionReplyStream()
            output = "".join(stream.push(char) for char in raw) + stream.finish()
            result = json.loads(output)
            self.assertEqual(set(result), {"reply"})
            self.assertTrue(result["reply"])

    def test_unicode_escape_and_surrogate_splits(self):
        for raw in [r'{"reply":"sun \u2600"}', r'{"reply":"car \ud83d\ude97"}']:
            stream = VisionReplyStream()
            output = "".join(stream.push(char) for char in raw) + stream.finish()
            self.assertEqual(json.loads(output), json.loads(raw))
