# Build and install

Open this project in Android Studio with JDK 17 and Android SDK 34. Run `./gradlew testDebugUnitTest assembleDebug` (Windows: `gradlew.bat testDebugUnitTest assembleDebug`). The APK is written to `app/build/outputs/apk/debug/`. Install it through Android Studio or sideload that APK.

To update an existing IPTV installation in place, build a newer version with the same application ID and signing key, then install it over the previous build. This edition has no in-app APK downloader, installer or upstream release feed.

To produce a verified source ZIP, run `python3 tools/verified_source.py` with the Android SDK installed. The GitHub Actions workflow “Verify Android source” runs the same build, tests and packaging steps.
