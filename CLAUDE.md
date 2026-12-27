# JaBook Android — Agent Guidelines

Source of truth for AI coding agents. `AGENTS.md` is a symlink to this file.
Topic details live in `.claude/rules/*.md` (loaded by path); each topic below keeps a short digest for agents that only read this file.

## Project Structure

Makefile at repo root (includes `makefiles/*.mk`); Gradle project in `android/`.
Source root: `android/app/src/main/kotlin/com/jabook/app/jabook/`

```
jabook/
├── JabookApplication.kt   # @HiltAndroidApp; Coil ImageLoader setup, periodic indexing
├── audio/                 # Media3 playback: AudioPlayerService, processors/, own Room DB (data/local/database/)
├── compose/
│   ├── ComposeMainActivity.kt, JabookApp.kt
│   ├── core/              # shared utils; core/di/AppDispatchers.kt, core/util/AdaptiveUtils.kt
│   ├── data/              # local/ (Room + migration/), preferences/ (Proto DataStore),
│   │                      # torrent/ (libtorrent4j, TorrentDownloadService), remote/ (RuTracker API + Jsoup parser),
│   │                      # auth/, network/, repository/, worker/, ...
│   ├── designsystem/      # shared Compose components
│   ├── di/                # Hilt modules
│   ├── domain/            # use cases, models
│   ├── feature/           # screens: library, player, search, settings, torrent, ...
│   ├── navigation/, infrastructure/, receiver/, ui/, util/
├── core/, crash/, data/, ui/, util/, utils/, widget/
└── tv/                    # Leanback TV activities/fragments
```

Other: `android/app/src/main/proto/` (proto source), `android/app/schemas/` (exported Room schemas),
`android/app/src/test/kotlin/` (unit tests, mirrors main packages), `android/app/src/test/resources/fixtures/rutracker/` (parser fixtures),
`android/macrobenchmark/`.

## Architecture

```
UI (Compose) → ViewModel (StateFlow UI state) → Use case → Repository → Room / DataStore / Network / Torrent / FS
```

- DI: Hilt + KSP, constructor injection (`@Inject`), `@AndroidEntryPoint` for Android components. Find bindings via `@Module`/`@InstallIn` in `compose/di/`.
- Avoid constructor cycles; use `Provider<T>`/`Lazy<T>` or `@AssistedInject` where needed.
- Keep layers separate: no UI, network and storage in the same class.

## Workflow (use `make` from repo root)

Prefer `make` over raw Gradle. `make help` lists all targets.

```bash
make dev                  # fmt-kotlin → compile-dev → install-dev
make beta                 # fmt-kotlin → compile-beta → install-beta
make lint                 # clean → fmt-kotlin → compile
make lint-kotlin          # ktlint + detekt check (no auto-fix)
make fmt-kotlin           # ktlint format + detekt auto-correct
make check                # alias of check-all: lint-kotlin + check-docs + compile + hilt-graph-check
make check-all-with-tests # check-all + CI-grade tests
make test                 # all unit tests, beta debug (~5 min)
make test-fast            # excludes @SlowTest
make test-all             # CI-grade suite (test-ci)
make test-coverage-verify # JaCoCo ratchet: fails if coverage drops (floor in build.gradle.kts)
make build-dev | build-beta | build-prod
```

`make check-docs` fails if `README.md` does not mention the current DB schema version and Kotlin version — update README when bumping either.

## Testing

- Unit tests in `android/app/src/test/kotlin/`, same package as the code under test; class name `<Tested>Test`.
- Libraries: JUnit 4, Truth, Kotest (few files), Mockito + mockito-kotlin.
- Coverage gate: ratchet floor (currently 13% instructions; `minimum` in `jacocoCoverageVerification`, via `make test-coverage-verify`). Raise it when coverage grows; never lower it.
- `make lint-kotlin` rejects `Thread.sleep(` in unit tests; `make audit-main-thread-queries` forbids Room `allowMainThreadQueries`.
- New logic in `audio/processors/` always needs a unit test.

