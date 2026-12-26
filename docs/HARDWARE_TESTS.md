# Device test plan

Keep a log with phone model, Android build, firmware revision, enabled modules, board revision, supply, test duration and measured values. Use synthetic audio and test accounts. Mark unavailable hardware as skipped.

1. Install the debug APK on a spare Android device. Start in airplane mode. Check the introduction, navigation, persistence after killing the process, simulator labels and history removal. Check font scaling, rotation, keyboard visibility, screen reader labels and reduced motion.
2. Deny the microphone prompt, retry and revoke permission in Settings. Check that the app stays usable with text. On a phone with on-device English and Hindi language packs, dictate a short phrase, cancel, background and lock the phone. Check the Android microphone indicator and that no recording continues. Verify TTS cancellation and unavailable voices.
3. Review the exact schematic against HARDWARE.md before connecting the board. Use a current-limited bench supply and inspect boot/reset with peripherals disconnected. Record GPIO assignments, serial enumeration, firmware version and free heap. Check missing peripherals do not produce fabricated readings. Do not connect a motor directly to a GPIO.
4. Exercise serial status and ping with PROTOCOL.md examples using the configured board ID. Repeat the identical request and send an outdated sequence. Verify the absence of repeated physical effects. Check reconnection, malformed frames, oversized lines and recovery after a reset.
5. For each enabled output, confirm physical authorization, verify the off state at boot, test a short pulse, then unplug during operation and check the safe state on restart. Verify BLE advertising with a scanner only on a build with BLE enabled.

## Later acceptance gates

- Verify bonded, authenticated BLE GATT traffic on two phones, revoked access, reconnection after loss, unpaired write rejection, MTU changes, lost acknowledgements and duplicates. Measure throughput at several distances before enabling audio.
- With a logic analyzer confirm the shared I2S clocks and slot widths during capture and playback. Test a known tone, silence, clipping, speech endpointing, mute and interruption. Log end-to-end p50/p95 time to first sound, buffer high-water marks, dropped frames, underruns and heap over repeated sessions. Test link loss mid-response. Verify remote sessions cannot start recording.
- Check TLS validation, invalid credentials, account isolation, revocation and recovery after airplane mode. Test interrupted signed firmware updates and recovery on a spare board.
- Measure supply current at idle, discovery, connected, capture and playback, including radio peaks. Check brownouts and temperature under load with qualified supervision. Record measurements before making lifetime claims.
