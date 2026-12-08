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
    last_access: float = field(default_factory=time.monotonic)
    last_activity: float = field(default_factory=time.monotonic)


class Sessions:
    def __init__(self, capacity, idle_seconds=600.0):
        self.capacity = capacity
        self.idle_seconds = idle_seconds
        self.lock = threading.RLock()
        self.items = {}

    def create(self, protected=()):
        with self.lock:
            now = time.monotonic()
            for key, item in list(self.items.items()):
                if key not in protected and now - item.last_access >= self.idle_seconds:
                    del self.items[key]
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
            self.items[session_id].last_access = time.monotonic()
            return self.items[session_id]
