"""Ephemeral relay state. Exactly one ASGI worker owns all sessions."""

import asyncio
from collections import deque
from contextlib import suppress
from time import monotonic

from fastapi import WebSocket, WebSocketDisconnect
from starlette.concurrency import run_in_threadpool

from shared_protocol import ProtocolError, decode

from .store import Store


class RateLimit:
    """Process-local one-minute windows with bounded memory."""

    def __init__(self, limit: int):
        self.limit = limit
        self.clients = {}

    def allow(self, key: str) -> bool:
        now = monotonic()
        if key not in self.clients and len(self.clients) >= 4096:
            self.clients = {k: v for k, v in self.clients.items() if v[0] > now}
            if len(self.clients) >= 4096:
                return False
        expires, count = self.clients.get(key, (0, 0))
        if now >= expires:
            count, expires = 0, now + 60
        if count >= self.limit:
            return False
        self.clients[key] = (expires, count + 1)
        return True


class Link:
    """One outstanding request. Only its matching acknowledgement may return."""

    def __init__(self, device_id: str):
        self.device_id = device_id
        self.sockets: dict[str, WebSocket] = {}
        self.sequence = 0
        self.ids = deque(maxlen=256)
        self.pending = None
        self.deadline: asyncio.TimerHandle | None = None

    def check(self, role: str, message: dict) -> bool:
        if message["deviceId"] != self.device_id:
            return False
        kind, seq, mid = message["type"], message["seq"], message["id"]
        if role == "controller":
            if (
                message["ack"] != "request"
                or kind not in {"ping", "status.get", "controls.set", "vibrate"}
                or self.pending is not None
                or seq <= self.sequence
                or mid in self.ids
            ):
                return False
            self.sequence = seq
            self.ids.append(mid)
            self.pending = (mid, seq, "pong" if kind == "ping" else "status")
            return True
        if self.pending is None or self.pending[:2] != (mid, seq):
            return False
        if (message["ack"], kind) not in {("ok", self.pending[2]), ("error", "error")}:
            return False
        self.pending = None
        return True


class Relay:
    def __init__(self, store: Store, timeout: float = 10):
        self.store = store
        self.timeout = timeout
        self.links: dict[str, Link] = {}
        self.frame_rate = RateLimit(120)
        # Serialize registration with deletion to exclude a stale authorization
        # being attached just after that device has been revoked.
        self.membership = asyncio.Lock()

    async def attach(
        self, ws: WebSocket, device_id: str, role: str, key: str
    ) -> Link | None:
        async with self.membership:
            if not await run_in_threadpool(self.store.authorized, device_id, role, key):
                return None
            link = self.links.get(device_id)
            if link is None:
                if role != "gateway":
                    return None
                link = Link(device_id)
            if role in link.sockets:
                return None
            await asyncio.wait_for(ws.accept(), timeout=3)
            if role == "controller" and self.links.get(device_id) is not link:
                return None
            link.sockets[role] = ws
            self.links[device_id] = link
            return link

    async def revoke(self, owner: str, device_id: str) -> bool:
        async with self.membership:
            if not await run_in_threadpool(self.store.revoke, owner, device_id):
                return False
            link = self.links.get(device_id)
            if link:
                await self.close(link, 1008)
            return True

    async def close(self, link: Link, code: int):
        if self.links.get(link.device_id) is not link:
            return
        del self.links[link.device_id]
        if link.deadline:
            link.deadline.cancel()
        for ws in link.sockets.values():
            with suppress(RuntimeError, WebSocketDisconnect, OSError, TimeoutError):
                await asyncio.wait_for(ws.close(code=code), timeout=2)

    async def serve(self, link: Link, role: str):
        ws = link.sockets[role]
        peer = "gateway" if role == "controller" else "controller"
        code = 1008
        try:
            while True:
                frame = await ws.receive()
                if frame["type"] == "websocket.disconnect":
                    code = 1001
                    break
                if self.links.get(link.device_id) is not link:
                    return
                if not self.frame_rate.allow(f"{link.device_id}:{role}"):
                    break
                raw = frame.get("text")
                if raw is None or peer not in link.sockets:
                    break
                if not link.check(role, decode(raw, remote=True)):
                    break
                if role == "controller":
                    link.deadline = asyncio.get_running_loop().call_later(
                        self.timeout,
                        lambda: asyncio.create_task(self.close(link, 1013)),
                    )
                elif link.deadline:
                    link.deadline.cancel()
                    link.deadline = None
                await asyncio.wait_for(link.sockets[peer].send_text(raw), timeout=3)
        except ProtocolError:
            code = 1008
        except (WebSocketDisconnect, OSError, TimeoutError):
            code = 1013
        finally:
            await self.close(link, code)
