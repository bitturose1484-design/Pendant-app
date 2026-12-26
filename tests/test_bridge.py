import json
import unittest
from pathlib import Path

from shared_protocol import MAX_BYTES, ProtocolError, decode, encode, reply, validate


PROTOCOL = Path(__file__).resolve().parents[1] / "shared_protocol"
VECTORS = json.loads((PROTOCOL / "vectors.json").read_text(encoding="utf-8"))
REQUEST = VECTORS["valid"][0]


class BridgeTests(unittest.TestCase):
    def test_cross_language_vectors(self):
        for message in VECTORS["valid"]:
            with self.subTest(message=message):
                raw = encode(message)
                self.assertEqual(decode(raw), message)
                self.assertEqual(decode(raw.encode()), message)
        for message in VECTORS["invalid"]:
            with self.subTest(message=message), self.assertRaises(ProtocolError):
                decode(json.dumps(message))

    def test_strict_json(self):
        raw = encode(REQUEST)
        invalid = (
            b"\xff", b"\xef\xbb\xbf" + raw.encode(), "null", "42", "[1]", "{",
            "[" * 2000 + "]" * 2000, raw + raw, "\ud800", '{"a":NaN}',
            raw.replace('"seq":1', '"seq":1.0'), raw.replace('"seq":1', '"seq":1e0'),
            raw.replace('"seq":1', '"seq":true'), raw.replace('"seq":1', '"seq":2,"seq":1'),
            raw.replace('{}', '{"led":true,"led":false}').replace("status.get", "controls.set"),
        )
        for index, value in enumerate(invalid):
            with self.subTest(index=index), self.assertRaises(ProtocolError):
                decode(value)

    def test_limit_is_in_bytes(self):
        self.assertEqual(decode(encode(REQUEST).ljust(MAX_BYTES)), REQUEST)
        for raw in (" " * (MAX_BYTES + 1), "€" * (MAX_BYTES // 2), b"." * (MAX_BYTES + 1)):
            with self.assertRaisesRegex(ProtocolError, "TOO_LARGE"):
                decode(raw)

    def test_bad_input_never_echoed(self):
        for raw in ('{"secret": "not-for-the-log"}', '["not-for-the-log"'):
            with self.assertRaises(ProtocolError) as thrown:
                decode(raw)
            self.assertNotIn("not-for-the-log", str(thrown.exception))

    def test_all_fields_required(self):
        for key in REQUEST:
            with self.subTest(key=key), self.assertRaisesRegex(ProtocolError, "BAD_ENVELOPE"):
                validate({k: v for k, v in REQUEST.items() if k != key})

    def test_muting_trust_boundary(self):
        local = dict(REQUEST, type="controls.set", payload={"muted": False, "led": True})
        self.assertEqual(decode(encode(local)), local)
        with self.assertRaisesRegex(ProtocolError, "REMOTE_UNMUTE"):
            decode(encode(local), remote=True)
        local["payload"]["muted"] = True
        self.assertEqual(decode(encode(local), remote=True), local)

    def test_reply_correlation(self):
        for kind in ("ping", "status.get"):
            req = dict(REQUEST, type=kind)
            failure = reply(req, error="UNSUPPORTED", ts=5)
            self.assertEqual(failure["ack"], "error")
            self.assertEqual(failure["type"], "error")
            self.assertEqual(failure["ts"], 5)
            for key in ("v", "deviceId", "id", "seq"):
                self.assertEqual(failure[key], req[key])
            with self.assertRaisesRegex(ProtocolError, "BAD_ACK"):
                reply(failure, ts=6)

    def test_telemetry_types(self):
        base = {"simulated": True, "firmware": "1.0", "hardware": []}
        bad = {
            "hardware": [["mic"], ["led"]],
            "freeHeap": -1,
            "rssi": 127,
            "bufferPct": 101,
            "uptimeMs": -10,
            "battery": False,
            "volume": "7",
            "firmware": "1\n",
            "simulated": 0,
            "led": 1,
            "muted": [],
        }
        for field, value in bad.items():
            with self.subTest(field=field), self.assertRaises(ProtocolError):
                reply(REQUEST, ts=5, payload={**base, field: value})


if __name__ == "__main__":
    unittest.main()
