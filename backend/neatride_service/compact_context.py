"""Deterministic context packing only; never interprets or executes user commands."""

import copy
import json


def compact_state(state):
    """Preserve state semantics including false/zero/null; remove only transport metadata
    and coordinates that cannot be used by the supported numbered-place actions.
    """
    result = copy.deepcopy(state)
    result.pop("version", None)
    result.pop("simulated", None)
    nav = result.get("navigation")
    if isinstance(nav, dict):
        for place in nav.get("place_results", []):
            if isinstance(place, dict):
                place.pop("latitude", None)
                place.pop("longitude", None)
    return json.dumps(result, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def bounded_history(history, turns=2, max_chars=6000):
    """Keep whole recent user/assistant groups; never cut a command or leave orphan replies."""
    groups = []
    for message in history:
        if message.get("role") == "user":
            groups.append([message])
        elif message.get("role") == "assistant" and groups:
            groups[-1].append(message)
    kept, size = [], 0
    for group in reversed(groups[-turns:]):
        cost = len(json.dumps(group, ensure_ascii=False))
        if size + cost > max_chars:
            break
        kept.insert(0, group)
        size += cost
    return [copy.deepcopy(m) for group in kept for m in group]
