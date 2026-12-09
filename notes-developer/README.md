# Notes Developer

Free, local-first handwriting notebook for Android (Kotlin, Jetpack Compose, native ink engine, no WebView).
No ads, no paywall, no watermark, no account, no analytics. Notes never leave the device unless you export them
or start an AI request yourself with your own Anthropic key.

> **Status: Phase 1 foundation. The Android layer has never been compiled or run.**
> The build environment that produced this project had no Android SDK and no network. The pure-Kotlin
> modules (`:core`, `:ai`) were compiled and tested (67 tests passing). `:app` (Compose UI, ink view, Android
> storage glue) was only syntax-checked. Expect a first round of compile fixes in Android Studio, then on-device
> tuning of the ink feel. See `docs/FEATURE_REPORT.md` for what is and is not done.

## Modules
| Module | Kind | Contents |
|---|---|---|
| `:core` | pure JVM Kotlin | stroke building/smoothing, geometry, brushes, shape recognition, eraser, editor + undo/redo, crash-safe notebook store, library/sort/naming/trash, search index |
| `:ai` | pure JVM Kotlin | prompt building with numbered sources, citation validation, cost estimate, Claude Messages API provider (BYOK) |
| `:app` | Android | Compose UI (library, canvas, settings), `InkCanvasView`, Android Keystore key storage |

## Open and run
1. Install Android Studio (Ladybug or newer) with Android SDK 35.
2. Open this folder. Let Gradle sync. The Gradle wrapper jar is **not** included: if Studio does not offer to
   create it, run `gradle wrapper --gradle-version 8.10.2` once with a local Gradle.
3. Versions in `gradle/libs.versions.toml` (AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01) were pinned from
   memory and not checked against current releases. If sync complains, bump them together.
4. Run the `app` configuration on a device or emulator (minSdk 26). A real stylus device is needed to judge ink quality.

## Tests (no Android needed)
```
./gradlew :core:test :ai:test
```
Covers ink geometry, shape recognition, editor/undo, crash recovery (torn journal, corrupt snapshot,
checkpoint-then-crash), zip-slip-safe import, backup/restore, sorting/naming/trash, search, prompt building,
citation validation, API error mapping, and that the API key never appears in a request body.

## Fonts
Manrope/Inter are not bundled (no network when this was built). The theme falls back to the system font.
Drop the `.ttf` files into `app/src/main/res/font/` and point `Type` in `ui/theme/Theme.kt` at them.

## AI (optional)
Settings -> AI assistant: paste your own Anthropic API key. It is encrypted with an Android Keystore key,
never written to source, logs, backups or exports. The default model name `claude-sonnet-5-5` is editable
because model names change. You enter token prices yourself; the app never guesses them. The AI panels in the
UI are not built yet, only the secure provider layer.

## Privacy
Only the INTERNET permission is declared (for AI requests you start). No microphone, storage or location
permissions. `allowBackup=false`. Use Settings -> Backup to export everything as a zip.

## Performance and native ink
See docs/PERFORMANCE.md (measured vs estimated) and docs/ANDROID_INK.md (unbuilt Jetpack Ink layer).
