"""Exercise real HTTP and WebSocket framing without a phone or pendant."""

import json
import socket
import time
from threading import Thread

import httpx
import uvicorn
from websockets.sync.client import connect

from backend.admin import provision
from backend.main import create_app
from backend.sim_gateway import run
from backend.store import Store


def test_loopback(tmp_path, monkeypatch):
    monkeypatch.setenv("PENDANT_ALLOW_LOCAL_HTTP", "1")
    store = Store(f"sqlite:///{tmp_path / 'live.db'}")
    secret = tmp_path / "owner.secret"
    provision(store, secret)
    config = uvicorn.Config(
        create_app(store),
        ws="websockets-sansio",
        ws_max_size=4096,
        ws_per_message_deflate=False,
        log_config=None,
        proxy_headers=False,
    )
    server = uvicorn.Server(config)
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        addr = f"127.0.0.1:{listener.getsockname()[1]}"
        worker = Thread(target=server.run, kwargs={"sockets": [listener]}, daemon=True)
        worker.start()
        try:
            for _ in range(200):
                if server.started:
                    break
                time.sleep(0.05)
            assert server.started
            headers = {"Authorization": "Bearer " + secret.read_text()}
            with httpx.Client(
                base_url="http://" + addr, headers=headers, trust_env=False
            ) as client:
                created = client.post("/v1/devices")
                assert created.status_code == 201
                uid = created.json()["deviceId"]
                registration = tmp_path / "device.secret"
                registration.write_text(created.text)
                gateway = Thread(
                    target=run,
                    args=("ws://" + addr, registration),
                    kwargs={"once": True},
                    daemon=True,
                )
                gateway.start()
                for _ in range(100):
                    if client.get("/v1/devices").json()[0]["online"]:
                        break
                    time.sleep(0.05)
                endpoint = f"ws://{addr}/v1/devices/{uid}/controller"
                with connect(endpoint, additional_headers=headers, proxy=None) as ws:
                    ws.send(
                        json.dumps(
                            {
                                "v": "1.0",
                                "deviceId": uid,
                                "id": "probe",
                                "type": "status.get",
                                "ts": time.time_ns() // 1_000_000,
                                "seq": 1,
                                "payload": {},
                                "error": None,
                                "ack": "request",
                            }
                        )
                    )
                    response = json.loads(ws.recv(timeout=5))
                    assert response["payload"]["simulated"] is True
                    assert response["id"] == "probe" and response["ack"] == "ok"
                gateway.join(timeout=10)
                assert not gateway.is_alive()
        finally:
            server.should_exit = True
            worker.join(timeout=10)
            assert not worker.is_alive()
