---
paths:
  - "**/compose/data/torrent/**"
  - "**/feature/search/rutracker/**"
  - "**/compose/data/remote/**"
  - "**/compose/data/network/**"
---

# Torrent and network

## Torrent (`compose/data/torrent/`)
- libtorrent4j via `TorrentManager`, `TorrentSessionManager`, `TorrentSession`.
- Foreground service: `TorrentDownloadService` (manifest FGS type `dataSync|mediaPlayback`); `TorrentStartWorker` is the fallback when a direct FGS start is blocked; type selection in `TorrentForegroundServiceTypePolicy`.
- Downloads persist across restarts in Room: `TorrentDownloadEntity`; resume data stored as BLOB in `TorrentResumeEntity.resumeData` (crash safety).
- Magnet links: validate with `MagnetUriValidationPolicy` before use; UI lives in `compose/feature/torrent/`.

## Network (`compose/data/network/`, `compose/data/remote/`)
- Retrofit/OkHttp (`compose/di/NetworkModule.kt`); interceptors and policies in `compose/data/network/` (timeouts, mirrors via `MirrorManager`, certificate pinning, DoH).
- Always handle offline state, timeouts and error states (`NetworkMonitor`).

## RuTracker parsing
- Jsoup parser: `compose/data/remote/parser/RutrackerParser.kt` (+ `HtmlSanitizer`, `ParsingValidators`). Always pass `baseUri` to `Jsoup.parse()`; respect the response-size cap.
- Fixtures: `android/app/src/test/resources/fixtures/rutracker/`; tests in `android/app/src/test/kotlin/com/jabook/app/jabook/compose/data/remote/parser/`. Parser changes need a fixture-based test.
- Never log credentials, cookies or session tokens.
