import secrets
from contextlib import contextmanager

import pytest
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

from backend.admin import provision
from backend.main import create_app
from backend.store import Store
from device_simulator import PendantSimulator


def auth(token):
    return {"Authorization": f"Bearer {token}"}


@pytest.fixture
def store(tmp_path):
    database = Store(f"sqlite:///{tmp_path / 'relay.db'}")
    database.initialize()
    yield database
    database.engine.dispose()


@pytest.fixture
def client(store, monkeypatch):
    monkeypatch.delenv("PENDANT_ALLOW_LOCAL_HTTP", raising=False)
    with TestClient(create_app(store, timeout=2), base_url="https://testserver") as api:
        yield api


@pytest.fixture
def owner(store):
    secret = secrets.token_urlsafe(32)
    store.create_owner(secret)
    return auth(secret)


@pytest.fixture
def enrollment(client, owner):
    response = client.post("/v1/devices", headers=owner)
    assert (
        response.status_code == 201 and response.headers["cache-control"] == "no-store"
    )
    device = response.json()
    return device["deviceId"], auth(device["deviceToken"])


def socket(client, uid, headers, role="gateway", scheme="wss"):
    return client.websocket_connect(
        f"{scheme}://testserver/v1/devices/{uid}/{role}", headers=headers
    )


@contextmanager
def connected(client, uid, gateway, owner):
    with (
        socket(client, uid, gateway) as wearable,
        socket(client, uid, owner, "controller") as remote,
    ):
        yield wearable, remote


def message(uid, **overrides):
    return {
        "v": "1.0",
        "deviceId": uid,
        "id": "c1",
        "type": "status.get",
        "ts": 1700000000000,
        "seq": 1,
        "payload": {},
        "error": None,
        "ack": "request",
        **overrides,
    }


def closed(ws, code=1008):
    with pytest.raises(WebSocketDisconnect) as exc:
        ws.receive_text()
    assert exc.value.code == code


def test_provision_once_and_no_plaintext_in_database(tmp_path, store, client):
    file = tmp_path / "owner.secret"
    provision(store, file)
    with pytest.raises(FileExistsError):
        provision(store, file)
    token = file.read_text()
    result = client.post("/v1/devices", headers=auth(token)).json()
    data = (tmp_path / "relay.db").read_bytes()
    assert token.encode() not in data
    assert result["deviceToken"].encode() not in data


def test_transport_authorization_and_limits(client, store):
    assert client.get("/health").json() == {"status": "ok"}
    assert client.get("http://testserver/health").status_code == 403
    assert client.get("/v1/devices").status_code == 401
    assert client.get("/v1/devices?token=x").status_code == 403
    assert (
        client.get("/health", headers={"Origin": "https://elsewhere"}).status_code
        == 403
    )
    with TestClient(create_app(store, limit=1), base_url="https://testserver") as low:
        assert low.get("/health").status_code == 200
        assert low.get("/health").status_code == 429


def test_wrong_role_owner_and_origin(client, store, owner, enrollment):
    uid, gateway = enrollment
    secret = secrets.token_urlsafe(32)
    store.create_owner(secret)
    other = auth(secret)
    assert client.get("/v1/devices", headers=other).json() == []
    assert client.get("/v1/devices", headers=gateway).status_code == 401
    assert client.delete(f"/v1/devices/{uid}", headers=other).status_code == 404
    for headers, scheme in [
        (owner, "wss"),
        (gateway, "ws"),
        ({**gateway, "Origin": "https://elsewhere"}, "wss"),
    ]:
        with (
            pytest.raises(WebSocketDisconnect),
            socket(client, uid, headers, scheme=scheme),
        ):
            pytest.fail("unauthorized gateway")
    with socket(client, uid, gateway):
        for unauthorized in [gateway, other]:
            with (
                pytest.raises(WebSocketDisconnect),
                socket(client, uid, unauthorized, "controller"),
            ):
                pytest.fail("unauthorized controller")


def test_live_command_reply_then_reconnect(client, owner, enrollment):
    uid, gateway = enrollment
    for _ in range(2):
        with connected(client, uid, gateway, owner) as (device, remote):
            assert client.get("/v1/devices", headers=owner).json() == [
                {"deviceId": uid, "online": True}
            ]
            sim = PendantSimulator(device_id=uid)
            remote.send_json(message(uid, type="controls.set", payload={"volume": 38}))
            device.send_text(sim.exchange(device.receive_text(), remote=True))
            payload = remote.receive_json()["payload"]
            assert payload["simulated"] and payload["volume"] == 38
            remote.send_json(message(uid, id="next", seq=2, type="ping"))
            device.send_text(sim.exchange(device.receive_text(), remote=True))
            assert remote.receive_json()["type"] == "pong"
            remote.send_json(message(uid, id="next", seq=3))
            closed(device)
            closed(remote)


def test_revoke_active_links_and_block_reconnection(client, owner, enrollment):
    uid, gateway = enrollment
    with connected(client, uid, gateway, owner) as (device, remote):
        assert client.delete(f"/v1/devices/{uid}", headers=owner).status_code == 204
        closed(device)
        closed(remote)
    assert client.get("/v1/devices", headers=owner).json() == []
    with pytest.raises(WebSocketDisconnect), socket(client, uid, gateway):
        pytest.fail("revoked credential accepted")


@pytest.mark.parametrize(
    "changed",
    [
        {"deviceId": "wrong"},
        {"type": "controls.set", "payload": {"muted": False}},
        {"type": "microphone.start"},
        {"type": "status.get", "payload": {"data": "x" * 4096}},
        {"type": "pong", "ack": "ok"},
        {"seq": False},
    ],
)
def test_bad_or_unsafe_request(client, owner, enrollment, changed):
    uid, gateway = enrollment
    with connected(client, uid, gateway, owner) as (device, remote):
        remote.send_json(message(uid, **changed))
        closed(device)
        closed(remote)


def test_device_cannot_initiate_or_spoof_reply(client, owner, enrollment):
    uid, gateway = enrollment
    with connected(client, uid, gateway, owner) as (device, remote):
        remote.send_json(message(uid))
        device.receive_text()
        device.send_json(message(uid, type="pong", ack="ok"))
        closed(device)
        closed(remote)


def test_missing_ack_times_out(client, owner, enrollment):
    uid, gateway = enrollment
    with connected(client, uid, gateway, owner) as (device, remote):
        remote.send_json(message(uid))
        device.receive_text()
        closed(device, 1013)
        closed(remote, 1013)
