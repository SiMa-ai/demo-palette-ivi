import base64
import copy
import math
import json
import re
from .errors import ServiceError

# Exact commands only: quoted, negated, and compound sentences remain ordinary text.
COMMANDS = {
    "homework help": "learning",
    "help my homework": "learning",
    "homework health": "learning",  # Observed NeatRide STT rendering of "homework help".
    "help homework": "learning",
    "help home work": "learning",
    "finish my homework": "assistant",
    "finish homework": "assistant",
    "finish home work": "assistant",
    "car assistant": "assistant",
    "look around": "vision",
    "stop looking around": "assistant",
    "let's look around": "vision",
    "let us look around": "vision",
    "start homework": "learning",
    "activate homework": "learning",
    "add homework": "learning",
    "help me with my homework": "learning",
    "set adapter": "learning",
    "set lora adapter": "learning",
    "stop homework": "assistant",
    "deactivate homework": "assistant",
    "remove homework": "assistant",
    "unset adapter": "assistant",
    "unset lora adapter": "assistant",
    "stop adapter": "assistant",
    "start camera game": "vision",
    "start the camera game": "vision",
    "stop camera game": "assistant",
    "stop the camera game": "assistant",
}


TASK_NAMES = {
    "assistant": "assistant",
    "car assistant": "assistant",
    "driving": "assistant",
    "driving mode": "assistant",
    "normal mode": "assistant",
    "normal assistant": "assistant",
    "homework": "learning",
    "homework mode": "learning",
    "homework help": "learning",
    "math": "learning",
    "math help": "learning",
    "math mode": "learning",
    "look around": "vision",
    "camera": "vision",
    "camera mode": "vision",
    "vision": "vision",
    "vision mode": "vision",
}
CAPTURE_REQUESTS = {
    "take a picture",
    "take a photo",
    "take a snapshot",
    "capture a frame",
    "capture this",
    "capture the scene",
    "take another picture",
    "take a new picture",
    "snap a photo",
    "capture a picture",
    "take a captured image",
    "take a new photo",
    "capture a new image",
    "capture a new frame",
    "take another photo",
    "take another snapshot",
    "capture an image",
    "take a new image",
    "new picture",
    "new capture",
    "recapture",
    "capture again",
    "take a snapshot of this",
    "take a picture of this",
    "capture image",
    "capture a new picture",
    "take a new capture",
    "refresh the picture",
    "update the picture",
    "take a photo of this",
    "capture another image",
}
VISION_REQUESTS = {
    "what can you see",
    "what do you see",
    "describe the scene",
    "describe what you see",
    "look at this",
    "what is in front of me",
    "what is in the camera view",
    "take a picture and describe it",
    "take a photo and tell me what you see",
}


def task_intent(text, previous="assistant"):
    """Bounded standalone intents; never fuzzy-match quoted or negated sentences."""
    phrase = re.sub(r"\s+", " ", text.strip().lower().replace("’", "'")).rstrip(".!?").strip()
    phrase = re.sub(r"^(?:(?:can|could) you )?(?:please )?", "", phrase)
    phrase = re.sub(r",? please$", "", phrase)
    if phrase in CAPTURE_REQUESTS:
        return "capture", None
    capture = r"(?:take|capture|snap) (?:a |another )?(?:new |fresh )?(?:picture|photo|image|snapshot|frame)"
    if re.fullmatch(
        capture
        + r"(?:,? (?:and|then) )(?:tell me|describe|what|which|where|how many|read|identify|explain|solve)\b.+",
        phrase,
    ):
        return "capture_question", None
    if phrase in {
        "look again",
        "describe the new scene",
        "take a new picture and describe it",
        "take a picture and describe it",
        "take a photo and tell me what you see",
    }:
        return "vision_capture", "vision"
    if phrase in VISION_REQUESTS:
        return "vision", "vision"
    if phrase in {
        "go back",
        "previous task",
        "back to the previous task",
        "go back to the previous task",
    }:
        return "switch", previous
    if phrase in {
        "back to driving",
        "back to normal",
        "back to the assistant",
        "i'm done",
        "i am done",
        "done",
        "done with homework",
        "stop homework help",
        "stop look around",
        "exit camera mode",
        "exit homework",
    }:
        return "switch", "assistant"
    if phrase in COMMANDS:
        return "switch", COMMANDS[phrase]
    if phrase in TASK_NAMES:
        return "switch", TASK_NAMES[phrase]
    match = re.fullmatch(r"(?:switch|change|go|return|take me)(?: back)? to (?:the )?(.+)", phrase)
    if match and match[1] in TASK_NAMES:
        return "switch", TASK_NAMES[match[1]]
    match = re.fullmatch(r"back to (?:the )?(.+)", phrase)
    if match and match[1] in TASK_NAMES:
        return "switch", TASK_NAMES[match[1]]
    return None, None


