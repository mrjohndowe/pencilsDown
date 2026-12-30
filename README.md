# pencilsDown for Android

pencilsDown is a dark-mode drawing studio with a local community preview and a public drawing gallery. Open the drawing options menu to see the installed version.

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

- Turn on Pen Mode to block single-finger and palm contacts throughout the app while keeping all toolbars and menus accessible with a stylus. Place two narrow fingers on the paper within 300 ms to pan or zoom. Canvas rotation is disabled. A third contact, broad palm, nearby stylus, or recent stylus contact cancels the gesture. In the Pen Mode dialog, enable Block all finger gestures to ignore every non-stylus contact, or configure pan/zoom and optional Android screen pinning. Tap the Pen Mode button with the stylus again to exit. Open Brushes to see an icon and a stroke sample for each tool. The fountain pen uses an angled nib, the tattoo pen lays down a crisp, even liner, the pencils have distinct grain, the marker and highlighter use broad tips, and the two airbrushes have different falloff. By default, the S Pen button shows or hides the reference image with one click (without affecting ink or trace lines), toggles trace lines with two, cycles pens with three, and opens a radial pen wheel when held. Open Pen button gestures to assign a different action, including switching between photo and sketch, undo, eraser, and Pen only. Existing custom assignments are preserved.
- Layers are automatically named (Layer 1, Group 1, Merged 1, etc.). Use the layer panel plus/folder buttons, and each row's options for rename, lock, visibility, reorder, Move to group, and Layer style / opacity. Groups can be expanded or collapsed and inherit visibility, lock, opacity and blend effects. Style controls include seven blend modes, color overlay, outline, drop shadow and outer glow. Merge down combines adjacent sibling layers; Merge group flattens its visible contents into editable transparent raster ink (up to 2048 px). Undo merge is available until the next edit; blend modes that depend on outside layers may look different after merging. PNG and time-lapse use the same layer compositor and omit the reference image. A merged raster appears as a single completed step in the time-lapse.
- Choose Canvas size from Drawing options: Fit Screen, square, portrait, landscape, HD, A4, 4K, or custom pixel dimensions (up to 4096 per side). Existing artwork fits uniformly into the new paper.
- Use Fade for tapered new strokes, or Fade Tool to lighten existing marks on the active layer. Its radius and strength are saved separately.
- In Photo and guide tools, hide or show the reference image independently from trace lines, and adjust reference opacity; the imported photo remains stored. Drawing options can also hide drawing marks without deleting them.
- Pinch to zoom and drag with two fingers to pan. Tap the zoom percentage to change or reset zoom. Use Undo and Redo in the top toolbar for the selected layer. Use Focus canvas to hide or restore the floating panels.
- Tap the Layers icon in the top toolbar to open or hide the right panel. Tap a thumbnail to select its layer, tap the eye to toggle visibility, and tap the lock to protect its strokes. Hold a thumbnail to move, rename, or delete its layer.
- Use the left rail to control size, opacity, and color. Tap the color swatch and choose RGB color to enter or slide the red, green, and blue channels from 0 to 255. Smudge drags existing ink within the selected layer. Its strength follows the opacity slider, and Undo removes the last smudge on that layer.
- Explore includes two coloring pages, two composition templates, a flower video lesson with step-by-step tracing, and a drawing challenge prompt.
- Import opens Android's document picker and displays the full image in color at full opacity. Make sketch converts the reference to a grayscale sketch with fine details for tracing. Use Sketch line thickness to preview quarter-step adjustments from 1.00 to 5.00, then tap Apply to keep the setting. Toggle between the photo and sketch, remove it, or use Share sketch to export the generated image. Create trace lines to isolate prominent photo outlines and major interior features while suppressing fine texture and small marks. The lines follow curved edges smoothly and thicken into round, anti-aliased strokes; adjust Trace line detail and opacity with a preview and Apply to save per draft.
- Save drawing exports a PNG of the current ink. Automatic recording is enabled by default and starts when you finish your first stroke. Tap Stop to save a time-lapse of the current visible ink automatically, or switch to another drawing to finish the recording. Undo/redo and layer editing remain available. Disable Automatic recording in Drawing options to use manual Record/Stop for new strokes only. Choose Preview time-lapse for optional playback and confirmation. All recordings skip idle pauses, exclude reference images, trace lines and the app UI, and are saved as separate H.264 MP4 files in Movies/pencilsDown on Android 10 or later (app storage on older devices). Drawing options can share a saved video or save a copy.
- Post locally renders pen strokes as a PNG and adds them to Trending Works. The preview includes sample artists, likes, comments, and follows that persist on the device.
- Select **NSFW** before posting locally to hide the image and caption until someone chooses **Show drawing**.
- Photo import and export use Android's document picker and Android sharing. This build declares no broad storage permission.

## Social backend boundary

The Compose screens use `social/SocialRepository.kt` for publishing, feed access, likes, comments and follows. `LocalSocialRepository` is the on-device implementation. A production implementation would need authenticated accounts, network-backed post and comment storage, artwork hosting, server-side ranking and challenges, moderation and reporting, and push notification delivery with the Android 13+ runtime permission. The community preview and challenge prompt run locally.

## Public drawing gallery

