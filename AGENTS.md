# jouleon-android – agent notes

Voice-first slim Android circuit simulator powered by `jouleon-core` (Rust JNI) and on-device
Gemini Nano (`com.google.mlkit:genai-prompt`).

- **No physics in Kotlin.** Every voltage, current, transient waveform, AC Bode sweep, and
  parametric template calculation lives in `rust/jouleon-android-core` delegating to
  `jouleon-core` (pinned in `rust/jouleon-android-core/Cargo.toml`).
- **SI units** across the entire Rust/JSON contract (V, A, Ω, H, F, s, Hz). Prefix parsing and
  formatting (`kΩ`, `µF`, `mH`, `ms`, `kHz`) happen only at the voice/UI edge (`SiFormat.kt`).
- **On-device AI only** (no paid cloud API tokens): Gemini Nano via ML Kit GenAI Prompt API
  (`GeminiNanoParser.kt`) translates natural speech (DE/EN) into typed `VoiceCommand` actions,
  with a deterministic offline parser (`RuleVoiceParser.kt`) as immediate fallback on devices
  without AICore.
- **Checks:** `scripts/check.sh` runs Rust fmt/clippy/tests, cross-compiles `libjouleon_android_core.so`,
  and runs Gradle unit tests + `assembleDebug`.

Repository-wide rules: [AGENTS.md](https://github.com/jouleon/jouleon/blob/main/AGENTS.md).
