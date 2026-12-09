# Native Android ink engine — status and plan

**Status: written, NOT compiled, NOT run, NOT measured.** This environment has no Android SDK and Gradle cannot resolve plugins offline. Nothing here has been tested on a device. Acceptance test J (physical-device latency/palm/pressure) is **not done** and must not be marked passed.

## What exists
- `app/.../ink/InkCanvasView.kt` (earlier work): custom Canvas view, no WebView; stylus/finger separation, pressure only if the hardware reports variation (`StylusObservations`), eraser, lasso, shapes. Uncompiled.
- `core/.../input/InputArbiter.kt` + `InputArbiterTest.kt`: pure-Kotlin routing (stylus draws, finger navigates, 700 ms palm window, constant pressure never fabricated). JVM-testable; tests written, not run here.
- `app/.../ink/live/LiveInkLayer.kt`: Jetpack Ink `InProgressStrokesView` (front-buffered wet ink) + `MotionEventPredictor` + `requestUnbufferedDispatch`, cancel handling, finished strokes handed to `PageEditor`. Uncompiled.
- Gradle: Ink 1.0.0 modules and `input-motionprediction` added to the version catalog and `app/build.gradle.kts`.
- `core` already holds One-Euro filtering, stroke geometry, eraser cutting and the stroke model that the web engine mirrors.

## Overloads and versions to confirm on first compile
`InProgressStrokesView.startStroke/addToStroke/finishStroke/cancelStroke` argument order and the prediction parameter; `addFinishedStrokesListener` / `removeFinishedStrokes`; `StockBrushes.pressurePenLatest` name; `Brush.createWithColorIntArgb` signature; `MotionEventPredictor.newInstance` vs `create`; whether `input-motionprediction` 1.0.0 exists under that coordinate. Treat all as unverified.

## Remaining work (not started)
1. Convert `androidx.ink.strokes.Stroke` ↔ core `Stroke` (keep raw samples; do not re-smooth in Responsive mode).
2. Room (metadata, FTS) + append-only binary journal per page with snapshot compaction, mirroring the web `journal`/`pages` stores; import of the web `.json` export (format `notes-developer` v2).
3. Move OCR/indexing/AI to WorkManager + coroutines on `Dispatchers.Default`, gated on pen-idle.
4. Macrobenchmark + Perfetto traces, and a high-speed-camera protocol for true input-to-photon latency.
5. Real-device checks: S Pen / Pixel Stylus / USI palm rejection, pressure, tilt, prediction overshoot, 90/120 Hz.
