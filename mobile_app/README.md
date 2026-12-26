# Pendant App for Android

Use the [root quick start](../README.md) to build and launch the app. Flutter creates Android Gradle wrapper files and local SDK metadata as needed. Always use the Dart bundled with that Flutter installation.

## Provider settings

The default assistant uses a small set of local commands. Select a model only when you want to send text to a server.

| Selection | How to configure |
| --- | --- |
| Local commands | Offline rules for battery, status, time and date. No key or model required. |
| OpenAI | Enter a compatible model identifier and a developer API key. Uses [Chat Completions](https://platform.openai.com/docs/api-reference/chat/create) under `https://api.openai.com/v1`. |
| Gemini | Use a Gemini key and compatible model with the [Google compatibility API](https://ai.google.dev/gemini-api/docs/openai) under `https://generativelanguage.googleapis.com/v1beta/openai`. |
| Local server | A separately running HTTPS server on the phone's loopback interface, with a trusted certificate, for example a user-managed llama.cpp gateway. An external runtime is required. |
| Compatible endpoint | A trusted HTTPS base URL including the API prefix, for example `https://llm.example.org/v1`. Supports self-hosting. |
| DXGPT adapter | Supply the base of a documented compatible gateway. No vendor URL or native DXGPT protocol is assumed. |

The adapter appends `/chat/completions`, posts a model, messages and `stream: true`, and reads UTF-8 server-sent events with `choices[0].delta.content` until a finish reason or `[DONE]`. If present, usage comes from `usage.total_tokens`. Only the selected key is sent as a Bearer header. Redirects are disabled. Context defaults to zero preceding exchanges, with options for one, three or five in the active chat. This does not load saved history into prompts.

**Allow provider requests** switches back to local commands when disabled. With fallback enabled, connection or response failure selects local commands for that exchange. Cancelling does not send a fallback request. Keys are saved per provider and API base. Blank credentials reuse an existing key for the same target. **Remove all provider keys** clears the app's secure storage and returns to local commands. Revoke any compromised key at its issuer.

The app does not bundle, download or install language models. Live server support depends on the chosen model and service. Optional voice uses Android's [on-device speech recognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer) and an installed offline TTS voice. Speech is limited to the Android engine's maximum input length.
