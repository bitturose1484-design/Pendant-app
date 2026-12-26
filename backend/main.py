"""ASGI entry point for the single-worker optional Pendant relay."""

import os
import re
from contextlib import asynccontextmanager
from typing import Annotated

from fastapi import Depends, FastAPI, HTTPException, Request, Response, WebSocket
from starlette.concurrency import run_in_threadpool
from starlette.requests import HTTPConnection

from .relay import RateLimit, Relay
from .store import Store, digest


def credential(connection: HTTPConnection) -> str | None:
    headers = connection.headers.getlist("authorization")
    if len(headers) != 1:
        return None
    match = re.fullmatch(r"(?i:Bearer) ([A-Za-z0-9_-]{43})", headers[0])
    return digest(match[1]) if match else None


def create_app(store: Store | None = None, *, limit=60, timeout=10) -> FastAPI:
    store = store or Store()
    relay = Relay(store, timeout)
    requests = RateLimit(limit)
    local = os.getenv("PENDANT_ALLOW_LOCAL_HTTP") == "1"

    @asynccontextmanager
    async def lifespan(_app):
        await run_in_threadpool(store.initialize)
        try:
            yield
        finally:
            for link in list(relay.links.values()):
                await relay.close(link, 1001)
            await run_in_threadpool(store.engine.dispose)

    app = FastAPI(
        title="Pendant relay",
        lifespan=lifespan,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
        redirect_slashes=False,
    )

    def reject(conn: HTTPConnection) -> int | None:
        host = conn.client.host if conn.client else ""
        if conn.scope["scheme"] not in {"https", "wss"} and not (
            local and host in {"127.0.0.1", "::1"}
        ):
            return 403
        if conn.scope["query_string"] or "origin" in conn.headers:
            return 403
        if not requests.allow(host):
            return 429
        return None

    @app.middleware("http")
    async def guard(req: Request, call_next):
        status = reject(req)
        if status:
            return Response(status_code=status)
        response = await call_next(req)
        response.headers["Cache-Control"] = "no-store"
        return response

    def require_owner(request: Request) -> str:
        key = credential(request)
        if not key or not store.is_owner(key):
            raise HTTPException(
                401, "Invalid credentials", headers={"WWW-Authenticate": "Bearer"}
            )
        return key

    Owner = Annotated[str, Depends(require_owner)]

    @app.get("/health")
    async def health():
        return {"status": "ok"}

    @app.post("/v1/devices", status_code=201)
    def enroll(owner: Owner):
        return store.enroll(owner)

    @app.get("/v1/devices")
    async def devices(owner: Owner):
        ids = await run_in_threadpool(store.ids, owner)
        return [{"deviceId": uid, "online": uid in relay.links} for uid in ids]

    @app.delete("/v1/devices/{device_id}", status_code=204)
    async def revoke(device_id: str, owner: Owner):
        if not await relay.revoke(owner, device_id):
            raise HTTPException(404, "Unknown device")
        return Response(status_code=204)

    @app.websocket("/v1/devices/{device_id}/{role}")
    async def session(ws: WebSocket, device_id: str, role: str):
        if reject(ws) or role not in {"controller", "gateway"}:
            await ws.close(code=1008)
            return
        key = credential(ws)
        link = await relay.attach(ws, device_id, role, key) if key else None
        if link is None:
            await ws.close(code=1008)
            return
        await relay.serve(link, role)

    return app
