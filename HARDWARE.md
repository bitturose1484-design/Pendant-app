# ESP32-C3 SuperMini bench guide

The first firmware target is a USB-powered ESP32-C3 board with its native
USB Serial/JTAG signals routed to the connector and 4 MB of flash. Confirm
the chip, flash size, board schematic, regulator, and connector wiring for
your actual revision before flashing. The [PlatformIO DevKitM-1 profile](https://docs.platformio.org/en/latest/boards/espressif32/esp32-c3-devkitm-1.html)
selects the C3 toolchain and memory layout. A SuperMini can expose different
pins and onboard parts. There is no verified SuperMini pin map in this project.

## Build and test

Run these PowerShell commands from the repository root. Python and an internet
connection are required for the first installation of the compiler and SDK.
The build commands do not write to a board.

```powershell
Set-Location firmware
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install platformio==6.2.0
$env:PLATFORMIO_CORE_DIR = "$PWD\.pio-core"
.\.venv\Scripts\python.exe -m platformio run -j 1 -e pendant-c3
.\.venv\Scripts\python.exe -m platformio run -j 1 -e pendant-c3-ble
```

The default profile keeps the radios off. The second build opts into public
BLE discovery. PlatformIO puts binaries under `.pio/build/<profile>/`.
After verifying your board, use PlatformIO's **Upload** action for the chosen
environment and the exact serial port of your test board. Upload overwrites
the existing firmware. Disconnect any battery, motor and speaker for first boot.

The C++ controller and line reader also run on a development computer.
With a C++11 compiler, from `firmware/`, run these commands.

```sh
c++ -std=c++11 -Wall -Wextra -Werror -Iinclude src/bridge.cpp test/host.cpp -o host-tests
./host-tests
```

The initial Windows check used Zig 0.14.1's Clang with a local Windows C
runtime harness to execute these tests. It passed framing, request validation,
replay rejection, authorization and timer rollover checks. PlatformIO installed
the Espressif platform, but the RISC-V toolchain download was stopped after
approximately 7 MB in 12 minutes. Neither board profile was compiled or
flashed. Run both builds above before hardware testing.

## Electrical limits and pin budget

| Resource | Constraints for this design |
| --- | --- |
| GPIO | Reserve GPIO2, 8 and 9 for boot straps. Do not repurpose GPIO12–17 used for flash. Keep GPIO18 and 19 for USB D− and D+. The conservative profile also reserves GPIO11 and UART0. [Espressif GPIO table](https://docs.espressif.com/projects/esp-idf/en/v5.3/esp32c3/api-reference/peripherals/gpio.html) |
| USB | The C3 controller provides a fixed serial/JTAG function. USB audio, arbitrary USB classes and host mode are outside this interface. Android requires a phone supporting USB host mode, a suitable cable and explicit device permission. [USB Serial/JTAG](https://docs.espressif.com/projects/esp-idf/en/v5.2/esp32c3/api-guides/usb-serial-jtag-console.html) |
| Audio | Plan for one I2S peripheral. In standard full duplex, share BCLK and WS between the INMP441 and MAX98357A, with separate microphone input and amplifier output data lines. Verify slot width, channel strap, clock rate, supply and speaker impedance on the selected modules before enabling either direction. [I2S driver](https://docs.espressif.com/projects/esp-idf/en/latest/esp32c3/api-reference/peripherals/i2s.html) |
| Storage | Use SPI2 for a compatible 3.3 V microSD interface with clock, chip select and two data lines. SPI0/1 are reserved for flash. [SPI master](https://docs.espressif.com/projects/esp-idf/en/release-v4.3/esp32c3/api-reference/peripherals/spi_master.html) |
| Sensor and battery | A six-axis I²C sensor requires two bus lines and suitable pull-ups. Choose and verify a specific part first. Battery monitoring needs a validated fuel gauge or a protected, calibrated ADC input and resistor divider. No battery percentage is inferred. |
| Supply | Espressif recommends a 3.3 V supply capable of at least 500 mA for the chip's single-supply design. Budget amplifier, motor, card and regulator transients separately. Use a protected pack and an appropriate charging and power-path circuit reviewed for the specific board. Keep raw cell voltage off GPIO and the 3.3 V rail. [Schematic checklist](https://docs.espressif.com/projects/esp-hardware-design-guidelines/en/latest/esp32c3/schematic-checklist.html) |

The firmware permits only GPIO0, 1, 3–7 and 10 for optional controls,
subject to verification on the actual board. That is eight candidates. Audio
and SPI storage together could consume all eight before any buttons, I²C,
motor or battery input. Plan separate hardware profiles, a suitable I/O
expander for low-speed signals or a revised carrier. Check boot levels,
startup glitches, board wiring and the chosen bus timing before allocating
pins. No pin configuration enabling every proposed module has been validated.

For a future audio bench test, try standard I2S at 16 kHz with two 32-bit
slots. This gives 64 clocks per stereo frame and a 1.024 MHz bit clock.
The [INMP441 data sheet](https://invensense.tdk.com/wp-content/uploads/2015/02/INMP441.pdf#page=11)
specifies 24-bit samples with this frame length, and the
[MAX98357A input specifications](https://www.analog.com/media/en/technical-documentation/data-sheets/MAX98357A-MAX98357B.pdf#page=6)
allow a 64× bit clock. After conversion to 16-bit mono, raw transport would
require 256 kbit/s per active direction before overhead. Measure sustainable
throughput, loss and jitter on the target phone before selecting BLE for audio.

## Optional physical controls

`firmware/include/board.h` disables all optional inputs and outputs with
`-1` by default. Add build flags in `firmware/platformio.ini` only after
checking the actual board. Each enabled function needs its own GPIO.

| Definition | Expected circuit |
| --- | --- |
| `PENDANT_BUTTON_PIN` | Momentary switch to ground using the input pull-up |
| `PENDANT_LED_PIN` | Status LED with suitable current limiting |
| `PENDANT_LED_ACTIVE_LOW` | Set to 1 for an active-low LED |
| `PENDANT_MOTOR_PIN` | Active-high input to a rated driver with a hardware off-state bias, isolation from motor transients and suitable protection for the motor type. Never drive a motor from GPIO. |

The build rejects conflicting pins and requires a button for either output.
The reported hardware list describes configured components. It cannot
electrically detect a disconnected switch or load. Release the button after
boot, then press for at least 35 ms. Each debounced press authorizes one LED
or motor command for five seconds. A held button does not rearm. The software
motor timer accepts 10–1000 ms and rejects overlapping pulses. It depends on
loop progress. Use an appropriate independent cutoff if a stalled or resetting
controller could cause harm. Start bench tests with a logic analyzer and a
dummy load. The Arduino loop watchdog is enabled.

## USB protocol

Open the board's USB CDC port at 115200 and send one LF-terminated ASCII
JSON object at a time. This [SSDKM-BRIDGE](PROTOCOL.md) subset accepts the
nine exact keys in any order, unescaped ASCII tokens and decimal integers.
Use `c3-usb` as a transport-local address only. It identifies neither a
unique device nor an owner. The USB cable and host are trusted. Never
forward this interface to a network or use that address to prove ownership.

```json
{"v":"1.0","deviceId":"c3-usb","id":"check1","type":"status.get","ts":0,"seq":1,"payload":{},"error":null,"ack":"request"}
```

* Start at sequence 1 on a fresh board. A persisted higher first value is
  accepted. Increase the sequence and change the ID on every request, even
  after reconnecting to a powered board. The sequence and a 16-ID replay
  window reset at boot. A rejected operation can consume a sequence number.
* `status.get` returns real uptime, heap, firmware version, configured
  hardware and optional LED state. `ping` returns `pong`. Without wall time,
  the reply timestamp is zero. The software does not invent unavailable data.
* With the corresponding outputs configured, `controls.set` accepts only
  `{"led":true}` or `{"led":false}`. `vibrate` takes `{"durationMs":100}`.
  Audio controls and microphone activation are unavailable.
* Send at most 4096 bytes before LF, with a two-second frame deadline. The
  parser discards malformed frames, wrong addresses, out-of-range values and
  invalid keys. A reply has a one-second transmit deadline. Read the reply
  before sending the next request. After a timeout, query status with a fresh
  ID and sequence. Avoid retrying physical actions blindly.

## BLE discovery profile

The optional build advertises service `54ab0001-dc5b-4acb-81b9-5733af241aa5`.
Read characteristic `54ab0002-dc5b-4acb-81b9-5733af241aa5` for the three
ASCII bytes `1.0`. Advertising resumes on disconnect. This public discovery
service has no write path, private data or owner authentication. Nearby
scanners may observe a radio address. Use the USB-only profile when privacy
matters. Authenticated pairing, notifications, reliable BLE fragmentation,
Wi-Fi provisioning, OTA updates, sensor and storage drivers, audio and sleep
modes remain future work. No battery life or audio throughput has been measured.

## Hardware-in-the-loop checklist

1. Record the revision, flash size and power source. Verify rails, idle levels,
   current limiting and USB enumeration with peripherals disconnected.
2. Send the status request, then a ping. Check IDs, sequence, increasing
   uptime, free heap and absent peripherals. Retry the same ID and check
   for a duplicate error. Drop USB during transmission and reconnect.
3. Send malformed, oversized and incomplete frames followed by a valid one.
   Verify recovery, stable heap under sustained traffic and no output changes.
4. With verified GPIO assignments and dummy loads, test button bounce,
   authorization expiry, a held button and an overlapping vibration request.
   Measure pulse width under USB load and verify safe reset levels.
5. For the optional BLE build, scan, read the version, confirm no writable
   command characteristics, disconnect and scan again. Verify concurrent USB.
6. Log current at idle, during BLE advertising and with each verified load.
   Check supply droop and thermal behavior before considering wearable use.
