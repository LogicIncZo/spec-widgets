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
	@cp app/build/outputs/apk/debug/app-debug.apk releases/zo-widgets-latest.apk
	@echo "APK at releases/zo-widgets-latest.apk"

spec:
	bun scripts/widget.ts list

clean:
	./gradlew clean
