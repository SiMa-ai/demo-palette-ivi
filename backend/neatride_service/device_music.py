"""Local GStreamer music transport for the M6; no audio crosses the tablet link."""

import sys
import threading
from pathlib import Path
from .errors import ServiceError


class DeviceMusic:
    FILES = ("airport_lounge.mp3", "night_life.mp3", "happiness.mp3")

    def __init__(self, root, device):
        sys.path.append("/usr/lib/python3/dist-packages")
        import gi

        gi.require_version("Gst", "1.0")
        from gi.repository import Gst

        Gst.init(None)
        self.Gst = Gst
        self.paths = [Path(root) / name for name in self.FILES]
        if not all(p.is_file() for p in self.paths):
            raise ValueError("Missing devkit music tracks")
        self.lock = threading.RLock()
        self.player = Gst.ElementFactory.make("playbin", "neatride-music")
        sink = Gst.ElementFactory.make("alsasink", "m6-music-output")
        sink.set_property("device", device)
        self.player.set_property("audio-sink", sink)
        self.index = 0
        self.playing = False
        self.volume = 0.35
        self.suppressed = False
        self.error = ""
        self.loaded = False
        self.player.set_property("volume", self.volume)

    def _load(self, index, play):
        self.player.set_state(self.Gst.State.NULL)
        self.index = index
        self.player.set_property("uri", self.paths[index].resolve().as_uri())
        self.player.set_state(self.Gst.State.PLAYING if play else self.Gst.State.PAUSED)
        self.playing = play
        self.loaded = True
        self.error = ""

    def suppress(self, value):
        with self.lock:
            if self.suppressed != value:
                self.suppressed = value
                self.player.set_property("volume", 0.0 if value else self.volume)

    def command(self, data):
        with self.lock:
            action = data.get("action")
            if action == "play":
                if not self.loaded:
                    self._load(self.index, True)
                else:
                    self.player.set_state(self.Gst.State.PLAYING)
                    self.playing = True
            elif action == "pause":
                self.player.set_state(self.Gst.State.PAUSED)
                self.playing = False
            elif action == "select":
                index = data.get("index")
                if type(index) is not int or not 0 <= index < len(self.paths):
                    raise ServiceError("Unknown music track", 400)
                self._load(index, True)
            elif action == "skip":
                delta = data.get("delta")
                if delta not in (-1, 1):
                    raise ServiceError("Invalid skip", 400)
                self._load((self.index + delta) % len(self.paths), self.playing)
            elif action == "seek":
                seconds = data.get("seconds")
                if not isinstance(seconds, (float, int)) or not 0 <= seconds <= 3600:
                    raise ServiceError("Invalid seek", 400)
                self.player.seek_simple(
                    self.Gst.Format.TIME,
                    self.Gst.SeekFlags.FLUSH | self.Gst.SeekFlags.KEY_UNIT,
                    int(seconds * self.Gst.SECOND),
                )
            elif action == "volume":
                value = data.get("volume")
                if not isinstance(value, (float, int)) or not 0 <= value <= 1:
                    raise ServiceError("Invalid volume", 400)
                self.volume = float(value)
                self.player.set_property("volume", 0.0 if self.suppressed else self.volume)
            else:
                raise ServiceError("Unknown music action", 400)
            return self.state()

    def state(self):
        with self.lock:
            bus = self.player.get_bus()
            message = bus.pop_filtered(self.Gst.MessageType.ERROR | self.Gst.MessageType.EOS)
            if message:
                if message.type == self.Gst.MessageType.ERROR:
                    self.error = str(message.parse_error()[0])
                    self.playing = False
                    self.player.set_state(self.Gst.State.NULL)
                    self.loaded = False
                elif self.playing:
                    self._load((self.index + 1) % len(self.paths), True)
            pos_ok, pos = self.player.query_position(self.Gst.Format.TIME)
            dur_ok, dur = self.player.query_duration(self.Gst.Format.TIME)
            return dict(
                index=self.index,
                playing=self.playing,
                position=pos / self.Gst.SECOND if pos_ok else 0,
                duration=dur / self.Gst.SECOND if dur_ok else 0,
                volume=self.volume,
                error=self.error,
            )
