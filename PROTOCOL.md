# SSDKM-BRIDGE 1.0

This profile covers device telemetry, link checks and a small set of hardware controls. A transport must authorize the caller **before** dispatch. Device IDs, sequence numbers and timestamps alone prove no identity. Version 1.0 defines JSON only. CBOR, audio frames, provisioning, firmware transfer and microphone activation are outside this profile.

## Frame format

Each message is one UTF-8 object, at most 4,096 bytes before transport framing. Send compact JSON with unique keys and integers in decimal notation without fractions or exponents. Do not send a byte-order mark, comments, unknown fields, escaped identifiers or duplicate keys. Send one object per text WebSocket message. On USB and the simulator's stdin, append LF after each object. Receivers also accept CRLF. Stop collecting an incomplete serial line at the size limit, discard the rest through LF and resume on the next line.

```json
{"v":"1.0","deviceId":"sim-01","id":"c1","type":"status.get","ts":1700000000000,"seq":1,"payload":{},"error":null,"ack":"request"}
```

```json
{"v":"1.0","deviceId":"sim-01","id":"c1","type":"status","ts":1700000000020,"seq":1,"payload":{"simulated":true,"firmware":"sim-1.0","hardware":["led"],"led":true},"error":null,"ack":"ok"}
```

All nine fields are required. A reply echoes the version, device ID, message ID and sequence. Its timestamp is the responder's time.

| Field | Value |
| --- | --- |
| `v` | Exact string `1.0`. Reject unsupported versions before dispatch |
| `deviceId` | 1–64 ASCII letters, digits, underscores or hyphens. Routes a request within its session |
| `id` | Same alphabet and length. Use a fresh ID per operation. Preserve the ID for retries |
| `type` | A message type from the table below |
| `ts` | Unix milliseconds, 0 when unsynchronized, maximum 9,007,199,254,740,991 |
| `seq` | Increasing integer from 1 through 2,147,483,647. Never wrap within a session |
| `payload` | An object, including when empty |
| `ack` | `request`, `ok` or `error` |
| `error` | Null except on failure. Use `[A-Z][A-Z0-9_]{0,31}` and no sensitive details |

## Operations

| Request | Allowed payload | Successful reply |
| --- | --- | --- |
| `ping` | `{}` | `pong` with `{}` |
| `status.get` | `{}` | `status` |
| `controls.set` | A nonempty subset of `muted` and `led` booleans and integer `volume` from 0 to 100 | `status` after the change |
| `vibrate` | Only integer `durationMs` from 10 through 1,000 | `status` |

A failure uses `type="error"`, `ack="error"`, an empty payload and a machine-readable error. Unsupported hardware must fail the whole operation. Never use controls to start capture. A remote command that unsets mute must be rejected in its entirety, even when combined with a valid LED or volume update. The simulator's local mute flag affects synthetic state only.

A status always includes `simulated` (boolean), `firmware` (1–64 ASCII letters, digits, periods, underscores, hyphens or plus signs) and `hardware` (up to 16 unique identifiers in the same alphabet as device IDs). Examples of hardware identifiers are `button`, `mic`, `speaker`, `motor` and `led`.

Optional values can be absent or null when unavailable. Treat null as unknown. Percentages are integers from 0 to 100.

| Status value | Unit or type |
| --- | --- |
| `battery`, `volume`, `bufferPct` | Percent remaining, output volume and audio buffer fill respectively |
| `muted`, `led` | Booleans |
| `freeHeap` | Bytes, unsigned 32-bit integer |
| `uptimeMs` | Milliseconds since boot, same numeric range as `ts` |
| `rssi` | Signal level for the active radio, integer −127 to 0 dBm |

Keep compatibility by continuing to offer the exact 1.0 profile to existing peers. Negotiate future versions separately before sending new message types or fields. A peer with no common version must stop. Version 1.0 does not define a negotiation handshake or arbitrary extension fields.

## Delivery and recovery

