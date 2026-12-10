---
paths:
  - "android/app/src/**/jabook/audio/**"
---

# Audio subsystem (`jabook/audio/`)

## Service
- `AudioPlayerService` extends `MediaLibraryService`; manifest FGS type `mediaPlayback`.
- Starts lazily on first Play through a `MediaController` connection (`compose/feature/player/controller/AudioPlayerController.kt`).
  Eager warmup from `JabookApplication.onCreate()` was removed on purpose: Android 15+ bans media-FGS auto-start, and the warmup raced with `MediaController`. Do not re-add it.
- Foreground start goes through `ForegroundServiceStartPolicy` (typed `startForeground` on Android 14+); keep its handling of `ForegroundServiceStartNotAllowedException` (caught as `IllegalStateException`).
- Must survive process death (state persistence: `PlayerPersistenceManager`, `CrashSafePositionWriter`, `PeriodicPositionSaver`) and handle audio focus / interruptions.
- Verify start/stop/bind/unbind lifecycle in tests when touching service lifecycle.

## Processing pipeline (`audio/processors/`)
- Chain built by `AudioProcessorFactory.createProcessorChain()` from `AudioProcessingSettings` (defined in `AudioProcessorFactory.kt`).
- `FloatToInt16PcmProcessor` is the chain-head converter; keep processor order deliberate (see `AudioProcessorFactoryChainTest`, `WorstCaseGainStagingTest`).
- Processors run per buffer on the playback thread: fixed-size/reused buffers, no allocations or locks in the hot path, O(1) work per sample where possible.
- Every processor is independently testable; new or changed processor logic needs a unit test in `android/app/src/test/kotlin/com/jabook/app/jabook/audio/processors/`.

## Concurrency
- `AudioPlayerService.mediaItemDispatcher` uses `Dispatchers.IO.limitedParallelism(4)`; elsewhere prefer injected `AppDispatchers` (`compose/core/di/AppDispatchers.kt`).

## Storage
- `audio/data/local/database/AudioDatabase.kt` is a separate Room DB with its own version; migrations in `audio/data/local/database/migration/AudioDatabaseMigrations.kt`, registered in `audio/MediaModule.kt`. Same migration rules as `persistence.md`.

## Testing
- Run `make test-audio` for audio-focused tests; `make test-player` for the player feature.
