---
paths:
  - "**/compose/feature/**"
  - "**/compose/designsystem/**"
  - "**/compose/ui/**"
  - "**/tv/**"
---

# Compose UI, adaptive layout, TV

## Adaptive layout
- Derive layout from `WindowSizeClass` (`calculateWindowSizeClass()` in `ComposeMainActivity`, helpers in `compose/core/util/AdaptiveUtils.kt`).
  Width classes: Compact < 600dp, Medium 600–840dp, Expanded ≥ 840dp.
- `AdaptiveUtils.isTablet(windowSizeClass)` is width-class based; do not add device-type checks (screen size in inches, `uiMode` guesses).
- No portrait lock: it is a regression risk on large screens (Android 16+).
- Material 3: respect touch targets and accessibility (content descriptions, contrast). Check animations for jank on mid-range devices.
- Shared components go in `compose/designsystem/`.

## State
- ViewModel exposes immutable UI-state data class via `StateFlow`.
- One-shot events (navigation, snackbars) via `Channel` or `SharedFlow`, never `StateFlow`.
- Strings in resources; `make strings-check` finds hardcoded strings, `make check-l10n` finds l10n duplicates.

## Images
- Coil `ImageLoader` is configured once in `JabookApplication` (memory cache 25% of available memory, disk cache 50 MB). Don't create extra unbounded caches.

## TV (`jabook/tv/`)
- TV entry is Leanback-based (`TvActivity`, `TvBrowseFragment`, `TvPlayerActivity`; `LEANBACK_LAUNCHER` in manifest).
- Remote-first: every action reachable with d-pad, visible focus states.

## Testing
- `make test-player` for player feature tests.
