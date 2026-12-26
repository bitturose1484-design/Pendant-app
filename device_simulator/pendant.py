"""In-memory pendant with one active, already authorized transport at a time."""

from __future__ import annotations

import time
from collections import OrderedDict
from collections.abc import Callable, Iterable

from shared_protocol import ProtocolError, decode, encode, reply, validate


def _monotonic_ms() -> int:
    return time.monotonic_ns() // 1_000_000


def _epoch_ms() -> int:
    return time.time_ns() // 1_000_000


class PendantSimulator:
    """Simulated controls only. No microphone access, external I/O or network listener."""

    CACHE_LIMIT = 32

    def __init__(
        self,
        device_id: str = "sim-01",
        *,
        hardware: Iterable[str] = ("button", "led", "motor", "speaker", "mic"),
        monotonic_ms: Callable[[], int] = _monotonic_ms,
        epoch_ms: Callable[[], int] = _epoch_ms,
    ):
        self.device_id = device_id
        self.hardware = tuple(hardware)
        self._monotonic_ms = monotonic_ms
        self._epoch_ms = epoch_ms
        self._boot_ms = monotonic_ms()
        self._muted = True
        self._volume = 50
        self._led = True
        self._motor_until_ms = 0
        self._last_seq = 0
        self._recent: OrderedDict[str, tuple[str, str]] = OrderedDict()
        self.connected = True
        # Validate the configured ID and hardware names before accepting any calls.
        validate({
            "v": "1.0", "deviceId": device_id, "id": "init", "type": "status",
            "ts": 0, "seq": 1, "payload": self.status(), "error": None, "ack": "ok",
        })

    @property
    def vibrating(self) -> bool:
        return self._monotonic_ms() < self._motor_until_ms

    def disconnect(self) -> None:
        """Fail closed. Keep the replay window for resumed sessions."""
        self.connected = False
        self._muted = True
        self._motor_until_ms = 0

    def reconnect(self, *, new_session: bool = False) -> None:
        """Reset counters only after the caller establishes a fresh trusted session."""
        if self.connected:
            raise ProtocolError("ALREADY_CONNECTED")
        if new_session:
            self._last_seq = 0
            self._recent.clear()
        self.connected = True

    def status(self) -> dict:
        """All telemetry is synthetic. Optional peripherals report null when absent."""
        return {
            "simulated": True,
            "battery": 84,
            "muted": self._muted if "mic" in self.hardware else None,
            "volume": self._volume if "speaker" in self.hardware else None,
            "led": self._led if "led" in self.hardware else None,
            "firmware": "sim-1.0",
            "freeHeap": 128_000,
            "uptimeMs": self._monotonic_ms() - self._boot_ms,
            "rssi": -55,
            "bufferPct": 0,
            "hardware": list(self.hardware),
        }

    def exchange(self, raw: str | bytes, *, remote: bool = False) -> str:
        """Consume a single complete wire request and return a compact JSON reply."""
        return encode(self.handle(decode(raw, remote=remote), remote=remote))

    def handle(self, request: dict, *, remote: bool = False) -> dict:
        """Process a validated command serially. Unsafe input has no side effects."""
        if not self.connected:
            raise ProtocolError("DISCONNECTED")
        validate(request, remote=remote)
        if request["ack"] != "request":
            raise ProtocolError("BAD_ACK")
        if request["deviceId"] != self.device_id:
            raise ProtocolError("WRONG_DEVICE")

        canonical = encode(request)
        now = self._epoch_ms()
        key = request["id"]
        if key in self._recent:
            previous, response = self._recent[key]
            if canonical == previous:
                # Do not run a motor twice when the acknowledgement was dropped.
                return decode(response)
            return reply(request, ts=now, error="ID_CONFLICT")
        if request["seq"] <= self._last_seq:
            return reply(request, ts=now, error="STALE_SEQUENCE")

        result = self._execute(request, now)
        self._last_seq = request["seq"]
        self._recent[key] = (canonical, encode(result))
        if len(self._recent) > self.CACHE_LIMIT:
            self._recent.popitem(last=False)
        return result

    def _execute(self, request: dict, now: int) -> dict:
        command, values = request["type"], request["payload"]
        if command == "ping":
            return reply(request, ts=now)
        if command == "controls.set":
            required = {"muted": "mic", "led": "led", "volume": "speaker"}
            if any(required[field] not in self.hardware for field in values):
                return reply(request, ts=now, error="UNSUPPORTED")
            self._muted = values.get("muted", self._muted)
            self._led = values.get("led", self._led)
            self._volume = values.get("volume", self._volume)
        elif command == "vibrate":
            if "motor" not in self.hardware:
                return reply(request, ts=now, error="UNSUPPORTED")
            self._motor_until_ms = self._monotonic_ms() + values["durationMs"]
        return reply(request, ts=now, payload=self.status())
