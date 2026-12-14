# ============================================================================
# Device Commands — run, install, logcat, uninstall
# ============================================================================

## Device

.PHONY: run
run: ## Install and run dev debug APK on connected device
	@APK_PATH="build/app/outputs/apk/dev/debug/app-dev-debug.apk"; \
	if [ ! -f "$$APK_PATH" ]; then \
		echo "Error: APK not found at $$APK_PATH"; \
		echo "Please build the APK first using: make build-dev"; \
		exit 1; \
	fi; \
	echo "Installing APK to connected device..."; \
	adb install -r "$$APK_PATH"; \
	echo "✅ APK installed successfully"

.PHONY: devices
devices: ## List connected Android devices
	@adb devices -l

.PHONY: logcat
logcat: ## Show logcat filtered for jabook (Ctrl+C to stop)
	@echo "Showing logcat (Ctrl+C to stop)..."
	@adb logcat | grep -i --color=auto -E "jabook|AndroidRuntime|FATAL"

.PHONY: clear-logcat
clear-logcat: ## Clear logcat buffer
	@adb logcat -c
	@echo "✅ Logcat cleared"

.PHONY: install-dev
install-dev: ## Install dev debug APK via Gradle
	@cd android && ./gradlew :app:installDevDebug --no-daemon
	@echo "✅ Dev APK installed"

.PHONY: install-beta
install-beta: ## Install beta release APK to device
	@adb install -r build/app/outputs/apk/beta/release/app-beta-release.apk
	@echo "✅ Beta APK installed"

.PHONY: install-prod
install-prod: ## Install prod release APK via Gradle
	@cd android && ./gradlew :app:installProdRelease --no-daemon
	@echo "✅ Prod APK installed"

.PHONY: uninstall
uninstall: ## Uninstall app from connected device
	@adb uninstall com.jabook.app.jabook || echo "App not installed"
	@echo "✅ App uninstalled"

## Emulator

ANDROID_SDK ?= $(HOME)/Library/Android/sdk
EMULATOR ?= $(ANDROID_SDK)/emulator/emulator
AVD ?= kinogo
DEV_PACKAGE := com.jabook.app.jabook.dev
MAIN_ACTIVITY := com.jabook.app.jabook.compose.ComposeMainActivity
# Target emulator when several run (e.g. EMU_SERIAL=emulator-5556 for jabook-auto); default: the first one.
EMU_SERIAL ?=
SERIAL_CMD := SERIAL=$${EMU_SERIAL:-$$(adb devices | awk '/^emulator-/{print $$1; exit}')}
# Phone profile for jabook-auto (tools/emulator/profiles/<DEVICE>.ini)
DEVICE ?= galaxy-s23-fe

.PHONY: emu-start
emu-start: ## Boot AVD (default kinogo, override AVD=name) unless an emulator is running; wait for boot
	@adb devices | grep -q '^emulator-' || { echo "Starting AVD $(AVD) (log: /tmp/jabook-emulator.log)..."; nohup "$(EMULATOR)" -avd "$(AVD)" > /tmp/jabook-emulator.log 2>&1 & }
	@sleep 1; $(SERIAL_CMD); adb -s "$$SERIAL" wait-for-device; \
	until [ "$$(adb -s "$$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 2; done
	@echo "✅ Emulator ready"

.PHONY: auto-emu
auto-emu: ## Start the test emulator as a real phone (DEVICE=minimal|galaxy-s23-fe|galaxy-a57|xiaomi-13t-pro|galaxy-s25-ultra|pixel-9-pro-xl|galaxy-s20-fe|android-auto; WIPE=1 resets data)
	@python3 tools/emulator/jabook_auto.py $(DEVICE) $(if $(WIPE),--wipe,)

DHU_SCREEN ?= 1080p
.PHONY: dhu
dhu: ## Android Auto on jabook-auto: full AA (AA_BUNDLE=path to replace the stub), head unit server, DHU (DHU_SCREEN=720p|1080p|800x480, DHU_NIGHT=1, DHU_ROTARY=1)
	@python3 tools/emulator/android_auto.py --screen $(DHU_SCREEN) $(if $(DHU_NIGHT),--night,) $(if $(DHU_ROTARY),--rotary,) $(if $(AA_BUNDLE),--aa-bundle $(AA_BUNDLE),)

.PHONY: auto-emu-list
auto-emu-list: ## List jabook-auto phone profiles
	@python3 tools/emulator/jabook_auto.py --list

.PHONY: emu-reinstall
emu-reinstall: emu-start ## Clean reinstall of the dev debug build on the emulator (wipes app data) and launch it
	@$(SERIAL_CMD); \
	adb -s "$$SERIAL" uninstall $(DEV_PACKAGE) > /dev/null 2>&1 || true; \
	(cd android && ANDROID_SERIAL="$$SERIAL" ./gradlew :app:installDevDebug) && \
	adb -s "$$SERIAL" shell am start -n $(DEV_PACKAGE)/$(MAIN_ACTIVITY) > /dev/null && \
	echo "✅ Dev build reinstalled and launched on $$SERIAL"

.PHONY: emu-update
emu-update: emu-start ## Install the dev debug build over the existing one (keeps login/data) and relaunch it
	@$(SERIAL_CMD); \
	(cd android && ANDROID_SERIAL="$$SERIAL" ./gradlew :app:installDevDebug) && \
	adb -s "$$SERIAL" shell am force-stop $(DEV_PACKAGE) && \
	adb -s "$$SERIAL" shell am start -n $(DEV_PACKAGE)/$(MAIN_ACTIVITY) > /dev/null && \
	echo "✅ Dev build updated and relaunched on $$SERIAL"

.PHONY: run-beta
run-beta: build-signed-apk-beta ## Build, install, and launch beta on device with logs
	@adb install -r build/app/outputs/apk/beta/release/app-beta-arm64-v8a-release.apk
	@adb logcat -c
	@echo "Launching Jabook Beta..."
	@adb shell am start -n com.jabook.app.jabook.beta/com.jabook.app.jabook.compose.ComposeMainActivity
	@echo ""
	@echo "📱 App launched! Watching logs (Ctrl+C to stop)..."
	@adb logcat | grep -E "(Jabook|jabook|FATAL|AndroidRuntime|DEBUG|ComposeMainActivity)"

.PHONY: run-beta-debug
run-beta-debug: build-signed-apk-beta ## Build, install beta with verbose logs saved to file
	@adb install -r build/app/outputs/apk/beta/release/app-beta-arm64-v8a-release.apk
	@adb logcat -c
	@echo "Launching Jabook Beta with debug flags..."
	@adb shell am start -n com.jabook.app.jabook.beta/com.jabook.app.jabook.compose.ComposeMainActivity
	@echo ""
	@echo "📱 App launched! Saving verbose logs to startup_profile.log..."
	@echo "Press Ctrl+C to stop logging"
	@adb logcat > startup_profile.log