def spoken_vision_reply(text):
    """Publish one valid reply envelope; never route a visual answer as a car command."""
    value = text.strip()
    fenced = re.fullmatch(r"```(?:json)?\s*(.*?)\s*```", value, re.DOTALL | re.IGNORECASE)
    if fenced:
        value = fenced[1]
    try:
        parsed = json.loads(value)
    except ValueError:
        if value.startswith(("{", "[")) or not value:
            reply = "I couldn't read the visual response. Please ask me to look again."
        else:
            reply = value
    else:
        if isinstance(parsed, str):
            reply = parsed
        elif isinstance(parsed, dict):
            reply = next(
                (
                    parsed[k]
                    for k in ("reply", "description", "answer", "response", "text")
                    if isinstance(parsed.get(k), str) and parsed[k].strip()
                ),
                None,
            )
            if reply is None:
                reply = "I couldn't describe this scene. Please ask me to look again."
        else:
            reply = "I couldn't read the visual response. Please ask me to look again."
    return json.dumps({"reply": reply}, ensure_ascii=False)


def current_input(text):
    # Legacy NeatRide wrappers use line-start markers, not arbitrary quoted text.
    matches = list(re.finditer(r"(?m)^(?:Current User Input|Current Input):[ \t]*", text))
    return text[matches[-1].end() :] if matches else text


def normalize_content(content):
    if isinstance(content, str):
        return [{"type": "text", "text": content}]
    if not isinstance(content, list) or not content:
        raise ServiceError("Message content must be text or a nonempty content array")
    parts = []
    for original in content:
        if not isinstance(original, dict):
            raise ServiceError("Content parts must be objects")
        part = copy.deepcopy(original)
        if part.get("type") == "text" and isinstance(part.get("text"), str):
            parts.append({"type": "text", "text": part["text"]})
        elif part.get("type") in ("image", "image_url"):
            value = part.get("image") if part["type"] == "image" else part.get("image_url")
            value = value.get("url") if isinstance(value, dict) else value
            if (
                not isinstance(value, str)
                or not value.startswith("data:image/")
                or ";base64," not in value
            ):
                raise ServiceError("Images must be base64 data:image URLs")
            try:
                base64.b64decode(value.split(",", 1)[1], validate=True)
            except ValueError as exc:
                raise ServiceError("Invalid image base64") from exc
            parts.append({"type": "image_url", "image_url": {"url": value}})
        else:
            raise ServiceError("Unsupported or malformed message content part")
    return parts


def validate_car_state(value):
    allowed = {
        "version",
        "simulated",
        "navigation",
        "windows_open_percent",
        "climate",
        "access",
        "visibility",
        "energy",
        "media",
        "health",
        "last_vehicle_action",
        "screen",
        "vehicle_section",
        "dialogue",
    }
    if (
        not isinstance(value, dict)
        or set(value) - allowed
        or value.get("version") != 1
        or value.get("simulated") is not True
    ):
        raise ServiceError("Invalid car_state snapshot")

    def bounded(item, depth=0):
        if depth > 4:
            return False
        if item is None or isinstance(item, bool):
            return True
        if isinstance(item, (int, float)):
            return math.isfinite(item) and abs(item) <= 1000000000
        if isinstance(item, str):
            return len(item) <= 500
        if isinstance(item, list):
            return len(item) <= 16 and all(bounded(x, depth + 1) for x in item)
        if isinstance(item, dict):
            return len(item) <= 32 and all(
                isinstance(k, str) and len(k) <= 64 and bounded(v, depth + 1)
                for k, v in item.items()
            )
        return False

    if not bounded(value) or len(json.dumps(value, ensure_ascii=False).encode("utf-8")) > 6000:
        raise ServiceError("car_state snapshot is too large or malformed")
    return value


