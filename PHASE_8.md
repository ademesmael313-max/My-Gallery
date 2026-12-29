# Phase 8 — People and on-device faces

## Implemented source

- `core`: person/face domain models, cosine grouping, people-query parsing, and bounded face-index
  retry policy.
- `data`: Room v7 `people`, `faces`, `face_corrections`, and `face_index_state` tables with
  `MIGRATION_6_7`; Android Keystore AES-GCM encryption for names, embeddings, and thumbnails;
  visibility-aware People repositories and ANDed people search.
- `app`: ML Kit on-device detection, EXIF-oriented five-point alignment, verified TFLite inference,
  opt-in WorkManager indexing, durable retry state, manual-correction precedence, and logout cleanup.
- `feature`: People tab, searchable people grid, person pages, photo viewer integration, face-circle
  shared transition, rename/delete controls, and manual face reassignment.

The existing Phase 7 `SmartIndexer`/`LibraryWorker` remains charging-based label/OCR indexing.
Face indexing is a separate opt-in worker and does not require a network connection.

## Model boundary

No recognition weights are bundled. The official AuraFace source and its Apache-2.0 license were
inspected, but the model card does not identify the actual training datasets. The app therefore
requires a reviewed TFLite artifact and provenance certificate before inference. See
[FACE_MODEL.md](docs/FACE_MODEL.md). A certificate is not a substitute for legal review.

## Validation performed in this workspace

- Kotlin grammar parsing passed for all changed/new Kotlin files.
- XML parsing and `git diff --check` passed.
- Focused in-memory SQLite checks passed for all 33 People DAO queries, all eight v7 migration
  statements, source/model invalidation, retry timing, visibility filters, and cascade deletion.
- Pure Kotlin tests were added for grouping (including prior and hidden assignments), query parsing,
  retry policy, and embedding codec. These tests remain unrun without a Kotlin/JVM toolchain.

## Validation still required

This workspace has no usable Java/Android SDK/Gradle toolchain or device. Kotlin/Room/KSP/Hilt
compilation, Compose runtime checks, ML Kit/TFLite execution, Keystore behavior, WorkManager process
death recovery, shared-transition behavior, and device acceptance remain unrun. No model inference
or training-data clearance is claimed. The 20,000-photo performance target remains a later gate.
