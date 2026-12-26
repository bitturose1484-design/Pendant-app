"""Opaque credentials. Never persist bearer tokens, commands or telemetry."""

import os
import secrets
from hashlib import sha256

from sqlalchemy import (
    Column,
    ForeignKey,
    MetaData,
    String,
    Table,
    create_engine,
    select,
)

tables = MetaData()
owners = Table("owners", tables, Column("digest", String(64), primary_key=True))
devices = Table(
    "devices",
    tables,
    Column("id", String(64), primary_key=True),
    Column("owner", ForeignKey(owners.c.digest), index=True, nullable=False),
    Column("digest", String(64), unique=True, nullable=False),
)


def digest(token: str) -> str:
    return sha256(token.encode("ascii")).hexdigest()


class Store:
    def __init__(self, url: str | None = None):
        self.engine = create_engine(
            url or os.getenv("PENDANT_DATABASE_URL", "sqlite:///pendant.db"),
            pool_pre_ping=True,
            hide_parameters=True,
        )

    def initialize(self):
        tables.create_all(self.engine)

    def create_owner(self, token: str):
        with self.engine.begin() as db:
            db.execute(owners.insert().values(digest=digest(token)))

    def is_owner(self, key: str) -> bool:
        with self.engine.connect() as db:
            return (
                db.scalar(select(owners.c.digest).where(owners.c.digest == key))
                is not None
            )

    def enroll(self, owner: str) -> dict[str, str]:
        device_id = secrets.token_urlsafe(16)
        token = secrets.token_urlsafe(32)
        with self.engine.begin() as db:
            db.execute(
                devices.insert().values(id=device_id, owner=owner, digest=digest(token))
            )
        return {"deviceId": device_id, "deviceToken": token}

    def ids(self, owner: str) -> list[str]:
        with self.engine.connect() as db:
            return list(
                db.scalars(select(devices.c.id).where(devices.c.owner == owner))
            )

    def authorized(self, device_id: str, role: str, key: str) -> bool:
        column = devices.c.owner if role == "controller" else devices.c.digest
        with self.engine.connect() as db:
            return (
                db.scalar(
                    select(devices.c.id).where(
                        devices.c.id == device_id,
                        column == key,
                    )
                )
                is not None
            )

    def revoke(self, owner: str, device_id: str) -> bool:
        with self.engine.begin() as db:
            result = db.execute(
                devices.delete().where(
                    devices.c.owner == owner,
                    devices.c.id == device_id,
                )
            )
            return result.rowcount == 1