def validate_turn(body):
    if not isinstance(body, dict):
        raise ServiceError("Request body must be a JSON object")
    body = copy.deepcopy(body)
    if "car_state" in body:
        body["car_state"] = validate_car_state(body["car_state"])
    for key in ("stream", "use_camera"):
        if key in body and not isinstance(body[key], bool):
            raise ServiceError(f"{key} must be boolean")
    if "text" in body and not isinstance(body["text"], str):
        raise ServiceError("text must be a string")
    if "frame_id" in body and not isinstance(body["frame_id"], str):
        raise ServiceError("frame_id must be a string")
    if "messages" in body:
        messages = body["messages"]
        if not isinstance(messages, list) or not messages or len(messages) > 100:
            raise ServiceError("messages must contain between 1 and 100 entries")
        for msg in messages:
            if not isinstance(msg, dict) or msg.get("role") not in ("system", "user", "assistant"):
                raise ServiceError("Invalid message role")
            msg["content"] = normalize_content(msg.get("content"))
        if messages[-1]["role"] != "user":
            raise ServiceError("messages must end with a user message")
    elif not body.get("text", "").strip():
        raise ServiceError("Provide nonempty text or messages")
    options = {"max_tokens": 512}
    for key, minimum, maximum in (("max_tokens", 1, 8192), ("temperature", 0, 2), ("top_p", 0, 1)):
        if key in body:
            value = body[key]
            if (
                isinstance(value, bool)
                or not isinstance(value, (int, float))
                or not math.isfinite(value)
                or not minimum <= value <= maximum
            ):
                raise ServiceError(f"Invalid {key}")
            if key == "max_tokens" and not isinstance(value, int):
                raise ServiceError("max_tokens must be an integer")
            options[key] = value
    body["_options"] = options
    return body


def deduplicate_images(messages):
    """Keep each exact image only at its latest occurrence, preserving text/order."""
    result = copy.deepcopy(messages)
    seen = set()
    for message in reversed(result):
        content = message.get("content")
        if not isinstance(content, list):
            continue
        kept = []
        for part in reversed(content):
            if part.get("type") in ("image", "image_url"):
                value = part.get(part["type"])
                url = value.get("url") if isinstance(value, dict) else value
                if url in seen:
                    continue
                seen.add(url)
            kept.append(part)
        message["content"] = list(reversed(kept)) or [
            {"type": "text", "text": "[The same image is included later in this conversation.]"}
        ]
    return result


class VisionReplyStream:
    """Stream only speech text in a JSON reply; never forward model commands."""

    def __init__(self):
        self.raw = ""
        self.sent = ""
        self.started = False

    def push(self, chunk):
        self.raw += chunk
        value = self.raw.lstrip()
        fence = re.match(r"^```(?:json)?[ \t]*\n", value, re.IGNORECASE)
        if fence:
            value = value[fence.end() :].lstrip()
        match = re.match(r'^\{\s*"(?:reply|description|answer|response|text)"\s*:\s*"', value)
        if match:
            tail = value[match.end() :]
            end, escaped = 0, False
            # Only decode complete JSON string characters/escape sequences.
            for i, char in enumerate(tail):
                if char == '"' and not escaped:
                    break
                escaped = (not escaped) if char == "\\" else False
                end = i + 1
            candidate = tail[:end]
            while candidate:
                try:
                    decoded = json.loads('"' + candidate + '"')
                    break
                except ValueError:
                    candidate = candidate[:-1]
            else:
                decoded = ""
        elif value and value[0] not in '{["`':
            decoded = value
        else:
            return ""
        # Incomplete unicode escapes may decode to a lone surrogate; hold it.
        if decoded and 0xD800 <= ord(decoded[-1]) <= 0xDBFF:
            decoded = decoded[:-1]
        if not decoded.startswith(self.sent):
            return ""
        delta = decoded[len(self.sent) :]
        if not delta:
            return ""
        prefix = "" if self.started else '{"reply": "'
        self.started = True
        self.sent = decoded
        return prefix + json.dumps(delta, ensure_ascii=False)[1:-1]

    def finish(self):
        if self.started:
            return '"}'
        return spoken_vision_reply(self.raw)


def remove_image(messages, url):
    """Retire one superseded camera image without dropping conversation text."""
    result = copy.deepcopy(messages)
    for message in result:
        content = message.get("content")
        if not isinstance(content, list):
            continue
        kept = []
        for part in content:
            value = part.get("image_url") if part.get("type") == "image_url" else part.get("image")
            image_url = value.get("url") if isinstance(value, dict) else value
            if part.get("type") in ("image", "image_url") and image_url == url:
                continue
            kept.append(part)
        message["content"] = kept or [
            {"type": "text", "text": "[Previous camera picture replaced.]"}
        ]
    return result
