# PhotoStudio for Android: test report

**Evidence:** GitHub Actions runs [47548990293](https://github.com/alirzaalizm-lang/Photo-Studio/actions/runs/47548990293) (commit `32c9b7b`) and [47552734620](https://github.com/alirzaalizm-lang/Photo-Studio/actions/runs/47552734620) (commit `a6a861f`, per-ABI APKs), 5 Dec 2026. Both runs passed all suites below. Every result below comes from that run's logs and its commit comments. Nothing is reported as passing without one.

| Suite | Where | Result |
|---|---|---|
| Engine `.so` build | arm64-v8a, x86_64, armeabi-v7a (NDK, API 24) | ✅ all three built |
| Bridge host tests (real PhotoCraft engine) | x86_64 Linux | ✅ 4 / 4 |
| JVM unit tests (number formatting, Persian digits, colours, bidi isolation) | JVM | ✅ 4 / 4 |
| Debug + release APK build, signature check, 16 KB alignment check | CI | ✅ |
| **On-device instrumentation tests T01–T25** | **Android emulator API 24 (Android 7.0), x86_64** | ✅ **25 / 25** |
| **On-device instrumentation tests T01–T25** | **Android emulator API 34 (Android 14), x86_64** | ✅ **25 / 25** |

## Device measurements (API 24 emulator, from the same run)

- Cold start (`am start -W`): 757–776 ms in run 47548990293, 624–629 ms in run 47552734620 (API 24). On the API 34 emulator, about 2.4 s.
- Release APK sizes: arm64-v8a 30 MB, armeabi-v7a 28 MB, x86_64 33 MB, universal 88 MB.
- Idle memory after launch (TOTAL PSS): about 45 MB.

## The tests (T01–T33)

T01–T24 (`EngineDeviceTest`) run inside the real app process on Android, using the real engine library. They check rendered **pixels**, not just "no error". T25 (`EditorUiTest`) drives the actual Compose UI.

| # | Test | What is checked |
|---|---|---|
| T01 | Engine loads with full command registry | The `.so` loads on Android; the registry contains file/paint/gradient/pattern/type/save commands. |
| T02 | New document | Requested size and background colour, read back from rendered pixels. |
| T03 | Brush stroke, undo/redo | Stroke colour at the stroke centre; undo restores identical pixels; redo re-applies them. |
| T04 | Pressure stroke and eraser | Pressure points accepted; clear-mode stroke removes paint on a pixel layer. |
| T05 | Layers | Add, duplicate, reorder and delete, with layer counts. |
| T06 | Layer opacity, blend, visibility | Pixel changes for each. |
| T07 | Five gradient styles | Linear, radial, angle, reflected and diamond produce five different images. |
| T08 | Gradient stops | Colour stops, opacity stops and reverse. |
| T09 | Gradient fill layer and Gradient Overlay style | |
| T10 | Pattern | Define a pattern, then a pattern fill layer with scale and rotation. |
| T11 | Pattern overlay and fill | Seamless swatch rendering. |
| T12 | Persian and mixed text | Vazirmatn is visible to the engine's font list; Persian and mixed Persian/English text layers render ink. |
| T13 | Selections | Rectangle, lasso and magic wand, plus fill inside a selection. |
| T14 | Transform | Move, scale and rotate. |
| T15 | Image changes | Crop, rotate canvas and resize. |
| T16 | Filters and adjustments | Change pixels. |
| T17 | PSD | Save and reopen keeps the layers. |
| T18 | Project (`.pcraft`) | Save and reopen keeps text editable. |
| T19 | PNG/JPEG export | Files written by the engine decode with Android's `BitmapFactory`. |
| T20 | Android-made images | PNG/JPEG written by Android open in the engine with correct pixels. |
| T21 | Oversized file | Refused with an error, without crashing; the engine stays usable afterwards. |
| T22 | Viewport render | Never upscales; region crops are correct. |
| T23 | Swatch previews | Leave the user's document untouched. |
| T24 | Errors and memory | Bad commands return errors, not crashes; `trimMemory` works. |
| T25 | UI flow | The home screen shows "© 2026 Alireza"; launch, create a 600×400 document, draw with a finger swipe, undo, open the Layers/Gradient/Pattern/Export panels. |
| T26 | Persian letters join | Four joined BEH render clearly narrower than four ZWNJ-separated (isolated) BEH, checked on both the engine and Android. |
| T27 | Persian and mixed text match Android | The engine's rendering of "سلام دنیا" and "گرافیک PhotoStudio ۱۴۰۵" in Vazirmatn is compared with Android's own rendering (HarfBuzz shaping, ICU bidi) using an ink-profile correlation. It must be > 0.7 and clearly above the mirrored order, which catches wrong shaping and wrong right-to-left order. |
| T28 | Save through content URIs | PNG, JPEG, PSD and `.pcraft` are written through a `content://` URI (the same `ContentResolver` path the SAF save dialog uses). PNG/JPEG decode with the stroke intact. |
| T29 | Open from a content URI | A PSD read through `content://` keeps its layers, and the display name is resolved. |
| T30 | Autosave recovery | An autosave plus its metadata are listed as recoverable after the session dies; reopening keeps the Persian text layer; clearing removes it. |
| T33 | Two-finger layer transform (UI) | With the Move tool, a real two-finger pinch on the canvas commits a Free Transform step on a painted layer. |
| T32 | Font import | A TTF registered at runtime renders a Persian/English text layer; a non-font file is refused. |
| T31 | Brush presets | The engine ships presets, a stroke with a preset paints, and an unknown preset is an error rather than a crash. |

## Not verified (honest gaps)

- **No physical phone has been tested**, only emulators (x86_64). arm64 and armeabi-v7a builds compile and are packaged, but no test has run on an ARM device.
- **Low-end performance is not measured.** There are no timings for large documents or slow devices, and no test on a real 2–3 GB RAM phone.
- **The system picker UI itself is not automated.** The `content://` read/write paths behind it are (T28–T29). Rename/delete use `DocumentsContract` and need a real documents provider, so they are not covered by automated tests.
- **Persian shaping is checked against Android's renderer (T26–T27), not by a human.** A native reader should still review typographic quality, such as kerning and diacritics.
- **PSD compatibility with Photoshop is untested.** Round-trips stay inside the engine; see upstream gap G1 in [KNOWN_LIMITATIONS.md](KNOWN_LIMITATIONS.md).
