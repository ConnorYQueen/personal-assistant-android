# Third-party code

The screen-reading approach in `android/app/src/main/java/app/york/Screen.kt` is adapted from [MobileMCP](https://github.com/Magi-Labs/mobilemcp).

MIT License

Copyright (c) 2026 Deepak Silaych

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Vosk (offline wake phrase)
- `com.alphacephei:vosk-android` 0.3.75, Apache License 2.0
- Speech model `vosk-model-small-en-us-0.15`, Alpha Cephei Inc, Apache License 2.0. Bundled unchanged in `android/app/src/main/assets/hearing`. Download SHA-256: `30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498`
- `net.java.dev.jna:jna` 5.18.1, used by Vosk, Apache License 2.0 or LGPL 2.1

## Claude API kit (direct model option)
- `com.anthropic:anthropic-java` 3.27.0, Apache License 2.0
- Libraries it brings: Jackson, victools jsonschema-generator, Swagger annotations, ClassMate, OpenTelemetry API, Error Prone annotations (Apache License 2.0), SLF4J and Standard Webhooks (MIT License)

## Offline voices
- `sherpa-onnx` 2.0.4 (Apache License 2.0) with ONNX Runtime (MIT License) built in, runs both voices
- Kokoro voice, `kokoro-int8-multi-lang-v1_0`. License text: `android/app/src/main/assets/voices/slow/LICENSE.txt`
- Supertonic 3 voice, `sherpa-onnx-supertonic-3-tts-int8-2026-05-11`, BigScience Open RAIL-M License. It limits what the voice may be used for (Attachment A), and anyone who passes the voice on, including inside a built app, must pass on those limits. License text: `android/app/src/main/assets/voices/fast/LICENSE.txt`
- `lexicon-more.txt`, extra pronunciations of names and newer words, was generated for this project with [misaki](https://github.com/hexgrad/misaki) and eSpeak NG. Neither program is included.

## 3D character and games
- [three.js](https://threejs.org) r188, MIT License, in `android/app/src/main/assets/game`. License text: `three-LICENSE.txt` in the same folder.

## Other libraries, downloaded when building
- App: OkHttp (Apache License 2.0)
- Hub: `@modelcontextprotocol/sdk`, `ws` and `zod` (see each package for its license)

## Model on the phone (optional, and also the speed test app in `speedtest/`)
- `com.google.ai.edge.litertlm:litertlm-android` 0.21.0, Google, Apache License 2.0
- Gemma 4 E2B (`litert-community/gemma-4-E2B-it-litert-lm`), Google, Apache License 2.0. Downloaded by the app, not bundled.
- The recorded questions were made with the Supertonic 3 voice above.
