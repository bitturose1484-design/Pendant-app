"""SSDKM-BRIDGE v1 JSON codec. No network, hardware or framework dependencies."""

from .bridge import (
    MAX_BYTES,
    MAX_SEQUENCE,
    VERSION,
    ProtocolError,
    decode,
    encode,
    reply,
    validate,
)

__all__ = [
    "MAX_BYTES",
    "MAX_SEQUENCE",
    "VERSION",
    "ProtocolError",
    "decode",
    "encode",
    "reply",
    "validate",
]
