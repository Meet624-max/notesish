# Architecture

## Why core/ai are pure JVM
All logic that decides whether notes are safe (storage, recovery, undo, search, AI prompts) lives in modules
that compile and test without Android, so it could be verified here. `:app` is a thin shell around it.

## Ink pipeline
MotionEvent (incl. historical samples) -> `StrokeBuilder` (1-Euro filter, pressure smoothing, short linear
prediction that is discarded on pen-up) -> `StrokeGeometry` (one filled outline polygon per stroke, so
translucent ink never double-blends) -> `InkCanvasView`: cached page bitmap + live-stroke overlay; committed
strokes re-render only their dirty rectangle. Brush profiles map pressure/tilt to width and alpha; the highlighter
uses multiply blending. Latency shown in the optional overlay is event-to-draw only and excludes display scan-out.

## Elements and editing
Immutable elements (stroke, shape, text, image) + an operation journal (Add/Remove/Transform/SetLocked/SetTemplate).
`PageEditor` wraps ops in commands for grouped undo/redo and reports dirty rects.

## Storage (crash-safe by construction)
```
library/entries/{id}.entry                  library metadata (title, tags, pins, times)
library/books/{id}/manifest.bin(+.bak)      page order, bookmarks, defaults
library/books/{id}/pages/{pid}.{epoch}.page snapshot
library/books/{id}/pages/{pid}.{epoch}.jrnl append-only journal since that snapshot
library/books/{id}/pages/{pid}.txt          typed-text sidecar for search
```
- Every file is CRC32-framed; writes are tmp + fsync + atomic rename.
- Each edit is journalled immediately; a checkpoint writes a new snapshot at epoch+1 and only then retires the old
  pair, so a crash mid-checkpoint can never apply an edit twice or lose one.
- A torn journal tail is dropped; a corrupt snapshot falls back to the previous epoch; a lost manifest is rebuilt from page files.
- Export/backup are zip archives (`.ndnb`), zip-slip safe; restore always creates new notebooks and never overwrites.

## Library
Natural-order name sort, folders first, all sort keys with both directions. Rename keeps creation time.
Trash keeps items 30 days. Search is an in-memory inverted index with prefix match and Latin accent folding that
preserves Devanagari. It indexes titles, tags, folders and typed text only (not handwriting or PDFs yet).

## AI
`PromptBuilder` wraps notes as numbered `<source id="S1">` blocks and neutralises injection attempts inside them.
`CitationValidator` strips any `[S#]` the model invented and labels each paragraph as from-notes, general
knowledge, unverified or an unsupported claim about the notes. `CostEstimator` uses only prices the user typed.
`ClaudeProvider` enforces https (loopback excepted), sends the key only in `x-api-key`, and maps errors to
user-readable categories.

## Known design deviations from the master prompt
- File-based store instead of Room + FTS: simpler to verify offline; swap behind `NotebookStore` later if needed.
- One page visible at a time (no continuous scroll yet).
- Scribble-to-erase is off by default (false positives on dense handwriting).
- Circle-to-lasso is not a separate gesture; the lasso tool covers selection.
