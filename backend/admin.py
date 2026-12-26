"""Provision an owner offline, with access to the relay database."""

import argparse
import os
import secrets
from pathlib import Path

from .store import Store


def provision(store: Store, path: Path):
    store.initialize()
    token = secrets.token_urlsafe(32)
    fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, mode=0o600)
    with os.fdopen(fd, "w", encoding="ascii") as output:
        output.write(token)
    store.create_owner(token)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New private credential file")
    args = parser.parse_args()
    provision(Store(), args.output)
