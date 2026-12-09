# Feature completion report

Legend: ✅ implemented and covered by passing JVM tests · 🟡 written, **not compiled or run on a device** (Android layer) ·
⚠️ partial / deviates · ❌ not started.

**Verified:** `:core` 57 tests and `:ai` 10 tests pass on a clean rebuild. **Not verified:** everything under `:app`
(syntax-checked only; no Android SDK was available), all on-device behaviour, performance, stylus hardware,
visual look. No APK was produced.

## Library
| Item | Status |
|---|---|
| Auto titles "Prefix — 25 Nov 2026, 2:35 PM"; rename keeps creation time | ✅ logic · 🟡 UI |
| Sort: modified, created, name (natural), size, opened, type, custom; asc/desc; folders first | ✅ logic · 🟡 UI. "Custom order" key exists but there is no drag-to-reorder UI ❌ |
| Nested folders, move, breadcrumb | ✅ logic · 🟡 UI |
| Pin, favourite, tags, bulk select, bulk rename, duplicate | ✅ logic · 🟡 UI |
| Trash with 30-day retention, restore, delete forever | ✅ · 🟡 UI. No automatic purge job is scheduled yet ⚠️ |
| Search titles/tags/folders/typed text, jump to page | ✅ · 🟡 UI. Handwriting/PDF/image text not searchable ❌ |
| Grid/list, storage info | 🟡 |
| Notebook thumbnails | ❌ (icons only) |
| Cloud sync | ❌ (local-only by design) |

## Canvas and ink
| Item | Status |
|---|---|
| Stroke smoothing, pressure, tilt, prediction | ✅ geometry · 🟡 view. Feel needs on-device tuning |
| 15 brushes with independent settings, 5 presets, custom colours | ✅ model/codec · 🟡 UI. Glow and grain effects need visual tuning ⚠️ |
| Eraser: stroke / precision / object | ✅ · 🟡 |
| Lasso select, move/scale/rotate, duplicate, lock, copy/paste, recolour | 🟡 |
| Shapes with hold-to-straighten (line, ellipse, triangle, rect, quad) | ✅ recognition · 🟡 |
| Text boxes | 🟡 (basic; layout re-created per draw, perf TODO) |
| Draggable / dockable / collapsible toolbar, customisable tool order | 🟡 |
| Undo/redo with grouping | ✅ |
| Zoom/pan, finger mode, palm rejection, edge guard, stylus button | 🟡 |
| Page templates (9), page add/duplicate/move/delete with undo, bookmarks | ✅ · 🟡 |
| Infinite canvas | ⚠️ model + view support; unvalidated |
| Ruler, protractor, set-square | ❌ |
| Image insert / crop / background removal | ❌ (image elements render a placeholder) |
| Tables, sticky notes, stickers, connectors, laser pointer, zoom box, eyedropper | ❌ |
| Stylus capability reporting | 🟡 shows only what was actually observed |
| Samsung S Pen SDK extras (air actions) | ❌ |
| Low-latency front-buffer rendering | ❌ (standard bitmap-cache path) |

## Documents, AI, media
| Item | Status |
|---|---|
| PDF / Office import, annotation, export | ❌ |
| AI provider layer (Claude BYOK), prompt building, citation validation, cost estimate, key storage | ✅ logic · 🟡 key storage + settings UI |
| AI panels (summarise, ask your notes, study material, source-cited answers) | ❌ |
| Handwriting recognition / OCR / formula recognition | ❌ (suggested route: Claude vision on rendered page images) |
| Audio recording and transcription | ❌ (RECORD_AUDIO deliberately not declared) |

## Safety and data
| Item | Status |
|---|---|
| Crash-safe autosave (journal + epoch snapshots), torn-tail and corrupt-snapshot recovery, manifest rebuild | ✅ tested |
| Flush on background/stop | 🟡 |
| Export notebook, backup all, restore as new copies, zip-slip safe | ✅ · 🟡 UI |
| Version history UI | ❌ (data keeps the previous snapshot only) |
| Performance mode | 🟡 (disables glow/grain) |
| Input timing overlay | 🟡 event→draw only; excludes scan-out |

## Design system
Exact dark/light tokens, radii and 200 ms transitions are in `ui/theme/Theme.kt` and `ui/Common.kt` 🟡.
Light-theme border, destructive and secondary-accent colours were not specified in the prompt and are derived: review them.
Manrope/Inter fonts are not bundled ❌.

## Biggest risks, in order
1. `:app` has never compiled; expect compile fixes and API-version drift (Compose, AGP versions pinned from memory).
2. Ink feel, latency and palm rejection are unmeasured on real hardware (Samsung / Redmi).
3. Missing core promised features: PDF annotation, ruler, images, OCR, AI panels, audio.

## Suggested next steps
1. Open in Android Studio, fix compile errors, run on a stylus device.
2. Tune ink on hardware; record real latency numbers before claiming any.
3. Phase 2: PDF import/annotation and page rendering, thumbnails, image insertion.
4. Phase 3: AI panels with citations on top of `:ai`; OCR via Claude vision.
5. Phase 4: audio, version history UI, ruler/shape extras.
