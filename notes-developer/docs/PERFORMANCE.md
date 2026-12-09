# Performance engineering report (web build, published artifact v3)

## Honest scope
- **Measured:** app-side CPU timings in headless Chromium inside a cloud sandbox with synthetic pointer events (`bench/bench.js`, `/tmp/t1–t5`). Headless, software-rendered, no real display, no stylus.
- **Not measured:** input-to-photon latency, real stylus/touch hardware, 90/120 Hz panels, GPU compositing, phone/tablet thermals. No claim of "zero latency" or of beating Samsung Notes / Notewise is made or supported.
- **Native Android:** code written but not compiled or run (see ANDROID_INK.md).

## Root causes found in the previous build
1. Every frame during writing repainted the *whole page* (all committed strokes) — O(strokes) per frame. At 3000 strokes: median frame 435 ms.
2. Live stroke and committed ink shared one canvas; commit re-rendered everything (handoff cost/jump risk).
3. Eraser tested every stroke per move (O(n)); no spatial index.
4. Persistence rewrote whole books; save state was optimistic.
5. Heavy indexing/OCR could run while writing.

## Architecture now
- Layers: base (paper + 512 px ink tiles, LRU, LOD), live ink (drawn synchronously in the pointer handler, desynchronized context when supported), predicted tail (temporary), overlay (selection/eraser cursor).
- Dirty-rect tile invalidation; appended strokes painted straight into clean tiles; settle re-render deferred while writing; integer device-pixel pan so live and committed ink align.
- Input: coalesced events, optional `pointerrawupdate`, cached stage rect, typed raw buffer, de-duplication. Pressure only when the pen reports variation. Prediction (≤4 pts, pen only) is drawn on its own layer and never stored.
- Writing feel: Responsive (default, no smoothing), Balanced, Smooth (One-Euro in screen px). Raw samples kept for filtered modes; final simplification is error-bounded.
- Spatial hash grid for hit-testing; eraser is transient (tiles show the cut instantly), exact segment/circle clipping, one undoable commit.
- Persistence: IndexedDB journal + page snapshots, atomic meta, crash-replay tested; status reads "Saved" only when nothing is pending.
- Dense pages rasterised for indexing in a Worker (OffscreenCanvas), indexing gated on idle.
- Perf HUD + `copy performance report` in Settings.

## Benchmark (synthetic, headless; ms; median / P95)
| Document | Frame during writing: before | after | Full frame median: before | after | Eraser move: before | after | Cold open ms |
|---|---|---|---|---|---|---|---|
| 200 strokes | 2.3 / 4.3 | 0 / 0.1 | 4.2 | 0 | 0.3 / 0.4 | 0 / 0.1 | 2.9 → 65.5 |
| 1000 strokes | 113.5 / 153.4 | 0 / 0.1 | 225.5 | 0.1 | 1.5 / 2.7 | 0 / 0.2 | 116.6 → 166.3 |
| 3000 strokes | 435 / 539.3 | 0 / 0 | 567.5 | 0 | 4.3 / 4.8 | 0.1 / 0.3 | 523.6 → 400.6 |

Caveats: values are CPU work per frame, not display latency; cold open got WORSE for small and mid documents (200 strokes: 2.9→65.5 ms; 1000: 116.6→166.3 ms, tile setup) and better only at 3000 (523.6→400.6 ms) — an open regression to optimise; headless timers are coarse (0.1 ms). Real devices will differ.

## Export / import
`.json`, format `notes-developer` v2, ids preserved, conflicts imported as copies. Intended as the migration path to the Android app.

## Still not implemented (not faked)
PDF/Office import and annotation, region-level citations, semantic (embedding) retrieval, cloud sync, version history, tables/stickers/audio, native Android build.

## Acceptance tests A–J
A–I: exercised on web with synthetic events (draw, zoom/pan, erase+undo, persistence/crash replay, export/import, modes, prediction not stored). **J (physical device latency, palm rejection, real pressure/tilt): NOT DONE.**
