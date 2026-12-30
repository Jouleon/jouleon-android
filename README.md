# Jouleon Pulse (`jouleon-android`)

Slim, voice-first Android circuit simulator built with **Kotlin + Jetpack Compose**, **on-device Gemini Nano**, and **`jouleon-core`** (Rust JNI) for all physics calculations.

## Architecture

- **Physics (`rust/jouleon-android-core`)**: Minimal Rust JNI library (`libjouleon_android_core.so`) pinning `jouleon-core` `v5.0.1`. Executes DC operating point, adaptive switching transient (`switching_transient`), linear AC Bode frequency sweeps (`ac_analysis`), M4 min/max waveform decimation, and parametric circuit templates in strict SI units.
- **Voice AI (`app/.../voice`)**: Uses on-device **Gemini Nano** via ML Kit GenAI Prompt API (`com.google.mlkit:genai-prompt:1.0.0`) with zero cloud API tokens. Includes an instant offline German/English deterministic rule parser (`RuleVoiceParser`) as fallback on devices without AICore.
- **Futuristic UI (`app/.../ui`)**:
  - **Holographic Schematic Viewer** (`SchematicCanvas`): deterministic orthogonal auto-layout, glowing neon symbols, live photon flow animation, pan/zoom, live node voltage telemetry, and tap-to-probe.
  - **Cyber-Oscilloscope & Bode Plotter** (`SignalPlotter`): glowing multi-trace transient waveforms with interactive touch crosshair cursor + RMS/Min/Max telemetry, logarithmic AC Bode magnitude/phase plots with `-3 dB` marker, and DC operating point cards.
  - **Voice-First Floating HUD** (`VoiceHudOverlay`): reactive pulsing Voice Orb driven by live microphone RMS level plus an experimental on-device **Photo Schematic Import** hook (`PhotoSchematicImporter` using Gemini Nano multimodal `ImagePart`).

## Example Voice Commands (DE / EN)

- *"Baue einen Tiefpass mit 1 Kilohertz"* / *"Build a 2.5 kHz low-pass"*
- *"Tiefsetzsteller 24 Volt auf 12 Volt"* / *"Buck 48V to 12V 100 kHz"*
- *"RLC Schwingkreis 5 Kilohertz"*
- *"Füge Widerstand R2 4,7 Kiloohm zwischen OUT und Masse ein"*
- *"Setze C1 auf 47 Mikrofarad"*
- *"Simuliere 10 Millisekunden"* / *"Zeige Bode-Diagramm"* / *"DC Arbeitspunkt"*
- *"Nur Schaltplan"* / *"Nur Oszilloskop"* / *"Rückgängig"*

## Build & Verification

```bash
# Build native Rust libraries (arm64-v8a + x86_64)
scripts/build-rust.sh

# Full verification gate (Rust fmt, clippy, physics tests, native .so build, Gradle tests + APK)
scripts/check.sh
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## License

AGPL-3.0-or-later (see [LICENSE](LICENSE)). All Rust and Android dependencies use permissive licences (MIT / Apache-2.0 / BSD / Zlib).
