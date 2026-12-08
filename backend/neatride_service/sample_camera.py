"""Test-only still-image source for the existing raw NV12 camera TCP interface."""

import argparse
import logging
from pathlib import Path
import socket
import socketserver
import threading
import time

log = logging.getLogger(__name__)


def image_nv12(path, width, height):
    """Letterbox an image and convert planar I420 to interleaved NV12."""
    import cv2
    import numpy as np

    image = cv2.imread(str(path), cv2.IMREAD_COLOR)
    if image is None:
        raise ValueError(f"Cannot decode test image: {path}")
    h, w = image.shape[:2]
    scale = min(width / w, height / h)
    resized = cv2.resize(
        image,
        (max(1, round(w * scale)), max(1, round(h * scale))),
        interpolation=cv2.INTER_AREA if scale < 1 else cv2.INTER_LINEAR,
    )
    canvas = np.zeros((height, width, 3), dtype=np.uint8)
    rh, rw = resized.shape[:2]
    top, left = (height - rh) // 2, (width - rw) // 2
    canvas[top : top + rh, left : left + rw] = resized
    planar = cv2.cvtColor(canvas, cv2.COLOR_BGR2YUV_I420).reshape(-1)
    pixels = width * height
    output = np.empty(pixels * 3 // 2, dtype=np.uint8)
    output[:pixels] = planar[:pixels]
    output[pixels::2] = planar[pixels : pixels + pixels // 4]
    output[pixels + 1 :: 2] = planar[pixels + pixels // 4 :]
    return output.tobytes()


class ImageSource:
    def __init__(self, path, width, height):
        self.path, self.width, self.height = Path(path), width, height
        self.lock = threading.Lock()
        self.token = self.failed = self.payload = None
        self.get()  # Fail startup rather than serve an invalid image.

    def get(self):
        with self.lock:
            try:
                stat = self.path.stat()
                token = (stat.st_ino, stat.st_mtime_ns, stat.st_size)
                if token != self.token and token != self.failed:
                    payload = image_nv12(self.path, self.width, self.height)
                    self.payload, self.token, self.failed = payload, token, None
                    log.info("Loaded TEST IMAGE: %s", self.path)
            except (OSError, ValueError) as exc:
                if self.payload is None:
                    raise
                # Keep the previous complete image during a file replacement.
                failed = locals().get("token", "missing")
                if failed != self.failed:
                    log.warning("Keeping previous test image: %s", exc)
                self.failed = failed
            return self.payload


class ImageServer(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True

    def __init__(self, address, source, fps):
        self.source, self.interval = source, 1 / fps
        self.stopping = threading.Event()
        super().__init__(address, ImageHandler)

    def server_close(self):
        self.stopping.set()
        super().server_close()


class ImageHandler(socketserver.BaseRequestHandler):
    def handle(self):
        self.request.settimeout(2)
        self.request.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        try:
            while not self.server.stopping.is_set():
                started = time.monotonic()
                self.request.sendall(self.server.source.get())
                self.server.stopping.wait(
                    max(0, self.server.interval - (time.monotonic() - started))
                )
        except OSError:
            pass  # A disconnected/slow viewer must not stop other clients.


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--image",
        required=True,
        type=Path,
        help="Source photo; atomically replace this file to change the scene",
    )
    parser.add_argument(
        "--host", default="127.0.0.1", help="Use 0.0.0.0 for NeatRide tablet access"
    )
    parser.add_argument("--port", type=int, default=6000)
    parser.add_argument("--width", type=int, default=640)
    parser.add_argument("--height", type=int, default=480)
    parser.add_argument("--fps", type=float, default=5)
    args = parser.parse_args()
    if (
        not 0 < args.port < 65536
        or not 0 < args.fps <= 30
        or any(n <= 0 or n > 4096 or n % 2 for n in (args.width, args.height))
    ):
        parser.error("Use an available port, 0 < fps <= 30, and even dimensions from 2 to 4096")
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    source = ImageSource(args.image, args.width, args.height)
    with ImageServer((args.host, args.port), source, args.fps) as server:
        log.warning(
            "TEST IMAGES, not a live camera: %s:%s, %sx%s NV12 at %s fps",
            args.host,
            args.port,
            args.width,
            args.height,
            args.fps,
        )
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
