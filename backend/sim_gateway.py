"""Connect a clearly simulated pendant to a private relay for development."""

import argparse
import json
import re
import time
from pathlib import Path
from urllib.parse import urlsplit

from websockets.exceptions import ConnectionClosed, InvalidStatus
from websockets.sync.client import connect

from device_simulator import PendantSimulator
from shared_protocol import MAX_BYTES


def run(url: str, path: Path, *, once: bool = False):
    server = urlsplit(url)
    if (
        not (
            server.scheme == "wss"
            or (server.scheme == "ws" and server.hostname in {"127.0.0.1", "::1"})
        )
        or server.username
        or server.path
        or server.query
        or server.fragment
    ):
        raise ValueError("Expected a wss:// origin or ws://127.0.0.1:port")
    device = json.loads(path.read_text(encoding="utf-8-sig"))
    uid = device["deviceId"]
    token = device["deviceToken"]
    if not re.fullmatch("[A-Za-z0-9_-]{1,64}", uid) or not re.fullmatch(
        "[A-Za-z0-9_-]{43}", token
    ):
        raise ValueError("Invalid device registration file")
    sim = PendantSimulator(device_id=uid)
    sim.disconnect()
    delay = 1
    while True:
        try:
            with connect(
                f"{url}/v1/devices/{uid}/gateway",
                additional_headers={"Authorization": "Bearer " + token},
                max_size=MAX_BYTES,
                compression=None,
                proxy=None,
            ) as ws:
                sim.reconnect(new_session=True)
                print("Simulated gateway online", flush=True)
                for frame in ws:
                    ws.send(sim.exchange(frame, remote=True))
                    delay = 1
        except InvalidStatus as error:
            if (
                400 <= error.response.status_code < 500
                and error.response.status_code != 429
            ):
                raise SystemExit(
                    "Registration denied. Check URL, ownership and revocation."
                ) from None
        except (OSError, TimeoutError, ConnectionClosed):
            pass
        finally:
            sim.disconnect()
        if once:
            return
        print(f"Simulated gateway offline. Reconnecting in {delay}s.", flush=True)
        time.sleep(delay)
        delay = min(delay * 2, 30)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("url", help="Relay origin, for example wss://relay.example.org")
    parser.add_argument(
        "registration", type=Path, help="Private POST /v1/devices response file"
    )
    args = parser.parse_args()
    try:
        run(args.url, args.registration)
    except KeyboardInterrupt:
        pass
