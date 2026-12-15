.PHONY: build test lint verify apk clean spec

build:
	./gradlew assembleDebug

test:
	./gradlew testDebugUnitTest

lint:
	./gradlew lintDebug

verify: test lint build

apk: verify
	@mkdir -p releases
	@cp app/build/outputs/apk/debug/app-debug.apk releases/spec-widgets-latest.apk
	@echo "APK at releases/spec-widgets-latest.apk"

spec:
	bun scripts/widget.ts list

clean:
	./gradlew clean
