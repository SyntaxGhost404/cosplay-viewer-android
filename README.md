# Cosplay for Android

A native Kotlin and Jetpack Compose client for Android 8.0 (API 26) and later. The phone connects to the dedicated Android Cloudflare Worker for all catalog and media requests. The app parses the HTML, renders the interface, manages Saved and downloads, and plays video on the device.

The source contains explicit adult content. The app asks for age confirmation before browsing. This repository includes the Android project, its Worker, fonts and synthetic test data. The APK uses the deployed Worker by default. Users need an internet connection and no Cloudflare credentials.

## Build from a fresh checkout

```sh
git clone https://github.com/SyntaxGhost404/cosplay-viewer-android.git
cd cosplay-viewer-android
```

**Android Studio**. Open this directory, choose JDK 17 for Gradle and install the Android SDK packages below when prompted. Sync the project, select `app` and run it on an emulator or connected device.

**Command line**. Install JDK 17 and the Android SDK command line tools. Set `JAVA_HOME` and `ANDROID_HOME` to those installations. With `sdkmanager` on your path, review the SDK licenses and install the platform and build tools.

```sh
sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;36.0.0" "build-tools;37.0.0"
./gradlew :app:assembleDebug
```

On Windows use `gradlew.bat`. The included wrapper downloads Gradle 9.7.1 and verifies the distribution checksum. Initial dependency resolution needs network access. A system Gradle installation is unnecessary.

The installable debug APK is `app/build/outputs/apk/debug/app-debug.apk`. To install on a device with USB debugging enabled, run `./gradlew :app:installDebug`.

## Android Worker

The app uses `https://cosplay-viewer-android.trinitymoin.workers.dev`. A normal Android build needs no server setup. The separate [Worker](worker/worker.mjs) requires no database or separate service.

* `/v2/pages/` accepts a fixed set of feed, search, story, image and video paths. The Worker fetches the page from `hentai-cosplay-xxx.com` and follows only validated redirects. Kotlin reads titles, publication dates, full album lists and stream choices.
* `/v1/` accepts original files on approved photo and video hosts. It streams the original bytes, preserves signed queries and byte ranges, and disables image transformations. The app uses the original URLs for identity and HLS resolution. Coil, Media3, downloads and manual media links all use the Worker for transport. A failed request never falls back to a direct source connection.
* `/health` returns HTTP 204 and `X-Android-Service: 2`. After a GitHub deployment, `X-Android-Revision` identifies the live commit. Run the live test below to verify upstream access as well.

### Automatic deployment

