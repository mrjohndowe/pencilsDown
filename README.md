# pencilsDown for Android

pencilsDown is a dark-mode drawing studio with a local community preview. This is version 0.1.1.

## Build and install

Use JDK 17 and Android SDK Platform 37. Install the Android SDK platform tools to run the app on an emulator or phone. Android Studio can open the project directly. The minimum device version is Android 6.0 (API 23).

Run the following from the project root in PowerShell.

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat assembleDebug testDebugUnitTest
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.pencilsdown.app/.MainActivity

```

On Windows, if Java reports a certificate error and your network certificate is trusted by Windows, use the Windows certificate store for the build.

```powershell
.\gradlew.bat '-Djavax.net.ssl.trustStoreType=Windows-ROOT' '-Djavax.net.ssl.trustStore=NONE' assembleDebug testDebugUnitTest

```

## Drawing and local community

- Draw with a touch or stylus, pick an ink color and brush size, and undo or redo finished strokes. Drafts save on-device and can be reopened from Draw → Drafts. Use New drawing to start another draft.
- Explore includes two coloring pages, two composition templates, a flower video lesson with step-by-step tracing, and a drawing challenge prompt.
- Import opens Android's document picker. Make sketch converts the reference to a pencil-style grayscale sketch on-device. Toggle between the photo and sketch, remove it, or use Share sketch to export the generated image.
- Record new ink captures strokes drawn after tapping Record. Stop & make video renders a square H.264 MP4 time-lapse over plain paper. Save MP4 copies it to a user-selected location. Save drawing writes a PNG of the current ink. The recorder receives stroke vectors only. Imported photos, sketch guides, coloring pages, templates, lesson media, and ink drawn before recording are excluded.
- Post locally renders pen strokes as a PNG and adds them to Trending Works. The preview includes sample artists, likes, comments, and follows that persist on the device.
- Photo import and export use Android's document picker and Android sharing. This build declares no broad storage permission.

## Social backend boundary

The Compose screens use `social/SocialRepository.kt` for publishing, feed access, likes, comments and follows. `LocalSocialRepository` is the on-device implementation. A production implementation would need authenticated accounts, network-backed post and comment storage, artwork hosting, server-side ranking and challenges, moderation and reporting, and push notification delivery with the Android 13+ runtime permission. The community preview and challenge prompt run locally.

## Verification

The debug build passed four unit tests. On an Android 17 emulator, the app opened a saved draft after restart, played the bundled lesson, and persisted a local post, like, comment, and follow. Two exported MP4s were decoded to verify that each contained the new ink and left photo and sketch regions paper-colored. Physical phones and older Android versions were outside this test run.

## GitHub Actions

The Android build and release workflow runs unit tests and uploads a debug APK and checksum on pull requests and updates to main. To publish a new version, update the app version and changelog in a pull request, merge it, then run the workflow on main with the publish option enabled. GitHub creates the matching tag and prerelease from the tested commit.

The APK is signed with the build runner's debug key. If that key differs from the one on an already installed copy, Android requires uninstalling the old app before installing this build. Uninstalling clears app-local drafts and community data.
