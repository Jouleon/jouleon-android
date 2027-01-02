# Jouleon Simple Schematic (`jouleon-android`)

Slim, voice-first Android circuit, closed-loop PI controller & electro-thermal simulator built with **Kotlin + Jetpack Compose**, **on-device Gemini Nano**, and **`jouleon-core`** (Rust JNI) for all physics calculations.

## Architecture

- **Physics (`rust/jouleon-android-core`)**: Minimal Rust JNI library (`libjouleon_android_core.so`) pinning `jouleon-core` `v5.1.0`. Executes DC operating point, adaptive switching transient (`switching_transient`), closed-loop PI control (`switching_transient_controlled`), linear AC Bode frequency sweeps (`ac_analysis`), coupled electro-thermal networks (`ThermalNetwork` + `circuit_losses_coupled`), M4 min/max waveform decimation, and parametric circuit templates in strict SI units.
- **Voice AI (`app/.../voice`)**: Uses on-device **Gemini Nano** via ML Kit GenAI Prompt API (`com.google.mlkit:genai-prompt:1.0.0`) with zero cloud API tokens. Includes an instant offline German/English deterministic rule parser (`RuleVoiceParser`) as fallback on devices without AICore.
- **UI (`app/.../ui`)**:
  - **Schematic Viewer** (`SchematicCanvas`): deterministic orthogonal auto-layout, rounded futuristic symbols for all 16 electrical, control, and thermal components, pan/zoom, live node voltage & thermal telemetry, tap-to-probe, a finger editor whose tools are shown by their symbols (parts and wires can be drawn, moved and deleted, a tap on a wire flips its corner), and dots on the wires that run with the calculated current (direction and speed; one pass plays the simulated time in 8 s).
  - **Oscilloscope, Bode Plotter & Loss/Thermal Panel** (`SignalPlotter`): multi-trace transient waveforms (including closed-loop `D(Q1)` duty cycle), a Y axis for each unit and for signals of very different size (left and right, in the colours of their signals), interactive touch crosshair cursor + RMS/Min/Max telemetry, node temperatures over the run or as a heating curve from ambient when a thermal network is drawn, AC Bode plots, and coupled semiconductor losses & junction/node temperatures.
  - **Input bubble** (`InputBubble`): movable, always above the sheet and the plot. A tap starts the default input (voice, changed with the star in the menu); `•••` or a long press opens all inputs: voice, text, photo, undo, encyclopedia and help.
  - **16-Component Help Catalog** (`HelpSheet`).
  - **Encyclopedia** (`EncyclopediaDialog`): the book symbol above a result explains the calculation that was made, in German and English and without a network. Texts: [jouleon-encyclopedia](https://github.com/jouleon/jouleon-encyclopedia).

## Build & Verification

```bash
# Build native Rust libraries (arm64-v8a + x86_64)
scripts/build-rust.sh

# Full verification gate (Rust fmt, clippy, physics tests, native .so build, Gradle tests + APK)
scripts/check.sh
```

## License

Dual-licensed under **GNU AGPL-3.0-or-later** (with the Section 7 additional permission for Google ML Kit / Android AICore) or a **commercial licence** — see [LICENSING.md](LICENSING.md) and [LICENSE](LICENSE). Trademarks are covered by [TRADEMARKS.md](https://github.com/jouleon/jouleon/blob/main/TRADEMARKS.md).