Set **Settings → Pages → Source** to **GitHub Actions** and leave repository Issues enabled. The **Deploy drawing gallery** workflow publishes `docs/` when the gallery or workflow changes on `main`. You can also run it manually on `main` from the Actions tab. The Android Community screen links to the [public gallery](https://mrjohndowe.github.io/pencilsDown/).

To submit from Android, use **Save drawing** to export a PNG, then open the public gallery and choose **Submit a drawing** to attach it. For PENUP, use its Share menu to submit a public artwork link with the artist's handle. Artists can also attach authorized exports. The starter gallery links to official PENUP features and plays three artist showcases through YouTube.

For issue submissions, enable **Settings → Actions → General → Allow GitHub Actions to create and approve pull requests**. The importer picks up drawing submissions when they are opened, edited, or reopened. It also checks for existing open submissions when the importer workflow changes on `main`. To retry a single issue, use **Actions → Import drawing submission → Run workflow** and enter the issue number.

The importer copies the submitted media and opens a gallery pull request for review. Merge that PR into `main` to close the linked issue and deploy the gallery. If GitHub asks you to approve workflow runs on the PR, approve the checks before merging.

Submissions support PNG, JPEG, GIF, WebP, MP4, MOV, and WebM attachments uploaded through the artwork field. H.264 MP4 is recommended for broad browser playback. Each issue has its own directory under `docs/submissions/`. The Pages workflow includes those entries in the deployed gallery.

For a manually curated showcase, add an entry to `docs/drawings.json` with `title`, `artist`, `source` (`pencilsDown` or `PENUP`), and `nsfw` (a JSON boolean). Include at least one of these fields:

- `image` for an authorized PNG, JPEG, or WebP in `docs/artwork/`. Use a path such as `artwork/sunset.png` and provide `alt` text.
- `url` for the public HTTPS original. Use this for PENUP recommendations without an authorized export.
- `youtube` for a public YouTube video ID if the source publishes an embeddable showcase.

An optional `caption` appears with the credit. Review artwork and links for permission and [GitHub's site policies](https://docs.github.com/en/site-policy/acceptable-use-policies/github-acceptable-use-policies) before merging. GitHub issues and published files are public. The NSFW tag hides previews in the gallery and does not restrict access to the underlying files.

## Verification

The debug build passed seven unit tests. On an Android 17 emulator, injected stylus input varied stroke width, finger input left no ink in Pen only mode, and two-finger zoom reached 300%. The eraser exposed the lower layer, imported photo colors stayed unchanged in the tested area, and the thickness slider widened generated sketch lines. Decoding the MP4 confirmed that it contained the newly recorded pen strokes and excluded the sketch guide and earlier ink. On the emulator, the Colors menu saved 50% opacity on strokes, both airbrushes rendered at distinct widths, and two recordings stopped in succession were automatically saved as separate playable files. Physical stylus hardware and older Android versions were outside these test runs.

## GitHub Actions

The Android build and release workflow runs unit tests and uploads a debug APK and checksum on pull requests and updates to main. To publish a new version, update the app version and changelog in a pull request, merge it, then run the workflow on main with the publish option enabled. GitHub creates the matching tag and prerelease from the tested commit.

For signed releases, configure repository Actions secrets `PENCILSDOWN_KEYSTORE_BASE64` (the base64-encoded PKCS12 keystore), `PENCILSDOWN_STORE_PASSWORD`, `PENCILSDOWN_KEY_ALIAS`, and `PENCILSDOWN_KEY_PASSWORD`. Keep and securely back up the same private key for every release; never commit it. The publish run builds and verifies a signed APK, while ordinary pull requests still use the debug build. The drawing menu's Check for updates downloads newer signed releases, checks their checksum, package, version, and signing certificate, and opens Android's installer with user consent. Android may request permission to install apps from this source.

A previously installed debug APK may have a different signing key and cannot be updated by a release signed by another key. Export your drawings and videos before considering an uninstall; uninstalling clears app-local drafts and community data. Do not uninstall if you need the original editable drafts.


## Git handoff for 0.1.3

Create the branch android/v0.1.3 from main on GitHub first, then run the following in PowerShell. The helper stages the listed files, commits, pulls the branch with rebase, and pushes the synchronized branch.

```powershell
Set-Location -LiteralPath 'C:\Users\MrJohnDowe\Documents\Codex\2026-12-01\referenced-chatgpt-conversation-this-is-an\outputs\pencilsDown'
git fetch origin
git switch --track origin/android/v0.1.3
$projectFiles = @(
    'CHANGELOG.md', 'README.md', 'app/build.gradle.kts',
    'app/src/main/java/com/pencilsdown/app/DraftStore.kt',
    'app/src/main/java/com/pencilsdown/app/Drawing.kt',
    'app/src/main/java/com/pencilsdown/app/InkVideo.kt',
    'app/src/main/java/com/pencilsdown/app/MainActivity.kt',
    'app/src/main/res/xml/share_paths.xml'
)
& 'B:\htdocs\gitPush.ps1' -ProjectPath (Get-Location).Path -Files $projectFiles -Message 'Add pencilsDown drawing tools v0.1.3'

```

Open a pull request from android/v0.1.3 into main. Merge it after the build passes, then run Android build and release on main with the publish option enabled.


