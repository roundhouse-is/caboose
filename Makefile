.DEFAULT_GOAL := help

.PHONY: help setup build build/play build/full build/release test lint android/check android/check/play android/check/full check clean docs/check docs/serve android/install android/ui ios/generate ios/project ios/build ios/build/tests ios/build/release ios/test ios/shots ios/install ios/archive ios/export ios/upload ios/clean site/build site/brand site/serve site/clean reports/install reports/test

# GRADLE_FLAGS adds to every Gradle command. The checks on GitHub set a smaller Kotlin heap with it.
GRADLE := cd android && ./gradlew --console=plain $(GRADLE_FLAGS)
FLAVOR ?= full
ADB ?= adb
APK = android/app/build/outputs/apk/$(FLAVOR)/debug/app-$(FLAVOR)-debug.apk

# Where every download button on the landing page leads.
SITE_DOWNLOAD_URL ?= https://github.com/roundhouse-is/caboose/releases/latest
# The public link to the test version for iPhone.
SITE_TESTFLIGHT_URL ?= https://testflight.apple.com/join/gabGnf4E
# The privacy policy. The address is also the default of `caboose.reportTo` in android/app/build.gradle.kts.
SITE_CONTACT ?= hello@caboose.roundhouse.is
# The day the text of the policy last changed.
SITE_PRIVACY_DATE ?= 31 December 2026
SITE_PORT ?= 8792
PODMAN ?= podman
IOS_SIMULATOR ?= iPhone 17
# The client id of type iOS for backups to Google Drive. Without one the app does not show Google Drive.
CABOOSE_GOOGLE_CLIENT ?=
IOS_GOOGLE = GOOGLE_CLIENT=$(if $(CABOOSE_GOOGLE_CLIENT),$(if $(filter %.apps.googleusercontent.com,$(CABOOSE_GOOGLE_CLIENT)),$(CABOOSE_GOOGLE_CLIENT),$(error CABOOSE_GOOGLE_CLIENT is not a Google client id)))
# No signature is needed for a simulator. Without one the program has no Keychain, so its entitlements are linked in.
XCODEBUILD := cd ios && xcodebuild -project Caboose.xcodeproj -scheme Caboose -derivedDataPath build \
	$(IOS_GOOGLE) CODE_SIGNING_ALLOWED=NO ENABLE_DEBUG_DYLIB=NO UNSIGNED_LDFLAGS=-Wl,-sectcreate,__TEXT,__entitlements,Simulator.entitlements
# Who signs for the App Store and who uploads: an Apple team and an App Store Connect API key. None of it is ever in the tree. Set
# DEVELOPMENT_TEAM, ASC_KEY_ID and ASC_KEY_ISSUER in the environment or in ios/signing.mk, which git ignores.
-include ios/signing.mk
ASC_KEY_FILE ?= $(HOME)/.appstoreconnect/private_keys/AuthKey_$(ASC_KEY_ID).p8
IOS_EXPORT = cd ios && xcodebuild -exportArchive -archivePath build/Caboose.xcarchive -exportPath build/export -allowProvisioningUpdates \
	-authenticationKeyPath "$(ASC_KEY_FILE)" -authenticationKeyID "$(ASC_KEY_ID)" -authenticationKeyIssuerID "$(ASC_KEY_ISSUER)"
PLAYWRIGHT_IMAGE ?= mcr.microsoft.com/playwright:v1.65.0-noble

##@ Bootstrap

setup: ## Install the git hooks and the okf validator
	pre-commit install
	@command -v okf >/dev/null || printf '\n  Install okf: GOBIN="$$HOME/.local/bin" GOTOOLCHAIN=auto go install github.com/okfcli/okf/cmd/okf@latest\n\n'

##@ Build & Quality

build: ## Build the debug APKs of both flavors (play, full)
	$(GRADLE) :app:assembleDebug