## Code Style

- Kotlin version: `kotlin` in `android/gradle/libs.versions.toml` (also `.kotlin-version`).
- Formatting/static analysis: ktlint + detekt (`make fmt-kotlin`); don't add new warnings.
- Strict null safety; avoid `!!` unless the invariant is obvious.
- Coroutines: `viewModelScope` in ViewModels; inject `AppDispatchers` instead of hardcoding `Dispatchers.*` (`make audit-dispatchers` reports hardcoded use).
- Naming: interfaces without prefix/suffix (`Repository`), implementations `Impl` suffix, constants `UPPER_SNAKE_CASE`, functions/vars `camelCase`.
- KDoc for public APIs; `//` comments only for non-obvious logic.
- Import order: `kotlin.*`, `java.*`, `android.*`, `androidx.*`, third-party, `com.jabook.app.jabook.*`.

## Build Flavors & Versioning

- Flavors: `dev`, `stage`, `beta`, `prod`; `applicationIdSuffix` `.dev`, `.stage`, `.beta`, none for prod.
- Flavor resources in `android/app/src/{flavor}/res/`; test resource/manifest changes across flavors.
- SDK: minSdk 30 (Android 11), targetSdk 37, compileSdk 37.2.
- App version: `.release-version` (`x.y.z+build`; the build is the versionCode and stays ≥ 5000, or 1.2.x users cannot update); `make version`, `make increment-build`, `make update-version NEW_VERSION=x.y.z` (keeps the build number).
- Signed beta for testers: `make build-beta-and-copy` (bumps the build number, commits and pushes it, copies the APKs to `~/Downloads/Jabook/`).
- Prod release: lines under `[Unreleased]` in `CHANGELOG.md` → `make release-prepare [VERSION=x.y.z]` (default: next after the latest tag) → merge to `main`, green PR Check → `make release` checks everything and pushes the tag `x.y.z`, which starts `prod-release.yml` (builds, verifies signature/package/version, publishes). Never push such a tag by hand. A tag `x.y.z-beta` runs the beta pipeline (`ci.yml`). Local signed prod APKs: `make build-and-copy`.
- `CHANGELOG.md` is written by hand, never generated: Keep a Changelog headings plus `Known issues`, one-line Russian items `- lowercase start;` in user words. The GitHub release and the 4PDA post (`make release-4pda`) are made from it; `make check-changelog` runs in PR Check.
- Every new beta gets a new patch version, never a rebuild of a published one: set `x.y.(z+1)+build` in `.release-version` first. Published so far: 1.3.0, 1.3.1; 1.3.2 built 13.12.2026, 1.3.3 built 14.12.2026, 1.3.4 and 1.3.5 built 26.12.2026. Release notes compare with the previous published version.

## Release Notes for 4PDA ("описание для 4pda")