1. Bind a transport session to the authorized device and role. Use TLS for network traffic, enforce ownership and expiry, bound queues and invalidate sessions on revocation. Do not expose a serial or simulator listener to the internet.
2. Start sequence numbers at 1 for a new session. Store the last sequence across link loss. Only a fresh trusted session may reset the counter. The USB firmware uses a boot-scoped counter and can accept a higher initial value after reboot. Persist the phone's outgoing counter before sending.
3. Keep one request outstanding per device. Check all correlation fields and expected response type. Use a monotonic clock for latency. On timeout, retry only if the original session and operation are safe to repeat. Preserve all original fields. Never replay a physical action after an uncertain disconnect.
4. The reference simulator retains 32 recent requests. An exact retry returns the original response, which can contain an old status snapshot. A changed request with the same ID yields `ID_CONFLICT`. An older sequence outside the window yields `STALE_SEQUENCE`. On firmware, a receiver may report `DUPLICATE` or `SEQUENCE` instead. Query fresh status with a new ID and higher sequence after a lost reply.
5. Reject malformed or unauthenticated input before applying changes. The reference decoder raises `ProtocolError` with a safe code such as `BAD_JSON`, `TOO_LARGE`, `DUPLICATE_KEY`, `BAD_VERSION`, `BAD_PAYLOAD` or `REMOTE_UNMUTE`. A framing error without a trusted correlation ID gets no wire reply. Do not echo input or secrets in diagnostics.

## Profiles and verification

- The local simulator uses `sim-01` by default, marks all telemetry simulated and has no network listener. On disconnect it mutes and stops its simulated motor. Reconnection preserves the replay window unless a new session is explicitly requested.
- The reference C3 USB profile uses the local route `c3-usb`. Connect only a board you control. The USB route and vendor/product IDs are shared identifiers. Android diagnostics send only `ping` and `status.get`. USB Serial/JTAG is a fixed peripheral. No generic USB audio, JTAG operations, firmware upload or BLE audio is implied.
- The [JSON Schema](shared_protocol/bridge.schema.json) defines object shapes. The [reference decoder](shared_protocol/bridge.py) additionally enforces raw size, duplicate keys, integer notation and remote command restrictions. [Shared vectors](shared_protocol/vectors.json) cover shape compatibility. They are independent examples, not a replayable session.

### Android USB integration

The Android host checks for one device with vendor/product IDs `303a:1001` and a CDC ACM control interface followed by its bulk data interface. These IDs and the interface layout come from Espressif's [serial constants](https://github.com/espressif/esp-pylib/blob/master/esp_pylib/constants.py) and [USB descriptor example](https://github.com/espressif/openocd-esp32/blob/master/doc/usb_adapters/esp_usb_jtag/303a_1001_esp_usb_jtag.txt). Several boards share that identity. Use the native USB port described in the [C3 serial guide](https://docs.espressif.com/projects/esp-idf/en/stable/esp32c3/get-started/establish-serial-connection.html), a phone with USB host support and a data cable. USB-to-UART adapters have different interfaces and are excluded.

The Android bridge requests [OS permission](https://developer.android.com/develop/connectivity/usb/host), rechecks the actual grant and claims only the CDC data interface. Opening returns the configured route. Confirm the firmware with a correlated status response before showing any telemetry. The bridge never toggles reset lines. A timeout or failed exchange closes the session. Reopen explicitly after reconnecting the cable. Device and Android host testing remain necessary.

From the project root, use Python 3.10 or later. The simulator and unit tests use only the standard library.

```powershell
python -m device_simulator --demo
'{"v":"1.0","deviceId":"sim-01","id":"c1","type":"ping","ts":0,"seq":1,"payload":{},"error":null,"ack":"request"}' | python -m device_simulator
python -m unittest discover -s tests -v
```

Without `--demo`, each valid input line produces one response on stdout. Invalid lines produce only an error code on stderr and an eventual nonzero exit. For an independent schema check, install `jsonschema>=4.23,<5` in a development environment and run `python tests/check_schema.py`.
