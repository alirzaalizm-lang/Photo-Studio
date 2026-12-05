# Installing and building PhotoStudio for Android

## Install a CI-built APK

Every push to the branch builds APKs from source in GitHub Actions, in the **Android** workflow.

1. Open the latest *Android preview* pre-release on the repository's **Releases** page, or the Actions run artifact named `apks`.
2. Download the file for your phone:
   - `PhotoStudio-arm64-v8a-release.apk`: almost every phone made since about 2017.
   - `PhotoStudio-armeabi-v7a-release.apk`: old 32-bit phones (experimental).
   - `PhotoStudio-universal-release.apk`: works on every device but is the largest download.

   `PhotoStudio-universal-debug.apk` can be installed beside the release build; it uses the id `com.alireza.photostudio.debug`.
3. Check it against `SHA256SUMS.txt`, if you like.
4. On the phone, open the APK and allow "Install unknown apps" for your browser or file manager when Android asks.

Requirements: Android 7.0 (API 24) or newer; an arm64-v8a, x86_64 or armeabi-v7a (experimental) CPU. The app asks for **no permissions**.

With `adb`:

```sh
adb install -r PhotoStudio-arm64-v8a-release.apk
```

If an install fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, the installed copy was signed with a different (throwaway CI) key. Uninstall it first. Your projects live in app storage, so export them before uninstalling.

## Build from source

You need:

- JDK 17
- Android SDK (platform 35, build-tools)
- Android NDK r27+
- rustup
- `cargo install cargo-ndk`

```sh
git clone --recurse-submodules https://github.com/alirzaalizm-lang/Photo-Studio
cd Photo-Studio
(cd upstream/photocraft && rustup toolchain install && rustup target add aarch64-linux-android x86_64-linux-android)
export ANDROID_NDK_HOME=/path/to/ndk
ABIS="arm64-v8a x86_64" OUT=android/app/src/main/jniLibs ./scripts/build-rust-android.sh
cd android
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

Notes:

- A full engine build takes roughly 10 minutes per ABI on a GitHub runner and needs about 6 GB of RAM.
- To restrict the ABIs packaged into the APK, use `GRAPHIX_ABIS=arm64-v8a ./gradlew assembleDebug`.

### Release signing

`app/build.gradle.kts` reads its signing config from either source:

- the environment variables `GRAPHIX_KEYSTORE`, `GRAPHIX_KEYSTORE_PASSWORD`, `GRAPHIX_KEY_ALIAS` and `GRAPHIX_KEY_PASSWORD`;
- `android/keystore.properties`, with the keys `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. This file is git-ignored; never commit it.

Then run:

```sh
./gradlew assembleRelease
```

For CI, add the repository secrets `GRAPHIX_KEYSTORE_B64` (the base64 of the .jks file), `GRAPHIX_KEYSTORE_PASSWORD`, `GRAPHIX_KEY_ALIAS` and `GRAPHIX_KEY_PASSWORD`.

### Tests

Host tests run the bridge on the real engine with no device:

```sh
cp -R rust/graphix-bridge upstream/photocraft/apps/graphix-bridge
(cd upstream/photocraft && cargo test -p graphix-bridge)
```

JVM unit tests:

```sh
(cd android && ./gradlew testDebugUnitTest)
```

On-device tests (T01–T25) need a connected device or emulator:

```sh
(cd android && ./gradlew connectedDebugAndroidTest)
```