build/play: ## Build the play debug APK
	$(GRADLE) :app:assemblePlayDebug

build/full: ## Build the full (sideload) debug APK
	$(GRADLE) :app:assembleFullDebug

build/release: ## Build the release APKs, signed when CABOOSE_SIGNING names the key's properties file
	$(GRADLE) :app:assembleRelease

# Nearly all unit tests are the same for both flavors. The full flavor runs them all. The play flavor compiles them
# all and runs its own, those in src/testPlay. EVERY=1 runs all of them for play too, as GitHub does each night and for a release.
PLAY_TESTS := $(sort $(subst /,.,$(patsubst android/app/src/testPlay/java/%.kt,%,$(shell grep -rl --include='*.kt' '@Test' android/app/src/testPlay/java))))
UNIT_Full := :app:testFullDebugUnitTest
UNIT_Play = :app:testPlayDebugUnitTest $(if $(EVERY),,$(PLAY_TESTS:%=--tests %))
LINT_TASKS := :app:lintPlayDebug :app:lintFullDebug
# Interface tests are not run here, but they still have to compile. So does the release build, which has its
# own source set (stubs for debug-only seeds).
CHECK_TASKS = :app:lint$(1)Debug $(UNIT_$(1)) :app:compile$(1)DebugAndroidTestKotlin :app:compile$(1)ReleaseKotlin

test: ## Run the unit tests: all for full, its own for play (EVERY=1: all for both)
	$(GRADLE) $(UNIT_Full) $(UNIT_Play)

lint: ## Run Android lint
	$(GRADLE) $(LINT_TASKS)

# One Gradle run resolves the dependencies once, and --continue reports lint and tests together.
android/check: ## Run Android lint, unit tests, interface test compiles and the release compile in one Gradle run
	$(GRADLE) --continue $(call CHECK_TASKS,Play) $(call CHECK_TASKS,Full)

# The two halves of android/check, for the machines of GitHub: 16 GB do not hold the compiles of both flavors at once.
android/check/play: ## The same checks for the play flavor only (EVERY=1: all its unit tests)
	$(GRADLE) --continue $(call CHECK_TASKS,Play)

android/check/full: ## The same checks for the full flavor only
	$(GRADLE) --continue $(call CHECK_TASKS,Full)

check: ## Run every gate: hooks, docs validation, the box for reports, lint and tests
	pre-commit run --all-files
	$(MAKE) docs/check
	@if [ -d reports/node_modules ]; then $(MAKE) reports/test; else echo "reports/test left out: make reports/install fetches what it needs"; fi
	$(MAKE) android/check

clean: ## Remove build output
	$(GRADLE) clean

##@ Docs

docs/check: ## Validate the OKF bundle
	okf validate docs

docs/serve: ## Render and serve the docs locally
	okf-wiki docs

##@ Site

site/build: ## Assemble the landing page into site/dist
	rm -rf site/dist
	mkdir -p site/dist/privacy site/dist/features
	sed -e 's|@DOWNLOAD_URL@|$(SITE_DOWNLOAD_URL)|g' -e 's|@TESTFLIGHT_URL@|$(SITE_TESTFLIGHT_URL)|g' -e '/^ *<!-- .* -->$$/d' site/index.html > site/dist/index.html
	sed -e 's|@DOWNLOAD_URL@|$(SITE_DOWNLOAD_URL)|g' -e 's|@TESTFLIGHT_URL@|$(SITE_TESTFLIGHT_URL)|g' -e '/^ *<!-- .* -->$$/d' site/features/index.html > site/dist/features/index.html
	sed -e 's|@CONTACT@|$(SITE_CONTACT)|g' -e 's|@PRIVACY_DATE@|$(SITE_PRIVACY_DATE)|g' -e '/^ *<!-- .* -->$$/d' site/privacy/index.html > site/dist/privacy/index.html
	cp site/404.html site/_headers site/robots.txt site/sitemap.xml site/dist/
	cp site/favicon.svg site/brand/favicon-32.png site/brand/apple-touch-icon.png site/dist/
	cp -r site/assets site/dist/assets
	chmod -R a+rX site/dist

