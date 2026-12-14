# ============================================================================
# Version Management — show, update, increment build numbers
# ============================================================================

## Version

.PHONY: version
version: ## Show current version from .release-version
	@echo "Current version: $(VERSION)"
	@echo "Full version (with build): $(FULL_VERSION)"

.PHONY: increment-build
increment-build: ## Increment build number in .release-version
	@bash scripts/increment-build.sh

.PHONY: update-version
update-version: ## Set the app version in .release-version, keeping the build number (NEW_VERSION=x.y.z)
	@echo "$(NEW_VERSION)" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$$' || { echo "Usage: make update-version NEW_VERSION=x.y.z"; exit 1; }
	@BUILD=$$(cut -d+ -s -f2 .release-version); \
	echo "$(NEW_VERSION)+$${BUILD:-1}" > .release-version; \
	echo "✅ .release-version: $$(cat .release-version)"
