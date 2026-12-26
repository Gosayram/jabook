# ============================================================================
# Development Commands — clean, compile, format, lint, test
# ============================================================================

## Development

.PHONY: clean
clean: ## Clean build artifacts
	@echo "Cleaning Android build artifacts..."
	@cd android && ./gradlew clean
	@rm -rf android/build android/app/build build/app
	@echo "✅ Cleaned build artifacts"

.PHONY: compile
compile: ## Compile Kotlin code for beta and prod debug (syntax check)
	@echo "Compiling Kotlin code (beta, prod)..."
	@(cd android && rm -rf app/build/generated/room-schemas && ./gradlew :app:compileBetaDebugKotlin --no-daemon --no-parallel 2>&1); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -ne 0 ]; then \
		echo "❌ Kotlin compilation failed on beta with exit code $$EXIT_CODE"; \
		exit $$EXIT_CODE; \
	fi; \
	(cd android && rm -rf app/build/generated/room-schemas && ./gradlew :app:compileProdDebugKotlin --no-daemon --no-parallel 2>&1); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Kotlin compilation successful (beta, prod)"; \
	else \
		echo "❌ Kotlin compilation failed with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: compile-tests
compile-tests: ## Compile unit tests for beta and prod debug without running them
	@cd android && ./gradlew :app:compileBetaDebugUnitTestKotlin :app:compileProdDebugUnitTestKotlin --no-daemon
	@echo "✅ Unit tests compile (beta, prod)"

.PHONY: compile-dev
compile-dev: ## Compile dev flavor only
	@cd android && ./gradlew :app:compileDevDebugKotlin --no-daemon
	@echo "✅ Dev flavor compiled"

.PHONY: compile-beta
compile-beta: ## Compile beta flavor only
	@cd android && ./gradlew :app:compileBetaDebugKotlin --no-daemon
	@echo "✅ Beta flavor compiled"

.PHONY: compile-prod
compile-prod: ## Compile prod flavor only
	@cd android && ./gradlew :app:compileProdDebugKotlin --no-daemon
	@echo "✅ Prod flavor compiled"

.PHONY: fmt-kotlin
fmt-kotlin: ## Format Kotlin code (ktlint + detekt auto-correct) + regenerate verification metadata
	@echo "Formatting Kotlin code with ktlint + detekt..."
	@(cd android && ./gradlew :app:ktlintFormat :app:detektMain --no-daemon); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Kotlin code formatted successfully (ktlint + detekt)"; \
	else \
		echo "❌ Kotlin formatting failed with exit code $$EXIT_CODE"; \
		exit $$EXIT_CODE; \
	fi; \
	VERIFICATION_FILE="android/gradle/verification-metadata.xml"; \
	BEFORE_HASH=$$(shasum -a 256 "$$VERIFICATION_FILE" 2>/dev/null | cut -d' ' -f1 || echo ""); \
	echo "Checking dependency verification metadata..."; \
	(cd android && ./gradlew --write-verification-metadata sha256 help --no-daemon 2>&1 > /dev/null); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		AFTER_HASH=$$(shasum -a 256 "$$VERIFICATION_FILE" 2>/dev/null | cut -d' ' -f1 || echo ""); \
		if [ "$$BEFORE_HASH" = "$$AFTER_HASH" ] && [ -n "$$BEFORE_HASH" ]; then \
			echo "⏭️  Dependency verification metadata unchanged (skip)"; \
		else \
			echo "✅ Dependency verification metadata regenerated"; \
		fi; \
	else \
		echo "⚠️  Dependency verification metadata regeneration failed (non-fatal)"; \
	fi

.PHONY: refresh-verification-metadata
refresh-verification-metadata: ## Regenerate Gradle dependency verification metadata (sha256)
	@echo "Regenerating dependency verification metadata (sha256)..."
	@VERIFICATION_FILE="android/gradle/verification-metadata.xml"; \
	BEFORE_HASH=$$(shasum -a 256 "$$VERIFICATION_FILE" 2>/dev/null | cut -d' ' -f1 || echo ""); \
	(cd android && ./gradlew --write-verification-metadata sha256 help --no-daemon); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -ne 0 ]; then \
		echo "❌ Failed to regenerate verification metadata (exit $$EXIT_CODE)"; \
		exit $$EXIT_CODE; \
	fi; \
	AFTER_HASH=$$(shasum -a 256 "$$VERIFICATION_FILE" 2>/dev/null | cut -d' ' -f1 || echo ""); \
	if [ "$$BEFORE_HASH" = "$$AFTER_HASH" ] && [ -n "$$BEFORE_HASH" ]; then \
		echo "⏭️  verification-metadata.xml unchanged"; \
	else \
		echo "✅ verification-metadata.xml regenerated"; \
	fi