site/brand: ## Draw the brand files, the icons and the social cards (needs uv and the Playwright container)
	./site/brand/brand.py
	$(PODMAN) run --rm --network=none --security-opt label=disable \
		-v "$(CURDIR)/site:/site" -w /site $(PLAYWRIGHT_IMAGE) sh -ec '\
		chrome=$$(ls -d /ms-playwright/chromium-*/chrome-linux*/chrome | head -n1); \
		shot() { "$$chrome" --headless --no-sandbox --disable-gpu --hide-scrollbars --allow-file-access-from-files \
			--default-background-color=00000000 --force-device-scale-factor=1 --window-size="$$1" --screenshot="$$2" "file:///site/brand/$$3"; }; \
		shot 1200,630 assets/img/share-card.png card.html; \
		shot 1280,640 brand/github-social.png card.html; \
		shot 1180,240 brand/lockup-on-light.png "icon.html#lockup-on-light.svg"; \
		shot 1180,240 brand/lockup-on-dark.png "icon.html#lockup-on-dark.svg"; \
		shot 512,512 brand/avatar.png "icon.html#avatar.svg"; \
		shot 32,32 brand/favicon-32.png "icon.html#../favicon.svg"; \
		shot 180,180 brand/apple-touch-icon.png "icon.html#touch-icon.svg"'

site/serve: site/build ## Serve site/dist on 127.0.0.1:$(SITE_PORT)
	python3 -m http.server --directory site/dist --bind 127.0.0.1 $(SITE_PORT)

site/clean: ## Remove site/dist
	rm -rf site/dist

##@ Report box

reports/install: ## Fetch what the box and the desk need, as the locked file says (needs Node 24)
	cd reports && npm ci

reports/test: ## Check the types and run the tests of the box and the desk, without network
	cd reports && npm test

##@ Device

android/install: build/$(FLAVOR) ## Install a flavor on the connected device (FLAVOR=full or play)
	$(ADB) install -r $(APK)

APP := is.roundhouse.caboose
UI_TESTS := android/app/src/androidTest/java
CLASSES ?= $(shell cd $(UI_TESTS) && grep -roE '^class [A-Za-z0-9]+Test\b' . | sed -e 's|^\./\(.*\)/[^/]*:class |\1/|' -e 's|/|.|g' | sort)
UI_OUT := android/app/build/ui-tests
UI_SHOTS := /sdcard/Android/data/$(APP)/files/shots

# pm clear takes back the data and the permissions of the app, appops what a shell allowed it. No test can do this for the
# next class: Android ends the app, and the test in it, when a permission is taken back. A phone is refused: the debug
# build has the name of the release there, and pm clear would delete the chats of its owner. The device has to be named, as
# plain adb takes the only one there is, whoever started it. It is asked again before each class: another can have its place.
UI_DEVICE = test "$$($(ADB) shell getprop ro.boot.qemu < /dev/null | tr -d '\r')" = 1 || { echo "This deletes the data of the app, so it needs an emulator."; exit 1; }
android/ui: ## Run the interface tests on a named emulator, each class on a cleared app (ADB="adb -s emulator-5554" CLASSES="app.caboose.ui.ChatsUiTest")
	@test "$(ADB)" != adb || test -n "$$ANDROID_SERIAL" || { echo 'Name the emulator: make android/ui ADB="adb -s emulator-5554"'; exit 1; }
	@$(UI_DEVICE)
	$(GRADLE) :app:assembleFullDebug :app:assembleFullDebugAndroidTest
	@$(UI_DEVICE)
	$(ADB) install -r android/app/build/outputs/apk/full/debug/app-full-debug.apk
	$(ADB) install -r android/app/build/outputs/apk/androidTest/full/debug/app-full-debug-androidTest.apk
	@mkdir -p $(UI_OUT); red=; for class in $(CLASSES); do \
		$(UI_DEVICE); \
		$(ADB) shell pm clear $(APP) < /dev/null | grep -q Success && $(ADB) shell cmd appops reset $(APP) < /dev/null > /dev/null || { echo "The app could not be cleared"; exit 1; }; \
		timeout 900 $(ADB) shell am instrument -w -e class $$class $(APP).test/androidx.test.runner.AndroidJUnitRunner < /dev/null > $(UI_OUT)/$$class.log 2>&1; \
		if $(ADB) shell test -d $(UI_SHOTS) < /dev/null; then mkdir -p $(UI_OUT)/$$class && $(ADB) pull $(UI_SHOTS)/. $(UI_OUT)/$$class/ > /dev/null; fi; \
		if grep -q '^OK (' $(UI_OUT)/$$class.log; then echo "ok   $$class"; else echo "RED  $$class"; red="$$red $$class"; fi; \
	done; test -z "$$red" || { echo "Red:$$red"; echo "The logs are in $(UI_OUT)"; exit 1; }

