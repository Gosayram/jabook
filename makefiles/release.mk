# ============================================================================
# Release Commands — copy APKs, build-and-copy, aliases
# ============================================================================

## Release

# VERSION given on the command line (the Makefile itself always sets it from .release-version).
RELEASE_VERSION = $(if $(filter command,$(origin VERSION)),$(VERSION))

.PHONY: release-prepare
release-prepare: ## Move [Unreleased] of CHANGELOG.md to the next version, or VERSION=x.y.z, and set .release-version
	@python3 scripts/release.py prepare $(RELEASE_VERSION)

.PHONY: release
release: ## Check main and push its release tag (VERSION=x.y.z optional); GitHub then builds and publishes prod
	@python3 scripts/release.py tag $(RELEASE_VERSION)

.PHONY: release-4pda
release-4pda: ## Print the 4PDA post made from CHANGELOG.md (VERSION=x.y.z optional)
	@python3 scripts/release.py 4pda $(RELEASE_VERSION)

.PHONY: check-changelog
check-changelog: ## Check CHANGELOG.md (Keep a Changelog); with VERSION=x.y.z also that it is ready to publish
	@python3 -m unittest discover -s scripts -p "test_release.py" 2>&1 | tail -n 1 | grep -qx OK || { echo "❌ scripts/test_release.py failed"; exit 1; }
	@python3 scripts/release.py check $(RELEASE_VERSION)

# 300 commits x 300 characters stays under GitHub's 125 000-character limit for a release text.
.PHONY: release-notes
release-notes: ## Write release-notes.md: the commits since the previous tag
	@PREV=$$(git describe --tags --abbrev=0 HEAD^ 2>/dev/null || true); \
	{ \
		echo "Changes since $${PREV:-the first commit}:"; \
		echo; \
		git log --no-merges -n 300 --format='- %<(300,trunc)%s' $${PREV:+$$PREV..}HEAD | sed 's/ *$$//'; \
	} > release-notes.md
	@echo "✅ release-notes.md: $$(grep -c '^- ' release-notes.md) commits"

.PHONY: copy-apk
copy-apk: ## Copy prod APKs to ~/Downloads/Jabook
	@echo "Copying prod APK files with version $(VERSION)..."
	@mkdir -p $(APK_DEST_DIR)
	@for apk in build/app/outputs/apk/prod/release/*.apk; do \
		if [ -f "$$apk" ]; then \
			abi=$$(basename "$$apk" -release.apk); \
			newname="Jabook_$(VERSION)_$${abi#app-prod-}.apk"; \
			cp -f "$$apk" "$(APK_DEST_DIR)/$$newname" && \
			echo "✅ Copied: $$newname"; \
		fi \
	done
	@echo "✅ Prod APK files copied to $(APK_DEST_DIR)/"

.PHONY: copy-apk-beta
copy-apk-beta: ## Copy beta APKs to ~/Downloads/Jabook
	@echo "Copying beta APK files with version $(VERSION)..."
	@mkdir -p $(APK_DEST_DIR)
	@if [ -f "build/app/outputs/apk/beta/release/app-beta-release.apk" ]; then \
		cp -f "build/app/outputs/apk/beta/release/app-beta-release.apk" "$(APK_DEST_DIR)/Jabook_$(VERSION)_beta.apk" && \
		echo "✅ Copied: Jabook_$(VERSION)_beta.apk"; \
	else \
		for apk in build/app/outputs/apk/beta/release/app-beta-*.apk; do \
			if [ -f "$$apk" ]; then \
				filename=$$(basename "$$apk"); \
				arch=$${filename#app-beta-}; \
				arch=$${arch%.apk}; \
				newname="Jabook_$(VERSION)_beta_$$arch.apk"; \
				cp -f "$$apk" "$(APK_DEST_DIR)/$$newname" && \
				echo "✅ Copied: $$newname"; \
			fi \
		done \
	fi
	@echo "✅ Beta APK files copied to $(APK_DEST_DIR)/"

.PHONY: build-and-copy
build-and-copy: build-signed-apk copy-apk ## Build signed prod APK and copy to Downloads

.PHONY: build-beta-and-copy
build-beta-and-copy: increment-build build-signed-apk-beta copy-apk-beta ## Increment build, build beta APK, copy to Downloads