.PHONY: update-logging-baseline
update-logging-baseline: ## Update logging direct‑usage baseline file
	@echo "Generating logging direct‑usage baseline..."
	@if command -v rg >/dev/null 2>&1; then \
		rg -n "android\\.util\\.Log\\." android/app/src/main/kotlin \
			--glob '!**/util/LogUtils.kt' \
			--glob '!**/compose/core/logger/AndroidLogger.kt' \
			| cut -d: -f1 | sort -u > scripts/logging-direct-usage-baseline.txt; \
	else \
		grep -R -n -E "android\\.util\\.Log\\." android/app/src/main/kotlin \
			--exclude='LogUtils.kt' \
			--exclude='AndroidLogger.kt' \
			| cut -d: -f1 | sort -u > scripts/logging-direct-usage-baseline.txt; \
	fi
	@echo "✅ Baseline updated: scripts/logging-direct-usage-baseline.txt"

.PHONY: lint-kotlin
lint-kotlin: audit-main-thread-queries ## Lint Kotlin code (ktlint + detekt + dependency verification + repo guards)
	@echo "Checking coroutine test discipline (no Thread.sleep in unit tests)..."
	@if grep -R -n -E "Thread\\.sleep\\(" android/app/src/test/kotlin; then \
		echo "❌ Found Thread.sleep(...) in unit tests. Use runTest + advanceTimeBy/advanceUntilIdle instead."; \
		exit 1; \
	fi
	@echo "Verifying dependency checksums against verification-metadata.xml..."
	@(cd android && ./gradlew --dependency-verification=strict help --no-daemon) || { \
		echo "❌ Dependency verification failed: an artifact does not match verification-metadata.xml."; \
		echo "   Never auto-regenerate here — that would accept a tampered artifact. Inspect"; \
		echo "   android/build/reports/dependency-verification/*; for a deliberate dependency change"; \
		echo "   run 'make refresh-verification-metadata' and review the diff before committing."; \
		exit 1; \
	}
	@echo "Linting Kotlin code with ktlint + detekt..."
	@(cd android && ./gradlew :app:ktlintCheck :app:detektMain --no-daemon) || { \
		echo "❌ Kotlin linting failed. Run 'make fmt-kotlin' to auto-fix issues"; \
		exit 1; \
	}
	@for guard in $(LINT_GUARDS); do \
		./scripts/$$guard.sh || { echo "❌ $$guard failed"; exit 1; }; \
	done
	@echo "✅ Kotlin linting passed (ktlint + detekt + dependency verification + $(words $(LINT_GUARDS)) repo guards)"

# Repo guards run by lint-kotlin, in order (scripts/<name>.sh).
LINT_GUARDS := check-i18n-keys check-logging-guard check-backup-rules check-deterministic-build check-module-graph \
	check-plugin-version-lock check-receiver-export-guard check-edge-to-edge check-no-entity-in-presentation

.PHONY: check-i18n-keys
check-i18n-keys: ## Verify base values keys are present in values-ru
	@./scripts/check-i18n-keys.sh

.PHONY: audit-main-thread-queries
audit-main-thread-queries: ## Forbid Room allowMainThreadQueries in app sources and tests
	@./scripts/check-no-main-thread-room-queries.sh

.PHONY: check-docs
check-docs: ## Verify README/AGENTS/.kotlin-version match code versions (DB + Kotlin)
	@./scripts/check-docs.sh

.PHONY: ktlint-strace
ktlint-strace: ## Run ktlint format with stacktrace (debug formatting issues)
	@(cd android && ./gradlew :app:runKtlintFormatOverMainSourceSet --no-daemon --stacktrace); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Kotlin code formatted successfully"; \
	else \
		echo "❌ Kotlin formatting failed with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: detekt
detekt: ## Run detekt static analysis
	@echo "Running detekt static analysis..."
	@(cd android && ./gradlew :app:detektMain --no-daemon); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Detekt analysis passed"; \
	else \
		echo "❌ Detekt analysis failed with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: hilt-graph-check