##@ The line to a computer, in Rust (docs/contribution/computer-line.md)

.PHONY: line/check line/android line/ios line/bindings line/licences line/take

# rustup puts its programs there, and a shell that nobody opened by hand may not look for them.
CARGO := $(or $(shell command -v cargo),$(HOME)/.cargo/bin/cargo)
RUSTUP := $(or $(shell command -v rustup),$(HOME)/.cargo/bin/rustup)
LINE_BUILT := android/app/build/line
LINE_SWIFT := ios/ComputerLine
LINE_IOS := aarch64-apple-ios aarch64-apple-ios-sim
# Only the simulator reaches a computer at 127.0.0.1, where the talks of the tests have it.
LINE_FOR_aarch64-apple-ios-sim := --features loopback
LINE_IOS_BUILT := ios/build/line
# Where a build ran is nobody's business, so no path of this machine gets into the library.
LINE_FLAGS := --remap-path-prefix=$(or $(CARGO_HOME),$(HOME)/.cargo)=cargo --remap-path-prefix=$(CURDIR)=caboose

line/check: ## Check the copied files, and lint and test the line
	cd line/layer && sha256sum --check --quiet SHA256SUMS
	cd line && $(CARGO) fmt --check -p caboose-phone-line
	cd line && $(CARGO) clippy --locked --workspace --all-targets --all-features -- -D warnings
	cd line && $(CARGO) test --locked --workspace
	cd line && $(CARGO) test --locked -p caboose-phone-line --features loopback

line/android: ## Build the line for every processor of a release, which no release has yet
	$(GRADLE) :app:lineRelease

line/ios: ## Build the line for a real iPhone and for a simulator (on a Mac)
	cd line && $(RUSTUP) target add $(LINE_IOS)
	cd line && $(foreach target,$(LINE_IOS),\
		CARGO_TARGET_DIR="$(CURDIR)/$(LINE_IOS_BUILT)" IPHONEOS_DEPLOYMENT_TARGET=26.1 RUSTFLAGS="$(LINE_FLAGS)" \
		$(CARGO) build --locked --release --lib -p caboose-phone-line --target $(target) $(LINE_FOR_$(target)) && ) true
	cp -p $(LINE_IOS_BUILT)/aarch64-apple-ios/release/libcaboose_phone_line.a ios/build/libComputerLineFFI-iphoneos.a
	cp -p $(LINE_IOS_BUILT)/aarch64-apple-ios-sim/release/libcaboose_phone_line.a ios/build/libComputerLineFFI-iphonesimulator.a

