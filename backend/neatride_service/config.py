from dataclasses import dataclass
import os


@dataclass(frozen=True)
class Config:
    neat_url: str = "http://127.0.0.1:9998"
    model: str = "neatride"
    asr_model: str = "whisper"
    asr_enabled: bool = False
    piper_model: str = ""
    adapter: str = ""
    camera_host: str = "127.0.0.1"
    camera_port: int = 6000
    camera_width: int = 640
    camera_height: int = 480
    camera_timeout: float = 3.0
    camera_max_age: float = 2.0
    read_timeout: float = 300.0
    max_sessions: int = 32
    adapter_cache_seconds: float = 30.0
    vision_max_tokens: int = 128
    history_turns: int = 12
    assistant_json_prefill: bool = False
    compact_assistant_context: bool = False
    assistant_history_turns: int = 4
    idle_context_seconds: float = 600.0

    def __post_init__(self):
        if not self.neat_url.startswith(("http://", "https://")):
            raise ValueError("neat_url must start with http:// or https://")
        if not 0 < self.camera_port < 65536:
            raise ValueError("Invalid camera port")
        if any(n <= 0 or n % 2 for n in (self.camera_width, self.camera_height)):
            raise ValueError("NV12 dimensions must be positive and even")
        if max(self.camera_width, self.camera_height) > 4096:
            raise ValueError("Camera dimensions must not exceed 4096")
        if (
            min(
                self.camera_timeout,
                self.camera_max_age,
                self.read_timeout,
                self.max_sessions,
                self.history_turns,
                self.assistant_history_turns,
                self.idle_context_seconds,
                self.vision_max_tokens,
            )
            <= 0
        ):
            raise ValueError("Timeouts and capacity limits must be positive")
        if self.adapter_cache_seconds < 0:
            raise ValueError("Adapter cache duration must be nonnegative")
        if self.adapter and (
            self.adapter in (".", "..") or any(c in self.adapter for c in "/\\\0")
        ):
            raise ValueError("Adapter must be a deployed directory name, not a path")

    @classmethod
    def from_env(cls):
        return cls(
            neat_url=os.getenv("NEAT_URL", "http://127.0.0.1:9998"),
            model=os.getenv("NEATRIDE_MODEL", "neatride"),
            asr_model=os.getenv("NEATRIDE_ASR_MODEL", "whisper"),
            asr_enabled=os.getenv("NEATRIDE_ASR_ENABLED", "false").lower() == "true",
            piper_model=os.getenv("NEATRIDE_PIPER_MODEL", ""),
            adapter=os.getenv("NEATRIDE_ADAPTER", ""),
            camera_host=os.getenv("CAMERA_HOST", "127.0.0.1"),
            camera_port=int(os.getenv("CAMERA_PORT", "6000")),
            idle_context_seconds=float(os.getenv("NEATRIDE_IDLE_CONTEXT_SECONDS", "600")),
            vision_max_tokens=int(os.getenv("NEATRIDE_VISION_MAX_TOKENS", "128")),
            assistant_json_prefill=os.getenv("NEATRIDE_ASSISTANT_JSON_PREFILL", "false").lower()
            == "true",
            compact_assistant_context=os.getenv(
                "NEATRIDE_COMPACT_ASSISTANT_CONTEXT", "false"
            ).lower()
            == "true",
            assistant_history_turns=int(os.getenv("NEATRIDE_ASSISTANT_HISTORY_TURNS", "4")),
            adapter_cache_seconds=float(os.getenv("NEATRIDE_ADAPTER_CACHE_SECONDS", "30")),
            camera_width=int(os.getenv("CAMERA_WIDTH", "640")),
            camera_height=int(os.getenv("CAMERA_HEIGHT", "480")),
        )