hilt-graph-check: ## Validate Hilt dependency graph for beta/prod debug variants
	@echo "Validating Hilt dependency graph..."
	@(cd android && ./gradlew :app:hiltAggregateDepsBetaDebug :app:hiltAggregateDepsProdDebug --no-daemon --no-configuration-cache); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Hilt graph validation passed"; \
	else \
		echo "❌ Hilt graph validation failed with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: test-fast
test-fast: ## Run FAST unit tests only (excludes Robolectric/SlowTest, ~1 min)
	@echo "Running FAST unit tests (excluding @SlowTest, beta flavor)..."
	@(cd android && ./gradlew :app:testBetaDebugUnitTest -Ptest.fast=true); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Fast unit tests passed"; \
	else \
		echo "❌ Fast unit tests failed with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: test-slow
test-slow: ## Run SLOW unit tests only (Robolectric/@SlowTest only, ~3-4 min)
	@echo "Running SLOW unit tests (Robolectric/@SlowTest only, beta flavor)..."
	@(cd android && ./gradlew :app:testBetaDebugUnitTest \
		--tests "com.jabook.app.jabook.audio.*" \
		--tests "com.jabook.app.jabook.compose.data.local.*" \
		--tests "com.jabook.app.jabook.compose.data.auth.*" \
		--tests "com.jabook.app.jabook.compose.data.backup.*" \
		--tests "com.jabook.app.jabook.compose.data.permissions.*" \
		--tests "com.jabook.app.jabook.compose.feature.topic.*" \
		--tests "com.jabook.app.jabook.compose.feature.torrent.*" \
		--tests "com.jabook.app.jabook.widget.*"); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Slow unit tests passed"; \
	else \
		echo "❌ Slow unit tests failed with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: test
test: ## Run ALL unit tests (developer profile: beta flavor only, ~5 min)
	@echo "Running ALL unit tests (developer profile, beta flavor only)..."
	@(cd android && ./gradlew :app:testBetaDebugUnitTest); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Unit tests passed (developer profile)"; \
	else \
		echo "❌ Unit tests failed (developer profile) with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

# Test tasks run by test-strict; the prod release passes only the prod one (main already ran both in PR Check).
TEST_TASKS ?= :app:testBetaDebugUnitTest :app:testProdDebugUnitTest

.PHONY: test-strict
test-strict: ## Run unit tests (TEST_TASKS, default beta and prod), one flavor at a time (CI profile)
	@echo "Running strict unit tests ($(TEST_TASKS), one at a time, started tests logged)..."
	@# --max-workers=1 also capped Robolectric to one test JVM: the beta suite alone ran past the 20-min test timeout on CI.
	@# test.logStarted names the test that was running if the timeout still hits.
	@# test.failFast=false: CI reports every failing test in one run instead of stopping at the first.
	@(cd android && ./gradlew $(TEST_TASKS) \
		--no-parallel --continue -Ptest.logStarted=true -Ptest.failFast=false); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Strict unit tests passed"; \
	else \
		echo "❌ Strict unit tests failed with exit code $$EXIT_CODE"; \
		python3 scripts/report-failed-tests.py build/app/test-results; \
	fi; \
	exit $$EXIT_CODE

.PHONY: test-ci
test-ci: test-strict ## CI unit test profile (alias of test-strict)

.PHONY: test-one
test-one: ## Run unit tests matching TEST (space-separated Gradle --tests patterns, beta), e.g. make test-one TEST='*QuoteParsingTest'
	@if [ -z "$(TEST)" ]; then echo "Usage: make test-one TEST='<Gradle --tests pattern> ...'"; exit 1; fi
	@cd android && ./gradlew :app:testBetaDebugUnitTest $(foreach t,$(TEST),--tests '$(t)') -Ptest.logStarted=true $(GRADLE_ARGS)

.PHONY: test-audio
test-audio: ## Run audio and torrent download unit tests (beta flavor)
	@echo "Running audio-focused unit tests (beta flavor)..."
	@(cd android && ./gradlew :app:testBetaDebugUnitTest \
		--tests "com.jabook.app.jabook.audio.*" \
		--tests "com.jabook.app.jabook.audio.*.*" \
		--tests "com.jabook.app.jabook.compose.data.torrent.*"); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Audio-focused unit tests passed"; \
	else \
		echo "❌ Audio-focused unit tests failed with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: test-storage
