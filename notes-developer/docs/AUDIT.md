# Notes Developer — Audit & Discrepancy Report

Scope: Android project (`/notes-developer`, Compose, never compiled in this environment) and the web rebuild (`/nd2`, published artifact). Status words: Fully / Partial / Visual-only / Missing / Unverified.

| Original requirement | Current implementation | Status | Problem | Required correction | Pri |
|---|---|---|---|---|---|
| Graphite Sage / Warm Minimal palettes, Manrope | Web: implemented. Android: old palette | Web Fully; Android Missing | Android theme not updated | Port tokens to Theme.kt | P1 |
| 4-tab nav (Library/Search/Memory/AI) | Web: bottom bar / rail ≥900px | Web Fully; Android Missing | Android has Library+Settings only | Rebuild AppRoot nav | P1 |
| Real viewport zoom (25–500%, pointer-centred pinch, −/%/+, fit, reset, pan) | Web: document-space transform, verified at 200%/50% with synthetic pointers | Web Partial (unverified on real touch hardware); Android Missing | No zoom UI on Android | Port viewport + controls | P0 |
| Finger/stylus separation, palm rejection | Web: pen-seen latch + 700 ms window | Unverified | Only synthetic events tested | Test on device | P0 |
| Floating movable/dockable/collapsible toolbar | Web implemented, phone overflow menu | Partial | Customisation limited to order/presets | — | P2 |
| Tools: 7 pens, highlighter, 3 erasers, lasso (move/resize/rotate/copy/paste/duplicate/delete), shapes, text, images | Web implemented and functionally tested | Fully (web) | Tables, stickers, audio not built; none faked | Build or keep listed "Not implemented" | P1 |
| Structured strokes + autosave | Web: IndexedDB, reload verified. Android: journal storage | Fully / Unverified on device | — | — | P0 |
| Library (pin, recent, folders, 9 sorts, 3 views, multi-select, archive, tags, trash) | Web implemented | Fully (web) | Android lacks several sorts/views | Port | P1 |
| PDF workflow | Web: explicitly unsupported; Android: partial | Missing (web) | No PDF import/annotate on web | Add PDF.js import | P1 |
| Contextual AI with context controls | Web: 11 actions, scope picker, "Will send" summary | Partial | Real Claude calls untested; mock only | Test live after consent | P0 |
| Notes Memory with real citations | Web: page-level citations validated; invented ids moved to "not verified" | Partial | Keyword retrieval, no semantic search or region zoom | Embeddings, region coordinates | P1 |
| Accessibility | Labels, reduced motion, focus styles | Unverified | No screen-reader pass | Audit with TalkBack | P1 |
| Low-latency ink (tiles, live layer, journal, writing modes) | Web rebuilt and benchmarked synthetically (docs/PERFORMANCE.md) | Web Fully (synthetic); Android Written, unbuilt | No real-device latency data | Run test J on hardware | P0 |
| Cloud sync, version history | — | Missing | Out of scope for local-first v1 | — | P2 |

Defects found and fixed this round: Memory "Sources retrieved" rendered `[object HTMLDivElement]`; citation chips cut mid-word (now ellipsised).

Verified: synthetic pointer/touch tests for draw, zoom, pan, erase, lasso, persistence; AI/Memory flows against a test-only mock. Not verified: real stylus, phone hardware, live Claude responses, Android compile.