line/bindings: ## Write the Kotlin and Swift calls anew, after a change of line/phone/src
	cd line && $(CARGO) build --locked -p caboose-phone-line --features bindings
	cd line && ../$(LINE_BUILT)/debug/bindings generate --no-format --language kotlin --out-dir ../android/app/src/main/java ../$(LINE_BUILT)/debug/libcaboose_phone_line.so
	cd line && ../$(LINE_BUILT)/debug/bindings generate --no-format --language swift --out-dir ../$(LINE_SWIFT) ../$(LINE_BUILT)/debug/libcaboose_phone_line.so
	mkdir -p $(LINE_SWIFT)/include
	mv $(LINE_SWIFT)/ComputerLineFFI.h $(LINE_SWIFT)/include/
	mv $(LINE_SWIFT)/ComputerLineFFI.modulemap $(LINE_SWIFT)/include/module.modulemap

line/licences: ## Write line/LICENCES.txt anew, after a change of line/Cargo.lock (needs cargo-about 0.8.4)
	cd line && $(CARGO) about generate --locked --fail about.hbs -m phone/Cargo.toml -o LICENCES.new
	@# Some licences come with the line ends of Windows.
	tr -d '\r' < line/LICENCES.new > line/LICENCES.txt && rm line/LICENCES.new

line/take: ## Copy the layer from the desktop project (DESKTOP=its folder, AT=the commit)
	@test -n "$(DESKTOP)" && test -n "$(AT)" || { echo "Usage: make line/take DESKTOP=../caboose-desktop AT=<commit>"; exit 1; }
	cd line/layer && for file in $$(cut -c67- SHA256SUMS); do git -C "$(abspath $(DESKTOP))" show "$(AT):crates/line/$$file" > "$$file" || exit 1; done
	cd line/layer && sha256sum $$(cut -c67- SHA256SUMS) > SHA256SUMS.new && mv SHA256SUMS.new SHA256SUMS

##@ iPhone (on a Mac)

# IOS_LINE_READY=1 takes the libraries that are in ios/build already. The checks on GitHub set it.
ios/generate: $(if $(IOS_LINE_READY),,line/ios) ios/project ## Build the line to a computer and make the Xcode project from ios/project.yml

# All that a release needs: it has no line to a computer.
ios/project:
	cd ios && xcodegen generate

ios/build: ios/generate ## Build the iPhone app for a simulator
	$(XCODEBUILD) -destination 'platform=iOS Simulator,name=$(IOS_SIMULATOR)' build

ios/build/tests: ios/generate ## Build the iPhone app and its tests for IOS_SIMULATOR, and run nothing
	$(XCODEBUILD) -destination 'platform=iOS Simulator,name=$(IOS_SIMULATOR)' build-for-testing $(IOS_TEST_FLAGS)

# The tests build Debug alone. What stands inside #if DEBUG is missing here, as it is in ios/archive. The optimizer
# stays off: it takes most of the half hour of an archive and finds no missing name.
ios/build/release: ios/project ## Compile the iPhone app as a release for a real iPhone, unsigned (needs no account)
	cd ios && xcodebuild -project Caboose.xcodeproj -scheme Caboose -derivedDataPath build -configuration Release \
		-destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO COMPILER_INDEX_STORE_ENABLE=NO \
		SWIFT_OPTIMIZATION_LEVEL=-Onone SWIFT_COMPILATION_MODE=singlefile build

# IOS_BUILT=1 runs the tests on what ios/build/tests made, and builds nothing.
IOS_FIRST = $(if $(IOS_BUILT),,ios/generate)
IOS_TEST = $(if $(IOS_BUILT),test-without-building,test)

# IOS_WORKERS=n runs the screenshot classes on n clones of the simulator at once. Not for ios/test: the
# flag also turns on Swift Testing's parallel runs inside the one app that holds the unit tests, and they
# share state there, so the app crashes and xcodebuild starts it again.
IOS_PARALLEL = $(if $(IOS_WORKERS),-parallel-testing-enabled YES -parallel-testing-worker-count $(IOS_WORKERS))