For a prod release use `make release-4pda`; the rules below are for betas.
Asked for "описание X.Y.Z по сравнению с A.B.C": the 4PDA release post in Russian, plain text (the poster pastes it
into the form's fields and a spoiler; no BBCode), in one copyable code block. Reference: the 1.3.0 beta post.
- Range: `git log <tag A.B.C>..<commit of the X.Y.Z version bump>`; user-visible changes only, no hashes, file or class names.
- Header lines (form fields):
  - `Тип: Beta` (or `Release`)
  - `Версия: X.Y.Z`
  - `Краткое описание: от DD.MM.YYYY из закрытого канала в тг (Android 11+)` — the build date, minSdk from CLAUDE.md.
- Spoiler body, in this order, empty blocks dropped, a blank line between blocks:
  - `фичи:` — new features.
  - `исправлено (из багов A.B.C):` — bugs listed in the previous post's `баги:` that are now fixed.
  - `также исправлено:` — other fixes.
  - `баги:` — known open issues (carry over the still-open ones from the previous post).
- Every item: `- ` + lowercase start + `;` at the end, one line, user words (what changed, not how); a feature may
  list its parts after a colon or in parentheses, like "таймер сна: остановка в заданное время, конец главы, ...".
- After the spoiler: a second spoiler `Скриншоты` (the poster attaches them) and the APK names to attach:
  `Jabook_X.Y.Z_beta_{arm64-v8a,armeabi-v7a,universal,x86,x86_64}-release.apk` from `~/Downloads/Jabook/`.
- Facts must match the commits; no colours or emoji.

## Critical Gotchas (digest — details in `.claude/rules/`)

**Audio** (`audio.md`)
- `AudioPlayerService` (`MediaLibraryService`, FGS type `mediaPlayback`) starts lazily on first Play via `MediaController`. The eager warmup in `JabookApplication` was removed on purpose (Android 15+ media-FGS auto-start ban) — do not re-add it.
- `audio/processors/` runs on the playback thread: no per-buffer allocations; chain is built in `AudioProcessorFactory` from `AudioProcessingSettings`.

**Persistence** (`persistence.md`)
- Room DB version is `JABOOK_DB_VERSION` in `compose/data/local/JabookDatabase.kt`. Any entity change: bump it, add `MigrationXToY.kt` in `compose/data/local/migration/`, add it to `configuredMigrations` in `compose/di/DatabaseModule.kt`, commit the exported schema in `android/app/schemas/`.
- Proto DataStore source is `android/app/src/main/proto/`; never remove/renumber fields. Generated code (`generateProtoLite` → `android/app/build/generated/source/proto/main/java/`) must not be edited.

**UI** (`compose-ui.md`)
- Adaptive layout from `WindowSizeClass` (helpers in `compose/core/util/AdaptiveUtils.kt`); no portrait lock or device-type heuristics.
- UI state = immutable data class in `StateFlow`; one-shot events via `Channel`/`SharedFlow`, never `StateFlow`.

**Torrent / Network** (`torrent-network.md`)
- Downloads: libtorrent4j via `TorrentManager`/`TorrentSessionManager`, foreground `TorrentDownloadService`; state and resume data (BLOB) persist in Room.
- RuTracker HTML is parsed with Jsoup in `compose/data/remote/parser/`; parser changes need fixture-based tests in `fixtures/rutracker/`.

## Security & Permissions

- Request runtime permissions only from a user action, with rationale and graceful denial handling; never on startup.
- `MANAGE_EXTERNAL_STORAGE`: only where core functionality requires it; always keep the SAF fallback when denied.
- Credentials: `compose/data/auth/SecureCredentialStorage.kt` (DataStore + Tink). Never log tokens, passwords, or PII.
- Deep links: `ComposeMainActivity.handleIntent()` handles `magnet:` (torrent) and `jabook://` (navigation). Validate every URI (see `MagnetUriValidationPolicy`); reject and log malformed ones.
- Validate file paths/URIs from outside to prevent traversal.

## Definition of Done

- Layer boundaries respected.
- Permissions only on user intent, with denial fallback.
- Errors logged with technical context, no sensitive data.
- No regression in startup / first-play latency or ANR risk; update `android/app/src/main/baseline-prof.txt` after critical-path changes.
- Unit tests for new/changed logic; coverage does not drop below the ratchet floor.
- `make check` passes without new ktlint/detekt warnings.
- Manually verified on minSdk (Android 11) and targetSdk; compact/medium/expanded widths; TV if touched.
- Critical flows still work: playback, torrent download, deep links.

## Rule Files

- `.claude/rules/audio.md` — playback service, processors, FGS, performance
- `.claude/rules/persistence.md` — Room migrations, Proto DataStore, storage migration checklist
- `.claude/rules/compose-ui.md` — adaptive layout, state/events, TV
- `.claude/rules/torrent-network.md` — libtorrent4j, network, RuTracker parser
