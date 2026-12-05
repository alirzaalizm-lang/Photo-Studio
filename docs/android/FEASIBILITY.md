# Graphix Studio for Android: feasibility and architecture decision (Phases 1–2)

**Graphix Studio** is an independent Android port. It is not affiliated with or endorsed by PhotoCraft or the ArtCraft Team. Their names are used only to credit the engine. ArtCraft's name, wordmark and logos are trademarks and are not used (upstream `NOTICE`, `docs/brand/LICENSE-brand.txt`).

Upstream analysed: <https://github.com/storytold/photocraft> at commit `120b95757ac3939a8023049ad4bd1debf2418057` (5 Dec 2026, workspace version 0.23.1, early alpha). It is pinned as the git submodule `upstream/photocraft` and is **not modified**.

## 1. What upstream is

| Area | Finding |
|---|---|
| Language/toolchain | Pure Rust, edition 2024, toolchain pinned to 1.100.0 (`rust-toolchain.toml`). `unsafe_code = "forbid"` workspace-wide. |
| UI | `crates/ui-egui` (~376 k lines) plus `apps/photocraft` (eframe 0.37 + wgpu 30). Forks of egui and winit are pinned through `[patch]`. |
| Engine | `photocraft-engine` is a facade over `engine-core`, `engine-paint` and `engine-vector` (~224 k lines in engine-core alone). It holds a command registry of **1,145 commands** (`Session::execute(id, json)`), the same API used by the desktop menus, the CLI and the MCP/automation server. |
| Compositing | `photocraft-compose` is a CPU compositor covering layers, masks, blend modes, adjustment and fill layers, layer styles, patterns and gradients. It also has a banded `render_reduced_rect` for downscaled views. |
| File I/O | `photocraft-io` covers PSD/PSB, PNG, JPEG, TIFF, WebP, ORA, KRA, XCF, PDN, SVG, PDF, raw and more. `photocraft-format` handles the native `.pcraft` format. |
| Text | parley 0.11 (complex scripts and the Unicode bidi algorithm) and fontique. Upstream says its text engine handles RTL (`docs/localization-parity.md`). |
| Android support | **None.** No Android code, target or CI exists upstream. |
| License | `MIT OR Apache-2.0` (`LICENSE-MIT`, `LICENSE-APACHE`, `NOTICE`, `ATTRIBUTION.md`). Bundled third-party assets carry their own licenses (Inter and JetBrains Mono under OFL-1.1, Lucide under ISC, SCOWL, libfacedetection under BSD-3). |

### Platform blockers found in upstream code

- The desktop app (`apps/photocraft`) depends on `eframe` with `wayland`/`x11`, `rfd`, `arboard`, `craft-update`, `x11rb` and `photocraft-tablet`. These are desktop-only.
- `engine-core::memory::detect_physical_memory()` returns `None` on `target_os = "android"`. The supported override is `PHOTOCRAFT_RAM_MB`, which the app sets from `ActivityManager.MemoryInfo.totalMem` (half of it, see `GraphixApp.kt`).
- `std::env::temp_dir()` on Android is `/data/local/tmp`, which apps cannot write to. The app sets `TMPDIR` to its cache directory.
- The font catalog (`craft-libs/font-catalog`) has `Os::None` on Android, so it scans no system font folders. It does read the font store at `CRAFT_FONT_STORE`, and the app installs Vazirmatn (a Persian font, OFL-1.1) there. Whether the catalog actually picks it up is checked on device by test T12.
- `malloc_tuning` applies to glibc only and is a no-op on Android's bionic. This is harmless.

## 2. Option A vs Option B

**Option A** runs the upstream eframe/egui app on Android through `android-activity`/winit.

- The UI is a desktop workspace: a menu bar, docked panels, mouse/keyboard shortcuts and hover affordances. Making it usable on a phone means rewriting large parts of a ~376 k-line UI crate, which is not "platform code kept isolated".
- Desktop-only dependencies (rfd, arboard with wayland, craft-update, x11rb, the tablet crate) would need to be cfg'd out across the app and UI crates. That means patching upstream.
- The pinned winit fork (`storytold/winit`) has no tested Android path. wgpu on low-end Android GPUs (Mali/Adreno on Vulkan 1.0 or GLES only) is a further risk.
- System integration (Storage Access Framework, share sheet, per-app language, back gesture, IME for Persian) would need custom JNI glue anyway.

**Option B (chosen)** keeps the PhotoCraft Rust engine unmodified and adds a native Kotlin/Jetpack Compose UI connected through a thin JNI bridge.

- It reuses everything below the UI: commands, compositor, file formats, text, history, presets.
- The phone UI is designed for touch: bottom sheets, a maximised canvas, and two-finger pan and zoom.
- Android system services are used directly: SAF, FileProvider sharing, AppCompat per-app locales, `onTrimMemory`.
- Platform code stays isolated: `rust/graphix-bridge` (Rust) and `android/` (Kotlin). Upstream stays byte-for-byte untouched.