ios/test: $(IOS_FIRST) ## Run the unit and interface tests on IOS_SIMULATOR, without the screenshot classes
	$(XCODEBUILD) -testPlan Caboose -destination 'platform=iOS Simulator,name=$(IOS_SIMULATOR)' $(IOS_TEST) $(IOS_TEST_FLAGS)

ios/shots: $(IOS_FIRST) ## Run the screenshot classes on IOS_SIMULATOR; the pictures are in ios/build/Shots.xcresult
	rm -rf ios/build/Shots.xcresult
	$(XCODEBUILD) -testPlan Shots -resultBundlePath build/Shots.xcresult -destination 'platform=iOS Simulator,name=$(IOS_SIMULATOR)' $(IOS_TEST) $(IOS_PARALLEL) $(IOS_TEST_FLAGS)

ios/install: ios/build ## Install the iPhone app on the booted simulator and start it
	xcrun simctl install booted ios/build/Build/Products/Debug-iphonesimulator/Caboose.app
	xcrun simctl launch booted is.roundhouse.caboose

# The export takes the entitlements from the archive, and an archive without a signature has none. The signature "-" needs no certificate.
IOS_ARCHIVED := build/Caboose.xcarchive/Products/Applications/Caboose.app
ios/archive: ios/project ## Archive the iPhone app for a real iPhone (needs no account)
	cd ios && xcodebuild -project Caboose.xcodeproj -scheme Caboose -derivedDataPath build -destination 'generic/platform=iOS' \
		-archivePath build/Caboose.xcarchive $(IOS_GOOGLE) CODE_SIGNING_ALLOWED=NO archive
	@# Xcode adds an empty shell for each library that is built into the app. The App Store wants it signed, and its oldest iOS to be that of the app.
	cd ios && for shell in $(IOS_ARCHIVED)/Frameworks/*.framework; do \
		plutil -replace MinimumOSVersion -string "$$(plutil -extract MinimumOSVersion raw $(IOS_ARCHIVED)/Info.plist)" "$$shell/Info.plist" && \
		codesign --force --sign - "$$shell" || exit 1; done
	cd ios && for program in $(IOS_ARCHIVED)/PlugIns/Share.appex $(IOS_ARCHIVED)/PlugIns/Widgets.appex $(IOS_ARCHIVED); do \
		codesign --force --sign - --entitlements Groups.entitlements "$$program" || exit 1; done

ios/export: ios/archive ## Archive and sign for the App Store, as ios/build/export/Caboose.ipa (needs the Apple team and key)
	@test -n "$(DEVELOPMENT_TEAM)" && test -n "$(ASC_KEY_ID)" && test -n "$(ASC_KEY_ISSUER)" || { echo "The Apple team or key is not set, see docs/contribution/testflight.md"; exit 1; }
	cp ios/store.plist ios/build/store.plist
	plutil -insert teamID -string "$(DEVELOPMENT_TEAM)" ios/build/store.plist
	$(IOS_EXPORT) -exportOptionsPlist build/store.plist

ios/upload: ## Send the archive of the last ios/export to App Store Connect
	plutil -replace destination -string upload ios/build/store.plist
	$(IOS_EXPORT) -exportOptionsPlist build/store.plist

ios/clean: ## Remove the iPhone build output and the generated project
	rm -rf ios/build ios/Generated ios/Caboose.xcodeproj

##@ Utilities

help: ## Show this help
	@awk 'BEGIN {FS = ":.*##"; printf "\nUsage:\n  make \033[36m<target>\033[0m\n"} \
	  /^[a-zA-Z0-9_/-]+:.*?##/ { printf "  \033[36m%-20s\033[0m %s\n", $$1, $$2 } \
	  /^##@/ { printf "\n\033[1m%s\033[0m\n", substr($$0, 5) }' $(MAKEFILE_LIST)
