"""One persistent NV12 reader. Keep only the latest complete frame in memory."""

from dataclasses import dataclass
import socket
import threading
import time
import uuid
from .errors import ServiceError


@dataclass(frozen=True)
class Frame:
    id: str
    received_at: float
    monotonic: float
    jpeg: bytes

    def metadata(self):
        return {
            "frame_id": self.id,
            "received_at": self.received_at,
            "age_ms": round((time.monotonic() - self.monotonic) * 1000),
            "timestamp_kind": "receiver_time",
        }


def encode_nv12(raw, width, height):
    import cv2
    import numpy as np

    nv12 = np.frombuffer(raw, dtype=np.uint8).reshape(height * 3 // 2, width)
    bgr = cv2.cvtColor(nv12, cv2.COLOR_YUV2BGR_NV12)
    ok, data = cv2.imencode(".jpg", bgr, [cv2.IMWRITE_JPEG_QUALITY, 80])
    if not ok:
        raise RuntimeError("JPEG encoding failed")
    return data.tobytes()


class Camera:
    def __init__(self, config, encoder=encode_nv12):
        self.config, self.encoder = config, encoder
        self._condition = threading.Condition()
        self._lifecycle = threading.Lock()
        self._stop = threading.Event()
        self._thread = self._socket = self._frame = None
        self._connected = False
        self._error = None

    def start(self):
        with self._lifecycle:
            if self._thread and self._thread.is_alive():
                return
            self._stop.clear()
            self._thread = threading.Thread(target=self._read, daemon=True, name="neatride-camera")
            self._thread.start()

    def close(self):
        with self._lifecycle:
            self._stop.set()
            with self._condition:
                sock = self._socket
                self._condition.notify_all()
            if sock:
                try:
                    sock.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass
            if self._thread:
                self._thread.join(self.config.camera_timeout + 1)
            with self._condition:
                self._frame = None
                self._connected = False

    def status(self):
        with self._condition:
            return {
                "running": bool(self._thread and self._thread.is_alive()),
                "connected": self._connected,
                "error": self._error,
                "source": f"{self.config.camera_host}:{self.config.camera_port}",
                "width": self.config.camera_width,
                "height": self.config.camera_height,
                "frame": self._frame.metadata() if self._frame else None,
            }

    def snapshot(self):
        self.start()
        deadline = time.monotonic() + self.config.camera_timeout
        with self._condition:
            while True:
                if (
                    self._connected
                    and self._frame
                    and time.monotonic() - self._frame.monotonic <= self.config.camera_max_age
                ):
                    return self._frame
                remaining = deadline - time.monotonic()
                if remaining <= 0 or self._stop.is_set():
                    raise ServiceError(self._error or "No fresh camera frame available", 503)
                self._condition.wait(remaining)

    def _read(self):
        cfg = self.config
        size = cfg.camera_width * cfg.camera_height * 3 // 2
        while not self._stop.is_set():
            try:
                with socket.create_connection(
                    (cfg.camera_host, cfg.camera_port), cfg.camera_timeout
                ) as sock:
                    with self._condition:
                        self._socket, self._connected, self._error = sock, True, None
                    next_encode = 0.0
                    raw = bytearray(size)
                    view = memoryview(raw)
                    while not self._stop.is_set():
                        offset = 0
                        while offset < size:
                            count = sock.recv_into(view[offset:], size - offset)
                            if not count:
                                raise ConnectionError("Camera disconnected mid-stream")
                            offset += count
                        received_at, monotonic = time.time(), time.monotonic()
                        if monotonic < next_encode:
                            continue
                        next_encode = monotonic + 1 / 15
                        jpeg = self.encoder(bytes(raw), cfg.camera_width, cfg.camera_height)
                        with self._condition:
                            self._frame = Frame(uuid.uuid4().hex, received_at, monotonic, jpeg)
                            self._condition.notify_all()
            except Exception as exc:
                with self._condition:
                    self._error = str(exc)
            finally:
                with self._condition:
                    self._socket, self._connected, self._frame = None, False, None
                    self._condition.notify_all()
            self._stop.wait(0.25)
