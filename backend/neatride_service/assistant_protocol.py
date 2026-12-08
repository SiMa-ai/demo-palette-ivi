"""Single-pass model protocol; JSON escaping belongs to the server, not the model."""

import json

FAILURE = "I couldn't interpret that command reliably. No controls were changed. Please rephrase."


def readable_reply(text):
    # Reject protocol/code accidentally nested inside a spoken reply.
    return bool(text.strip()) and not text.lstrip().startswith(
        ("{", "[", "`", "COMMAND:", "REPLY:")
    )


def envelope(text):
    """Accept an explicit single-field result; never guess a malformed command."""
    value = text.strip()
    for prefix, key in (("COMMAND:", "command"), ("REPLY:", "reply")):
        if value.startswith(prefix):
            content = value[len(prefix) :].strip()
            if not content or (key == "command" and ("\n" in content or "\r" in content)):
                return None
            if key == "reply" and not readable_reply(content):
                return None
            return {key: content}
    # Existing sessions/custom prompts may still use the previous JSON protocol.
    try:
        obj = json.loads(value)
    except (ValueError, TypeError):
        return None
    if (
        isinstance(obj, dict)
        and len(obj) == 1
        and next(iter(obj)) in ("command", "reply")
        and isinstance(next(iter(obj.values())), str)
        and next(iter(obj.values())).strip()
    ):
        if "command" in obj and any(c in obj["command"] for c in "\r\n"):
            return None
        if "reply" in obj and not readable_reply(obj["reply"]):
            return None
        return obj
    return None


def canonical(text):
    obj = envelope(text)
    if obj is None:
        return None
    key, value = next(iter(obj.items()))
    return ("COMMAND: " if key == "command" else "REPLY: ") + value


class AssistantStream:
    """Stream replies immediately; publish commands only after complete validation."""

    def __init__(self, initial_text=""):
        self.raw = initial_text
        self.reply_started = False
        self.emitted = 0
        self.valid = False

    def push(self, text):
        self.raw += text
        stripped = self.raw.lstrip()
        if not stripped.startswith("REPLY:"):
            return ""
        content = stripped[len("REPLY:") :].lstrip()
        if not content or content[0] in "{[`":
            return ""
        if any(
            prefix.startswith(content) or content.startswith(prefix)
            for prefix in ("COMMAND:", "REPLY:")
        ):
            return ""
        delta = content[self.emitted :]
        self.emitted = len(content)
        start = "" if self.reply_started else '{"reply":"'
        self.reply_started = True
        return start + json.dumps(delta, ensure_ascii=False)[1:-1]

    def finish(self, reason="stop"):
        obj = envelope(self.raw)
        # A truncated action is never executable, even when its prefix looks valid.
        self.valid = obj is not None and not (reason == "length" and "command" in obj)
        if self.reply_started:
            return '"}'
        return json.dumps(obj if self.valid else {"reply": FAILURE}, ensure_ascii=False)


def render_state_reference(payload, state):
    """Render an explicit model-selected health field; never infer a user intent."""
    import re

    obj = json.loads(payload)
    reply = obj.get("reply", "")
    if "reply" not in obj:
        return payload
    health = state.get("health", {})
    if not isinstance(health, dict):
        health = {}
    if re.search(r"\bhealth\.needs_attention\b", reply):
        items = health.get("needs_attention")
        if isinstance(items, list) and all(isinstance(item, str) for item in items):
            obj["reply"] = (
                " ".join(items)
                if items
                else "No attention items are reported in the current car status."
            )
        else:
            obj["reply"] = "I don't have the current car status. Please try again."
        if re.fullmatch(
            r"(?:I have the following attention items:\s*)?health\.needs_attention[.!]?",
            reply.strip(),
            re.I,
        ):
            return json.dumps(obj, ensure_ascii=False)
        # The model sometimes wraps the same field in both a summary and an
        # item-list sentence. This exact redundant form contains no other facts.
        if re.fullmatch(
            r"The current car status indicates:\s*health\.needs_attention\s+are available\.\s*Specific items are:\s*health\.needs_attention[.!]?",
            reply.strip(),
            re.I,
        ):
            return json.dumps(obj, ensure_ascii=False)
        reply = re.sub(r"\bhealth\.needs_attention\b", lambda _: obj["reply"].rstrip("."), reply)
        obj["reply"] = reply
    if re.search(r"\bhealth\.tire_pressure(?:_psi)?\b", reply):
        import math

        values = health.get("tire_pressure_psi")
        labels = [
            ("driver_front", "Driver front"),
            ("passenger_front", "Passenger front"),
            ("driver_rear", "Driver rear"),
            ("passenger_rear", "Passenger rear"),
        ]
        if isinstance(values, dict) and all(
            isinstance(values.get(k), (int, float))
            and not isinstance(values[k], bool)
            and math.isfinite(values[k])
            and values[k] >= 0
            for k, _ in labels
        ):
            if (
                values["driver_front"] == values["passenger_front"]
                and values["driver_rear"] == values["passenger_rear"]
            ):
                spoken = f"Front tires: {values['driver_front']:g} PSI; rear tires: {values['driver_rear']:g} PSI"
            else:
                spoken = "; ".join(f"{label}: {values[k]:g} PSI" for k, label in labels)
        else:
            spoken = "Current tire pressure readings are unavailable"
        obj["reply"] = re.sub(r"\bhealth\.tire_pressure(?:_psi)?\b", lambda _: spoken, reply)
    # Unrecognized field references must not be read aloud as an answer.
    if re.search(r"\bhealth\.[A-Za-z_][\w.]*", obj["reply"]):
        obj["reply"] = "I couldn't read that status reliably. Please ask again."
    if obj["reply"] != json.loads(payload).get("reply"):
        return json.dumps(obj, ensure_ascii=False)
    return payload