test-storage: ## Run storage/data-layer unit tests (beta flavor)
	@echo "Running storage-focused unit tests (beta flavor)..."
	@(cd android && ./gradlew :app:testBetaDebugUnitTest \
		--tests "com.jabook.app.jabook.compose.data.local.*" \
		--tests "com.jabook.app.jabook.compose.data.local.*.*" \
		--tests "com.jabook.app.jabook.compose.data.repository.*" \
		--tests "com.jabook.app.jabook.compose.data.local.migration.*"); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Storage-focused unit tests passed"; \
	else \
		echo "❌ Storage-focused unit tests failed with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: test-player
test-player: ## Run player feature unit tests (beta flavor)
	@echo "Running player-focused unit tests (beta flavor)..."
	@(cd android && ./gradlew :app:testBetaDebugUnitTest \
		--tests "com.jabook.app.jabook.compose.feature.player.*" \
		--tests "com.jabook.app.jabook.compose.feature.player.*.*" \
		--tests "com.jabook.app.jabook.audio.*"); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Player-focused unit tests passed"; \
	else \
		echo "❌ Player-focused unit tests failed with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: test-coverage
test-coverage: ## Generate test coverage report (JaCoCo, both flavors for full coverage)
	@(cd android && ./gradlew :app:testBetaDebugUnitTest :app:testProdDebugUnitTest :app:jacocoTestReport); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Test coverage report generated at build/app/reports/jacoco/jacocoTestReport/html/index.html"; \
	else \
		echo "❌ Test coverage report generation failed with exit code $$EXIT_CODE"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: test-coverage-verify
test-coverage-verify: test-coverage ## Verify test coverage ≥ ratchet floor (see jacocoCoverageVerification)
	@echo "Verifying test coverage meets the ratchet floor..."
	@(cd android && ./gradlew :app:jacocoCoverageVerification); \
	EXIT_CODE=$$?; \
	if [ $$EXIT_CODE -eq 0 ]; then \
		echo "✅ Test coverage meets the ratchet floor"; \
	else \
		echo "❌ Test coverage dropped below the ratchet floor"; \
	fi; \
	exit $$EXIT_CODE

.PHONY: warnings
warnings: ## Count compiler warnings
	@cd android && ./gradlew :app:compileDevDebugKotlin --no-daemon 2>&1 | grep "^w:" | wc -l | xargs -I{} echo "Found {} warnings"

.PHONY: audit-dispatchers
audit-dispatchers: ## Audit hardcoded Dispatchers usage (should use injectable AppDispatchers)
	@echo "Auditing hardcoded Dispatchers.* usage..."
	@if command -v rg >/dev/null 2>&1; then \
		COUNT=$$(rg -c "Dispatchers\.(IO|Default|Main|Unconfined)" android/app/src/main/kotlin 2>/dev/null | awk -F: '{sum+=$$2} END {print sum}'); \
		if [ -n "$$COUNT" ] && [ "$$COUNT" -gt 0 ]; then \
			echo "⚠️  Found $$COUNT hardcoded Dispatchers.* usages. Use injectable AppDispatchers instead."; \
			echo ""; \
			echo "Top files by usage:"; \
			rg -c "Dispatchers\.(IO|Default|Main|Unconfined)" android/app/src/main/kotlin 2>/dev/null | sort -t: -k2 -rn | head -10; \
			echo ""; \
			echo "Run 'make audit-dispatchers-verbose' for full list."; \
		else \
			echo "✅ No hardcoded Dispatchers found."; \
		fi; \
	else \
		COUNT=$$(grep -r -E "Dispatchers\.(IO|Default|Main|Unconfined)" android/app/src/main/kotlin 2>/dev/null | wc -l | tr -d ' '); \
		if [ "$$COUNT" -gt 0 ]; then \
			echo "⚠️  Found $$COUNT hardcoded Dispatchers.* usages. Use injectable AppDispatchers instead."; \
		else \
			echo "✅ No hardcoded Dispatchers found."; \
		fi; \
	fi

.PHONY: audit-dispatchers-verbose
audit-dispatchers-verbose: ## Show all hardcoded Dispatchers usage with line numbers
	@echo "All hardcoded Dispatchers.* usages:"
	@if command -v rg >/dev/null 2>&1; then \
		rg -n "Dispatchers\.(IO|Default|Main|Unconfined)" android/app/src/main/kotlin; \
	else \
		grep -r -n -E "Dispatchers\.(IO|Default|Main|Unconfined)" android/app/src/main/kotlin; \
	fi
