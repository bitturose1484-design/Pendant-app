"""Run with python -m device_simulator [--demo] from the repository root."""

import argparse
import sys
from typing import BinaryIO, TextIO

from shared_protocol import MAX_BYTES, VERSION, ProtocolError, encode

from .pendant import PendantSimulator


def serve(simulator: PendantSimulator, source: BinaryIO, output: TextIO, errors: TextIO) -> int:
    """Newline-delimited UTF-8 frames. Drain overlong lines without unbounded reads."""
    failures = 0
    limit = MAX_BYTES + 2  # allow CRLF
    while line := source.readline(limit):
        try:
            if len(line) == limit and not line.endswith(b"\n"):
                while line and not line.endswith(b"\n"):
                    line = source.readline(limit)
                raise ProtocolError("TOO_LARGE")
            raw = line.removesuffix(b"\n").removesuffix(b"\r")
            response = simulator.exchange(raw)
            print(response, file=output, flush=True)
        except ProtocolError as exc:
            print(exc.code, file=errors, flush=True)
            failures += 1
    return int(failures > 0)


def demo() -> None:
    now = 1_700_000_000_000
    device = PendantSimulator(epoch_ms=lambda: now, monotonic_ms=lambda: now)
    for seq, (kind, payload) in enumerate((
        ("status.get", {}),
        ("controls.set", {"volume": 28, "led": False}),
        ("vibrate", {"durationMs": 100}),
        ("ping", {}),
    ), 1):
        request = encode({
            "v": VERSION, "deviceId": device.device_id, "id": f"c{seq}", "seq": seq,
            "ts": now, "type": kind, "ack": "request", "error": None, "payload": payload,
        })
        now += 20
        print(device.exchange(request))


def main() -> int:
    parser = argparse.ArgumentParser(description="Local SSDKM-BRIDGE simulated pendant")
    parser.add_argument("--demo", action="store_true", help="Print four deterministic responses")
    args = parser.parse_args()
    if args.demo:
        demo()
        return 0
    return serve(PendantSimulator(), sys.stdin.buffer, sys.stdout, sys.stderr)


if __name__ == "__main__":
    raise SystemExit(main())
