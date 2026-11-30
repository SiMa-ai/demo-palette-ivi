from dataclasses import dataclass, field
import threading
import time
import uuid
from .errors import ServiceError


@dataclass
class Session:
    id: str
    mode: str = "assistant"
    previous_mode: str = "assistant"
    history: list = field(default_factory=list)
    frame: object = None
    system_prompt: str | None = None
    last_turn: dict | None = None
    context_expired: bool = False
    last_activity: float = field(default_factory=time.monotonic)


class Sessions:
    def __init__(self, capacity):
        self.capacity = capacity
        self.lock = threading.RLock()
        self.items = {}

    def create(self):
        return self.get(uuid.uuid4().hex, create=True)

    def get(self, session_id="neatride", create=False):
        if (
            not isinstance(session_id, str)
            or len(session_id) > 80
            or not session_id.replace("-", "").isalnum()
        ):
            raise ServiceError("Invalid session ID")
        with self.lock:
            if session_id not in self.items:
                if not create and session_id != "neatride":
                    raise ServiceError("Unknown session; create one with POST /api/sessions", 404)
                if len(self.items) >= self.capacity:
                    raise ServiceError("Session limit reached; delete an unused session", 429)
                self.items[session_id] = Session(session_id)
            return self.items[session_id]