## 3. How Option B is built

```
android/ (Kotlin, Compose)                rust/graphix-bridge (Rust, overlaid into upstream as apps/graphix-bridge)
  Engine.kt ── JNI ──► jni_exports.rs ──► lib.rs: Bridge { photocraft_engine::Session }
   (single engine thread, 64 MB stack)          ├─ run(id, json)          → Session::execute (same registry as desktop)
                                                ├─ open_file(path)        → photocraft_io::import_file / photocraft_format
                                                ├─ render(rect, w, h)     → photocraft_compose::render_reduced_rect
                                                └─ swatch(fill cmd)       → temp doc + layer.newFillLayer.* + render
```

- **No editing logic in the bridge.** Every edit is an engine command id with JSON parameters, exactly as the desktop dispatches them. Replies are `{ok, result, revision, documents}` or `{ok:false, error}`.
- **Unsafe code is confined.** `jni_exports.rs` is the only module that uses it, for `#[unsafe(no_mangle)]` and one `set_var` at start-up. Every export runs inside `catch_unwind`, so a Rust panic becomes an error message instead of a process abort.
- **Build integration.** `scripts/build-rust-android.sh` copies the bridge into the pinned upstream checkout as `apps/graphix-bridge` (upstream's workspace already globs `apps/*`). It then builds with upstream's own `Cargo.lock`, `[patch]` table and toolchain, using `cargo-ndk`. Profile overrides are passed as env vars, not edits: LTO off and 16 codegen units to fit CI memory, symbols stripped. The linker uses `-z max-page-size=16384` for Android 15's 16 KB page devices.
- **Files.** The engine reads and writes paths. SAF documents are copied to the app cache, opened by the engine, written by the engine (`file.saveACopy`), then streamed to the user's chosen URI. **No storage permission is requested.**
- **Rendering.** The canvas asks for exactly the visible document rectangle at screen resolution. A low-resolution full-document "overview" frame sits underneath so panning never shows empty space. The engine never upscales (zooming past 100 % uses nearest-neighbour on the GPU). Frames are capped at 4096 px per side, or 1536 px in low-memory mode.

## 4. Minimum SDK: API 24 (Android 7.0)

This is not an arbitrary choice:

1. **It is the lowest level this project builds against and tests on.** The `.so` is linked with `ANDROID_PLATFORM=24`, and CI runs the instrumentation suite on an **API 24** emulator as well as API 34.
2. The dependencies would allow lower. The Rust std Android targets support API 21, Jetpack Compose supports 21, and AppCompat's per-app language backport works from 21. API 21–23 is not offered only because nothing verifies it: no emulator run, no symbol audit of the `.so` against API-21 bionic. 32-bit file-offset functions (`*64` variants, `preadv`/`pwritev`) and some bionic symbols only exist from API 24.
3. It covers the overwhelming majority of active devices.

To lower it later, set `ANDROID_PLATFORM=21`, rebuild, check `llvm-readelf --dyn-syms` for unresolved symbols, and add API 21 to the emulator matrix.

`targetSdk`/`compileSdk` is 35.

## 5. ABIs

| ABI | Status | Notes |
|---|---|---|
| arm64-v8a | built in CI, shipped | Primary target (practically every phone since ~2017). |
| x86_64 | built in CI, shipped | Emulators and Chromebooks; the CI device tests run here. |
| armeabi-v7a | built in CI (experimental job), shipped when it builds | 32-bit ARM, for old and low-end devices. The engine's memory budgets assume 64-bit address space, so large documents are more likely to be refused on 32-bit. **Not tested on a device.** |

## 6. Licenses and assets

- PhotoCraft is `MIT OR Apache-2.0`. Its `NOTICE` and both license texts ship in the app (`assets/licenses/NOTICES.txt`) and in `licenses/`.
- **The dependencies do not all share PhotoCraft's license.** CI generates `RUST_CRATES.txt` from `cargo metadata`. It lists every crate in the bridge's normal-dependency closure for `aarch64-linux-android`, with its declared license expression, and ships in the APK's licence screen.
- Vazirmatn font: SIL OFL-1.1 (`licenses/OFL-Vazirmatn.txt`). It is bundled unmodified, under its original name.
- Gradle wrapper: Apache-2.0. AndroidX, Compose, Kotlin and coroutines: Apache-2.0.
- The app icon is original vector art, with no ArtCraft or PhotoCraft marks.

## 7. Seamless pattern tiling

This already exists upstream. `photocraft-compose/src/pattern.rs` renders patterns so that "scaled ones stay seamless", and `filter.other.offset` with `undefinedAreas: "wrap"` is upstream's offset filter for checking tile seams. Graphix Studio adds nothing new here. The Pattern panel's large preview is rendered by the engine's own pattern fill, and an "Offset ½" button runs the upstream filter.
