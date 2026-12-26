"""Bounded, allowlisted SSDKM-BRIDGE messages. Authentication is transport-specific."""

from __future__ import annotations

import json
import re
from typing import Any, NoReturn

VERSION = "1.0"
MAX_BYTES = 4096
MAX_SEQUENCE = 2**31 - 1
_MAX_TIME = 2**53 - 1
_FIELDS = {"v", "deviceId", "id", "type", "ts", "seq", "payload", "error", "ack"}
_ID = re.compile(r"[a-zA-Z0-9_-]{1,64}")
_FIRMWARE = re.compile(r"[a-zA-Z0-9._+-]{1,64}")
_ERROR = re.compile(r"[A-Z][A-Z0-9_]{0,31}")
_TELEMETRY = {
    "battery": (0, 100),
    "volume": (0, 100),
    "bufferPct": (0, 100),
    "rssi": (-127, 0),
    "freeHeap": (0, 2**32 - 1),
    "uptimeMs": (0, _MAX_TIME),
}


class ProtocolError(ValueError):
    """Safe machine-readable failure. Never include raw messages or payloads."""

    def __init__(self, code: str):
        super().__init__(code)
        self.code = code


def _require(condition: bool, code: str = "BAD_PAYLOAD") -> None:
    if not condition:
        raise ProtocolError(code)


def _integer(value: Any, low: int, high: int) -> bool:
    # JSON true and false must never count as 1 and 0.
    return type(value) is int and low <= value <= high


def _matches(value: Any, pattern: re.Pattern[str]) -> bool:
    return isinstance(value, str) and pattern.fullmatch(value) is not None


def _status(payload: dict) -> None:
    required = {"simulated", "firmware", "hardware"}
    _require(required <= payload.keys() <= required | {"muted", "led"} | _TELEMETRY.keys())
    _require(type(payload["simulated"]) is bool)
    _require(_matches(payload["firmware"], _FIRMWARE))
    hardware = payload["hardware"]
    _require(isinstance(hardware, list) and len(hardware) <= 16)
    _require(all(_matches(item, _ID) for item in hardware))
    _require(len(set(hardware)) == len(hardware))
    for field in ("muted", "led"):
        _require(payload.get(field) is None or type(payload[field]) is bool)
    for field, bounds in _TELEMETRY.items():
        _require(payload.get(field) is None or _integer(payload[field], *bounds))


def _request(kind: str, payload: dict, remote: bool) -> None:
    if kind in ("ping", "status.get"):
        _require(not payload)
    elif kind == "controls.set":
        _require(bool(payload) and payload.keys() <= {"muted", "led", "volume"})
        for field in ("muted", "led"):
            _require(field not in payload or type(payload[field]) is bool)
        _require("volume" not in payload or _integer(payload["volume"], 0, 100))
        _require(not remote or payload.get("muted") is not False, "REMOTE_UNMUTE")
    elif kind == "vibrate":
        _require(payload.keys() == {"durationMs"} and _integer(payload["durationMs"], 10, 1000))
    else:
        raise ProtocolError("BAD_TYPE")


def validate(message: dict, *, remote: bool = False) -> dict:
    """Validate a decoded message. Use decode() for untrusted wire input."""
    _require(isinstance(message, dict) and message.keys() == _FIELDS, "BAD_ENVELOPE")
    _require(message["v"] == VERSION, "BAD_VERSION")
    _require(_matches(message["id"], _ID) and _matches(message["deviceId"], _ID), "BAD_ID")
    _require(_integer(message["ts"], 0, _MAX_TIME), "BAD_TIME")
    _require(_integer(message["seq"], 1, MAX_SEQUENCE), "BAD_SEQUENCE")
    kind, ack, payload, error = (message[k] for k in ("type", "ack", "payload", "error"))
    _require(isinstance(kind, str), "BAD_TYPE")
    _require(isinstance(payload, dict))
    if ack == "error":
        _require(kind == "error" and _matches(error, _ERROR) and not payload, "BAD_ERROR")
    elif ack in ("request", "ok"):
        _require(error is None, "BAD_ERROR")
        if ack == "request":
            _request(kind, payload, remote)
        elif kind == "status":
            _status(payload)
        else:
            _require(kind == "pong" and not payload, "BAD_RESPONSE")
    else:
        raise ProtocolError("BAD_ACK")
    return message


def _object(pairs: list[tuple[str, Any]]) -> dict:
    result = dict(pairs)
    _require(len(result) == len(pairs), "DUPLICATE_KEY")
    return result


def _reject_constant(_: str) -> NoReturn:
    raise ProtocolError("BAD_JSON")


def decode(raw: str | bytes, *, remote: bool = False) -> dict:
    """Strict UTF-8, duplicate-safe decoder with a byte limit before JSON parsing."""
    _require(isinstance(raw, (bytes, str)), "BAD_JSON")
    _require(len(raw) <= MAX_BYTES, "TOO_LARGE")
    try:
        if isinstance(raw, bytes):
            raw = raw.decode("utf-8")
        _require(len(raw.encode("utf-8")) <= MAX_BYTES, "TOO_LARGE")
        message = json.loads(
            raw, object_pairs_hook=_object, parse_constant=_reject_constant, parse_float=_reject_constant
        )
    except ProtocolError:
        raise
    except (ValueError, RecursionError):
        raise ProtocolError("BAD_JSON") from None
    return validate(message, remote=remote)


def encode(message: dict, *, remote: bool = False) -> str:
    """Return compact JSON. Transport framing is separate."""
    raw = json.dumps(validate(message, remote=remote), separators=(",", ":"), sort_keys=True)
    _require(len(raw.encode("utf-8")) <= MAX_BYTES, "TOO_LARGE")
    return raw


def reply(
    request: dict, *, ts: int, payload: dict | None = None, error: str | None = None
) -> dict:
    """Build a response with the same device, sequence and correlation ID."""
    validate(request)
    _require(request["ack"] == "request", "BAD_ACK")
    kind = "pong" if request["type"] == "ping" else "status"
    return validate({
        **request,
        "ack": "error" if error is not None else "ok",
        "type": "error" if error is not None else kind,
        "ts": ts,
        "payload": {} if payload is None else payload,
        "error": error,
    })