Every push to `main` triggers [Deploy Android Worker](.github/workflows/worker.yml). It tests the Worker, deploys the current main commit with Wrangler and verifies the commit at [the health endpoint](https://cosplay-viewer-android.trinitymoin.workers.dev/health). Deployments run one at a time. Superseded commits are skipped so an older run cannot roll production back. Pull requests never deploy. The Android build runs independently.

Set `CLOUDFLARE_API_TOKEN` in the repository's GitHub Actions secrets with Workers Scripts edit access for the target account. Only the deployment step receives the secret. No token is bundled with the app. If a deployment fails, check the workflow log and rerun the job for the current commit after fixing the cause.

### Manual setup

To deploy your own instance, use Node.js 22 or newer and an account with Workers access. Review [the configuration](worker/wrangler.jsonc), then run these commands from the project root.

```sh
node --test worker/worker.test.mjs
npx wrangler@4 login
npx wrangler@4 deploy --config worker/wrangler.jsonc
```

If the hostname changes, update `ANDROID_SERVICE` in [MediaTransport.kt](app/src/main/java/dev/trinitymoin/cosplay/MediaTransport.kt) and rebuild. To update the existing service, deploy the Worker with the same name. Keep both path versions available to installed apps. For another deployment, update the workflow's health URL to match. Keep account tokens outside the repository and the APK.

## Using the app

* Browse albums or videos, sort rankings and search by title. Paste a source link in Search or share a link to Cosplay from another app. Supported paths are `/image/<slug>/`, `/story/<slug>/` and `/video/<slug>/`. Android may open ordinary HTTPS links in the browser by default.
* Saved and display preferences live on the device. In Saved, choose **Import or export** to transfer bookmarks as a JSON file. Import adds missing items and preserves existing ones.
* Download an album as an ordered ZIP, save an individual image from the photo viewer, or save the selected original video. Photos retain their original bytes. Playback and downloads select the highest complete rendition by resolution, bitrate and frame rate. Unsupported streams report an error without switching to a smaller version.
* Android 10 and later use `Downloads/Cosplay` by default. Android 8 and 9 use the system folder picker. Background transfers use Android WorkManager. Notification permission is optional. Progress and retry controls remain available in the app.

## Signed release

```sh
./gradlew :app:assembleRelease
bash ci/sign.sh
```

The signing script needs Bash, JDK 17, Android build tools and OpenSSL. It aligns and verifies `build/release/Cosplay.apk` and writes `build/release/SHA256SUMS`. Without a keystore it generates a temporary preview key. Each temporary key is different.

**For updates, keep one private signing key.** Android requires the same application ID and certificate for an in-place update. Back up the key and password separately outside this checkout. If you already have a key, skip key generation and supply your existing path and alias.

```sh
export COSPLAY_KEYSTORE="$HOME/.android/cosplay-release.p12"
export COSPLAY_ALIAS=cosplay
mkdir -p "$HOME/.android"
keytool -genkeypair -keystore "$COSPLAY_KEYSTORE" -alias "$COSPLAY_ALIAS" \
  -storetype PKCS12 -keyalg RSA -keysize 3072 -validity 10000
```

For each release, increment `versionCode` in `app/build.gradle.kts` and sign with that key. These commands read the password without putting it in shell history.

```bash
read -r -s -p "Keystore password " COSPLAY_STORE_PASSWORD
echo
export COSPLAY_STORE_PASSWORD
./gradlew :app:assembleRelease && bash ci/sign.sh
unset COSPLAY_STORE_PASSWORD
```

For a key with a different password, also set `COSPLAY_KEY_PASSWORD`. Android Studio's **Generate Signed App Bundle or APK** can use the same keystore. The release package is `dev.trinitymoin.cosplay.app` and debug adds `.debug`. They can coexist, with separate data. Export Saved before uninstalling or switching signing keys.

## Verification

Run the offline unit suite and lint with JDK 17 and the SDK.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug
```

To check current catalog, search, publication date and media access from this computer, explicitly enable the live test. It reads a reference album and samples original image and playlist bytes in memory.

```sh
./gradlew -PliveSource=true :app:testDebugUnitTest --tests '*LiveSourceTest'
```

For device tests, use a disposable API 35 emulator with `adb` on your path, Bash, Python 3 and FFmpeg with libx264. The script changes the emulator's size, density and font scale. The generated HLS test clip lives only in the test APK.

```sh
bash ci/media.sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
bash ci/device.sh
```

Set `CHECK_SOURCE=true` for the optional live emulator contract. It checks offscreen image decoding and video playback, downloads a complete reference album and video, and deletes temporary media. This can use substantial data. Synthetic fixtures supply every UI capture.

GitHub Actions builds both APKs, runs unit tests, lint, emulator UI and playback checks, and verifies installation on API 26 and 37.2. Pushes and pull requests to `main` use offline fixtures. **Run workflow** offers a separate live check. The APKs under **Artifacts** use temporary runner keys. Keep your own key for regular updates.

## Project map

| Location | Responsibility |
| --- | --- |
| `app/src/main/java/dev/trinitymoin/cosplay/` | Kotlin application and components |
| `Catalog.kt`, `SourceApi.kt`, `SourceHtml.kt`, `Originals.kt` | Canonical links, requests, HTML parsing, publication dates and original media URLs |
| `MediaTransport.kt`, `OriginalMedia.kt`, `OriginalStream.kt` | Worker routing, image decoding through Coil and HLS selection through Media3 |
| `worker/` | Android catalog and media service, deployment configuration and Node.js tests |
| `ViewerModel.kt`, `Library.kt`, `SavedFiles.kt` | Screen state, on-device preferences and bookmark import and export |
| `Download*.kt` | Job scheduling, transfer validation, ZIP packaging and file publication |
| `app/src/main/res/` and `app/src/main/assets/` | Icons, themes, bundled fonts and license |
| `app/src/test/` and `app/src/androidTest/` | JVM and device tests |
| `gradle/wrapper/` and `ci/` | Pinned build tooling, synthetic media generation, signing and checks |

## Troubleshooting

* **SDK location missing**. Set `ANDROID_HOME` or set `sdk.dir` in a local `local.properties` file. Update the SDK command line tools if the minor platform version is unavailable.
* **App not installed**. Check package and certificate compatibility. Keep Saved backed up before removing any installation.
* **HTTP 403 or 429**. Check that the Worker is reachable. If its upstream refused or limited access, wait and retry. The phone needs access only to the Worker.
* **Page unreadable**. Run the live check to distinguish a source markup change from an offline build issue. Parser fixtures in `SourceHtmlTest.kt` cover the expected structure.

Code is distributed under the [MIT license](LICENSE). The [Manrope font license](app/src/main/assets/licenses/Manrope.txt) is bundled with the app.
