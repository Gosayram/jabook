# ============================================================================
# Utility Scripts — changelog, copyright, l10n, strings, report
# ============================================================================

## Utility (hack/)

.PHONY: changelog
changelog: ## Generate CHANGELOG.md from git history (git-cliff, falls back to hack script)
	@if command -v git-cliff >/dev/null 2>&1; then \
		echo "🔄 Generating CHANGELOG.md via git-cliff (cliff.toml)..."; \
		git-cliff --config cliff.toml --output CHANGELOG.md; \
	else \
		echo "🔄 git-cliff not found, falling back to hack/generate-changelog.sh..."; \
		bash hack/generate-changelog.sh; \
	fi
	@echo "✅ CHANGELOG.md generated"

.PHONY: module-graph
module-graph: ## Generate module dependency graph (dot)
	@./scripts/generate-module-graph.sh

.PHONY: check-module-graph
check-module-graph: ## Verify module dependency graph baseline is up to date
	@./scripts/check-module-graph.sh

.PHONY: check-todos
check-todos: ## Count and list TODO/FIXME/HACK/XXX comments in Kotlin sources
	@echo "$(BOLD)TODO / FIXME / HACK / XXX Inventory$(RESET)"
	@echo "$(DIM)========================================$(RESET)"
	@echo ""
	@COUNT=$$(grep -rn "TODO\|FIXME\|HACK\|XXX" android/app/src/main --include="*.kt" \
		| grep -v "//.*noinspection" | wc -l | tr -d ' '); \
	echo "  $(YELLOW)$$COUNT$(RESET) occurrences found in Kotlin sources"; \
	echo ""; \
	echo "$(BOLD)Breakdown by tag:$(RESET)"; \
	for TAG in TODO FIXME HACK XXX; do \
		C=$$(grep -rn "$$TAG" android/app/src/main --include="*.kt" \
			| grep -v "//.*noinspection" | grep -c "$$TAG" || true); \
		echo "  $$TAG: $$C"; \
	done; \
	echo ""; \
	echo "$(BOLD)Detail:$(RESET)"; \
	grep -rn "TODO\|FIXME\|HACK\|XXX" android/app/src/main --include="*.kt" \
		| grep -v "//.*noinspection" || true
	@echo ""

.PHONY: check-copyright
check-copyright: ## Check copyright headers in source files
	@echo "Checking copyright headers..."
	@bash hack/check-copyright.sh

.PHONY: update-copyright
update-copyright: ## Update copyright headers
	@echo "Updating copyright headers..."
	@bash hack/update-copyright.sh
	@echo "✅ Copyright headers updated"

.PHONY: add-copyright
add-copyright: ## Add missing copyright headers
	@echo "Adding missing copyright headers..."
	@bash hack/add-copyright.sh
	@echo "✅ Copyright headers added"

## Localization

# scripts/.venv when present (pip install -r scripts/requirements.txt), else system python3
PYTHON ?= $(if $(wildcard scripts/.venv/bin/python3),scripts/.venv/bin/python3,python3)

.PHONY: check-l10n
check-l10n: ## Check for l10n duplicates
	@echo "Checking for l10n duplicates..."
	@bash hack/check-l10n-duplicates.sh

.PHONY: clean-l10n
clean-l10n: ## Clean l10n duplicates (auto-removes, keeps first occurrence)
	@echo "Cleaning l10n duplicates..."
	@bash hack/check-l10n-duplicates.sh || echo "✅ Duplicates cleaned automatically"

.PHONY: fmt-l10n
fmt-l10n: clean-l10n ## Format localization files (cleanup duplicates)

.PHONY: strings
strings: ## Migrate hardcoded strings to resources
	@echo "🔄 Migrating hardcoded strings to resources..."
	@$(PYTHON) scripts/migrate_strings.py android
	@echo ""
	@echo "⚠️  Don't forget to run 'make clean-l10n' to remove any duplicates!"

.PHONY: strings-check
strings-check: ## Dry-run string migration (no changes)
	@echo "🔍 DRY RUN - Checking hardcoded strings..."
	@$(PYTHON) scripts/migrate_strings.py android --dry-run

## Reports

.PHONY: report
report: ## Analyze startup_profile.log and generate debug report
	@if [ ! -f "startup_profile.log" ]; then \
		echo "❌ Error: startup_profile.log not found"; \
		echo "Run 'make run-beta-debug' first to generate the log"; \
		exit 1; \
	fi
	@echo "📊 Analyzing startup_profile.log..."
	@python3 scripts/analyze_startup_log.py startup_profile.log --output .debug-report-docs.md
	@echo "✅ Debug report saved to .debug-report-docs.md"

## Library Sources Sync

.PHONY: sync-lib-sources
sync-lib-sources: ## Sync test_results/source_codes/jabook_libs_sources from project direct deps
	@python3 scripts/sync_jabook_lib_sources.py

.PHONY: sync-lib-sources-dry
sync-lib-sources-dry: ## Dry-run library sources sync without file changes
	@python3 scripts/sync_jabook_lib_sources.py --dry-run --verbose

## CodeRabbit

# $(call coderabbit,<default OUT file with PRNUM placeholder>,<extra script args>)
define coderabbit
	@PR_INPUT="$(or $(PR),$(PR_NUMBER))"; \
	if [ -z "$$PR_INPUT" ]; then echo "❌ Usage: PR=127 REPO=owner/repo make $@ (or PR=<PR URL>)"; exit 1; fi; \
	case "$$PR_INPUT" in \
		http*|*"/pull/"*|*[!0-9]*) FINAL_PR="$$PR_INPUT" ;; \
		*) [ -n "$(REPO)" ] || { echo "❌ REPO=owner/repo is required when PR is a number"; exit 1; }; \
		   FINAL_PR="$(REPO)/pull/$$PR_INPUT" ;; \
	esac; \
	PR_NUM=$$(printf '%s' "$$FINAL_PR" | sed -E 's#.*/pull/([0-9]+).*#\1#'); \
	OUT_FILE="$(or $(OUT),$(1))"; OUT_FILE=$$(printf '%s' "$$OUT_FILE" | sed "s/PRNUM/$$PR_NUM/"); \
	mkdir -p "$$(dirname "$$OUT_FILE")"; \
	python3 scripts/extract_coderabbit_recommendations.py "$$FINAL_PR" $(2) --output "$$OUT_FILE" && \
	echo "✅ CodeRabbit report saved to $$OUT_FILE"
endef

.PHONY: coderabbit-recs
coderabbit-recs: ## Extract open CodeRabbit recs via gh (PR=127 REPO=owner/repo or PR=<url>; OUT optional)
	$(call coderabbit,test_results/coderabbit_PRNUM_issue.md,)

.PHONY: coderabbit-recs-debug
coderabbit-recs-debug: ## Extract all CodeRabbit recs incl. resolved (same args as coderabbit-recs)
	$(call coderabbit,test_results/coderabbit_PRNUM_debug.md,--debug)

.PHONY: coderabbit-recs-json
coderabbit-recs-json: ## Extract open CodeRabbit recs as JSON (same args as coderabbit-recs)
	$(call coderabbit,test_results/coderabbit_PRNUM_open_only.json,--format json)
