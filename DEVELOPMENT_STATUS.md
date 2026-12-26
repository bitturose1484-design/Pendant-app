# Pendant App development status

## Starting point

The original workspace has a Gradle project with a single Kotlin / Compose application, `com.phoneai.assistant`, and a `phone-agent/` design note. It includes Android speech recognition, TTS, DataStore, an optional HTTP planner, accessibility, notifications, OCR, screen capture and phone action code. Its Gradle files declare AGP 9.0.1, Compose, LiteRT-LM and ML Kit. It has no checked-in tests. The agent refers to `settings.hasLlm`, which the inspected settings snapshot does not define. Its API key preference is ordinary DataStore and its permission surface is much broader than this wearable needs.

There was no Flutter package, pendant transport, wearable protocol, simulator, backend or board project. Keep the original Android app independent, including its build, permissions and data. Give the wearable gateway a separate install ID and launch project. Start at phase 1.

## Implementation plan and exit checks

1. **Foundation** — Android Flutter shell, accessible navigation and onboarding, offline SQLite settings and conversations, SSDKM-BRIDGE fixtures and a controllable simulator. Check persistence, privacy defaults, cross-language validation, UI flows and APK packaging.
2. **Device connectivity** — validate C3 firmware, secure commissioning, BLE discovery, GATT fragmentation, acknowledgement, timeout, reconnect and revocation on a real board. Check that a second phone cannot take over.
3. **Voice** — verify explicit phone mic permission, speech and interruption. Then bench-test shared-clock I2S capture/playback and bounded audio frames through the gateway. Measure latency and underruns before choosing a transport.
4. **Providers** — exercise optional streaming, credential isolation, cancellation, provider errors and local fallback with controlled inputs. Verify opted-in live endpoints separately.
5. **Hardware** — review pin conflicts and supply limits per assembly. Enable and test one peripheral at a time including missing-module behavior.
6. **Connectivity** — test authenticated backend sessions, isolation and expiry. Integrate Wi-Fi provisioning, relay client, offline reconciliation and optional local inference after hardware and privacy checks.
7. **Release** — run the device matrix, power and bandwidth measurements, review storage, permissions and signed update recovery, and produce a signed build with the owner's release key.

See [test evidence](TEST_REPORT.md) for commands and pending hardware checks. A component passing a host test does not certify the complete phase.

## Milestones

- Initial inspection complete. No attached Android target at the initial ADB check. Flutter 3.44.8 and Dart 3.12.2 are installed under the nested Flutter SDK. Use its Dart for this project. The standalone Dart installation and original Gradle root are separate.
