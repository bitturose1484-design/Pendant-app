import io
import unittest

from device_simulator import PendantSimulator
from device_simulator.__main__ import serve
from shared_protocol import MAX_BYTES, ProtocolError, decode, encode


def command(seq: int, kind: str = "status.get", **values) -> dict:
    return {
        "v": "1.0", "deviceId": "sim-01", "id": f"c{seq}", "seq": seq, "ts": 123,
        "type": kind, "ack": "request", "error": None, "payload": values,
    }


class SimulatorTests(unittest.TestCase):
    def setUp(self):
        self.now = 1000
        self.device = PendantSimulator(
            monotonic_ms=lambda: self.now, epoch_ms=lambda: self.now + 1_700_000_000_000,
        )

    def test_status_and_controls(self):
        first = decode(self.device.exchange(encode(command(1))))
        self.assertTrue(first["payload"]["simulated"])
        self.assertTrue(first["payload"]["muted"])
        self.now += 57
        self.device.handle(command(2, "controls.set", volume=71, led=False))
        new = self.device.handle(command(3))["payload"]
        self.assertEqual(new["volume"], 71)
        self.assertFalse(new["led"])
        self.assertEqual(new["uptimeMs"], 57)
        self.assertEqual(self.device.handle(command(4, "ping"))["type"], "pong")

    def test_dropped_ack_does_not_restart_motor(self):
        pulse = command(1, "vibrate", durationMs=100)
        original = self.device.handle(pulse)
        self.assertTrue(self.device.vibrating)
        self.now += 90
        self.assertEqual(self.device.handle(pulse), original)
        self.now += 10
        self.assertFalse(self.device.vibrating)
        self.assertEqual(self.device.handle(pulse), original)
        self.assertFalse(self.device.vibrating)

    def test_replay_and_conflicting_id(self):
        self.device.handle(command(2))
        conflict = self.device.handle(command(2, "controls.set", led=False))
        self.assertEqual(conflict["error"], "ID_CONFLICT")
        stale = self.device.handle(command(1, "controls.set", led=False))
        self.assertEqual(stale["error"], "STALE_SEQUENCE")
        self.assertTrue(self.device.status()["led"])
        for seq in range(3, 3 + self.device.CACHE_LIMIT):
            self.device.handle(command(seq))
        self.assertEqual(self.device.handle(command(2))["error"], "STALE_SEQUENCE")

    def test_caller_mutation_does_not_poison_cache(self):
        response = self.device.handle(command(1))
        response["payload"]["hardware"].clear()
        self.assertIn("mic", self.device.handle(command(1))["payload"]["hardware"])

    def test_failed_command_never_partially_applies(self):
        device = PendantSimulator(hardware=["led"])
        self.assertIsNone(device.status()["volume"])
        result = device.handle(command(1, "controls.set", led=False, volume=90))
        self.assertEqual(result["error"], "UNSUPPORTED")
        self.assertTrue(device.status()["led"])
        self.assertEqual(device.handle(command(2, "vibrate", durationMs=100))["error"], "UNSUPPORTED")
        self.assertFalse(device.vibrating)

    def test_invalid_or_remote_input_never_changes_controls(self):
        with self.assertRaisesRegex(ProtocolError, "REMOTE_UNMUTE"):
            self.device.handle(command(1, "controls.set", led=False, muted=False), remote=True)
        self.assertTrue(self.device.status()["led"])
        with self.assertRaisesRegex(ProtocolError, "BAD_PAYLOAD"):
            self.device.handle(command(1, "controls.set", led=False, volume=101))
        self.assertTrue(self.device.status()["led"])
        response = self.device.handle(command(1, "controls.set", volume=77), remote=True)
        self.assertEqual(response["ack"], "ok")

    def test_wrong_peer_is_ignored(self):
        with self.assertRaisesRegex(ProtocolError, "WRONG_DEVICE"):
            self.device.handle(dict(command(1), deviceId="someone-else"))
        response = self.device.handle(command(1))
        with self.assertRaisesRegex(ProtocolError, "BAD_ACK"):
            self.device.handle(response)

    def test_disconnect_stops_motor_mutes_and_retains_replay_window(self):
        self.device.handle(command(1, "controls.set", muted=False, volume=26))
        pulse = command(2, "vibrate", durationMs=100)
        self.device.handle(pulse)
        self.device.disconnect()
        self.assertFalse(self.device.vibrating)
        self.assertTrue(self.device.status()["muted"])
        with self.assertRaisesRegex(ProtocolError, "DISCONNECTED"):
            self.device.handle(command(3))
        self.device.reconnect()
        self.device.handle(pulse)
        self.assertFalse(self.device.vibrating)
        self.assertEqual(self.device.handle(command(3))["payload"]["volume"], 26)
        self.device.disconnect()
        self.device.reconnect(new_session=True)
        self.assertEqual(self.device.handle(command(1))["ack"], "ok")

    def test_cli_resumes_after_oversized_frame(self):
        source = io.BytesIO(
            b"x" * (MAX_BYTES * 4) + b"\n" + encode(command(1, "ping")).encode() + b"\r\n"
        )
        output, errors = io.StringIO(), io.StringIO()
        self.assertEqual(serve(self.device, source, output, errors), 1)
        self.assertEqual(errors.getvalue().strip(), "TOO_LARGE")
        self.assertEqual(decode(output.getvalue())["type"], "pong")


if __name__ == "__main__":
    unittest.main()
