# jouleon-android – agent notes

**Jouleon Simple Schematic** — voice-first slim Android circuit, closed-loop PI controller &
electro-thermal simulator powered by `jouleon-core` (Rust JNI) and on-device Gemini Nano
(`com.google.mlkit:genai-prompt`).

- **No physics in Kotlin.** Every voltage, current, transient waveform, AC Bode sweep,
  closed-loop PI control step, semiconductor loss, coupled thermal network, and parametric
  template calculation lives in `rust/jouleon-android-core` delegating to `jouleon-core`
  (pinned in `rust/jouleon-android-core/Cargo.toml`).
- **SI units** across the entire Rust/JSON contract (V, A, W, Ω, H, F, s, Hz, K/W, J/K, °C).
  Prefix parsing and formatting (`kΩ`, `µF`, `mH`, `ms`, `kHz`, `K/W`, `J/K`) happen only at
  the voice/UI edge (`SiFormat.kt`).
- **On-device AI only** (no paid cloud API tokens): Gemini Nano via ML Kit GenAI Prompt API
  (`GeminiNanoParser.kt`) translates natural speech (DE/EN) into typed `VoiceCommand` actions,
  with a deterministic offline parser (`RuleVoiceParser.kt`) as immediate fallback on devices
  without AICore.
- **Git workflow & author:** Never push directly to `main`. Every change goes through a feature
  branch (`agent/<slug>`) and a Pull Request on GitHub. Commits authored by the coding agent
  use `Antigravity <antigravity@jouleon.org>` as author.
- **Explanations of the calculations:** The book symbol opens articles from
  jouleon/jouleon-encyclopedia. `app/src/main/assets/encyclopedia.json` is a copy of its bundle,
  written by `scripts/encyclopedia.sh` (`--check` compares) and never edited here.
  `calculationArticles` in `encyclopedia/Encyclopedia.kt` picks the articles of a result.
- **Checks:** `scripts/check.sh` runs Rust fmt/clippy/tests, cross-compiles `libjouleon_android_core.so`,
  and runs Gradle unit tests + `assembleDebug`.

Repository-wide rules: [AGENTS.md](https://github.com/jouleon/jouleon/blob/main/AGENTS.md).
