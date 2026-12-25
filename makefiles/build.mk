# ============================================================================
# Build Commands — assemble APKs and App Bundles
# ============================================================================

## Build

.PHONY: build-dev
build-dev: ## Build dev debug APK
	@cd android && ./gradlew :app:assembleDevDebug
	@echo "✅ Dev debug APK built at: build/app/outputs/apk/dev/debug"

FLAVOR ?= dev

.PHONY: build-debug
build-debug: ## Build the debug APK of FLAVOR (dev|stage|beta|prod), as the Build Matrix workflow does
	@cd android && ./gradlew :app:assemble$(shell printf '%s' '$(FLAVOR)' | awk '{print toupper(substr($$0,1,1)) substr($$0,2)}')Debug

.PHONY: build-beta
build-beta: ## Build beta release APK
	@cd android && ./gradlew :app:assembleBetaRelease
	@echo "✅ Beta release APK built at: build/app/outputs/apk/beta/release"

.PHONY: build-prod
build-prod: ## Build prod release APK
	@cd android && ./gradlew :app:assembleProdRelease
	@echo "✅ Prod release APK built at: build/app/outputs/apk/prod/release"

.PHONY: build-bundle-prod
build-bundle-prod: ## Build prod App Bundle (AAB)
	@cd android && ./gradlew :app:bundleProdRelease
	@echo "✅ Prod AAB built at: build/app/outputs/bundle/prodRelease"

.PHONY: build-signed-apk
build-signed-apk: use-existing-android-cert ## Build signed prod APKs (split + universal)
	@cd android && ./gradlew :app:assembleProdRelease
	@echo "✅ Signed prod APKs built at: build/app/outputs/apk/prod/release/"

.PHONY: build-signed-apk-beta
build-signed-apk-beta: use-existing-android-cert ## Build signed beta APKs (split + universal)
	@cd android && ./gradlew :app:assembleBetaRelease
	@echo "✅ Signed beta APKs built at: build/app/outputs/apk/beta/release"

## Gradle Wrapper

.PHONY: gradle-wrapper-update
gradle-wrapper-update: ## Update the Gradle wrapper (GRADLE_VERSION=x.y.z), pinning the distribution SHA-256
	@if [ -z "$(GRADLE_VERSION)" ]; then echo "Usage: make gradle-wrapper-update GRADLE_VERSION=x.y.z"; exit 1; fi
	@SHA=$$(curl -fsSL "https://services.gradle.org/distributions/gradle-$(GRADLE_VERSION)-bin.zip.sha256") && cd android && \
	for run in 1 2; do ./gradlew wrapper --gradle-version "$(GRADLE_VERSION)" --distribution-type bin --gradle-distribution-sha256-sum "$$SHA" || exit 1; done
	@echo "✅ Gradle wrapper updated to $(GRADLE_VERSION) (second run refreshes the wrapper jar and scripts)"

## Dependency Verification

# Tasks whose dependencies get checksums; widen it after plugin bumps, e.g.
# make update-gradle-verification VERIFY_TASKS="assembleBetaRelease testBetaDebugUnitTest ktlintCheck detekt"
VERIFY_TASKS ?= :app:generateProtoLite

.PHONY: update-gradle-verification
update-gradle-verification: ## Update gradle/verification-metadata.xml with new dependency checksums
	@echo "Updating gradle verification metadata..."
	@cd android && ./gradlew $(VERIFY_TASKS) -M sha256,pgp --export-keys
	@echo "✅ Verification metadata updated. Review changes before committing."

.PHONY: disable-gradle-verification
disable-gradle-verification: ## Temporarily disable dependency verification (for CI debugging)
	@cd android && ./gradlew :app:assembleDevDebug -F off