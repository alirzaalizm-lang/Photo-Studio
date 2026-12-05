# PhotoStudio for Android: known limitations

This status is honest as of the commit that contains this file. Anything not listed in [TEST_REPORT.md](TEST_REPORT.md) as passing on a device should be treated as unverified.

## Inherited from upstream PhotoCraft (alpha 0.23.1)

The upstream gap list is `upstream/photocraft/docs/gaps.md`. Engine behaviour on Android is the same as on the desktop. That includes:

- **PSD fidelity (upstream G1).** PSDs written by the engine are not always accepted by Photoshop, and Photoshop-authored files do not always render identically. In upstream's corpus, 190 of 258 Photoshop oracles match (74 %).
- **Engine messages are English (upstream G13).** Errors and warnings produced by the engine itself, such as "layer is locked", arrive in English even in the Persian UI. The app's own text is fully translated.
- **Interactive performance (upstream G2).** The engine composites on the CPU. On large documents, filters and full-document operations can take seconds on low-end phones. A progress indicator is shown and the UI stays responsive.

## Android-specific

| Area | Limitation | Why / alternative |
|---|---|---|
| Live brush preview | Strokes are drawn as an overlay while the finger moves and committed to the engine when it lifts. Pixel-exact results appear after the commit, typically 50–300 ms later. | The engine's `paint.stroke` command takes a whole stroke. Incremental dab streaming would need upstream engine API changes. |
| Brush engine | Uses `paint.stroke` with size, hardness, opacity, flow, pressure and erase. The engine's **brush presets** can be picked, and Photoshop **.abr** brushes can be imported (Brush › Properties). Editing a brush's dynamics, such as scattering or texture settings, is not exposed on the phone. | That needs a phone-sized Brush Settings panel. The engine commands (`tools.setBrush`) already exist. |
| Text | Text layers are created with `type.create` (font, size, colour, alignment). There is no on-canvas text caret editing: you edit via a dialog. Persian and mixed RTL/LTR text are shaped by the engine (parley). | On-canvas IME composition over an engine-rendered layer needs a custom input connection. |
| Fonts | Vazirmatn (bundled) and the engine's built-in fonts, plus any **TTF/OTF/TTC the user imports** (Text tool › Import font). Imported fonts are kept in app storage and re-registered at every launch. Android system fonts are not scanned. | Upstream's font catalog has no Android OS path (`Os::None`). |
| Transform | Numeric transform (scale, rotate, flip, rotate by 90°), plus a **two-finger on-canvas transform** with the Move tool: pinch to scale, twist to rotate, drag to move, with a live outline and readout, committed as one engine `edit.transform` step. There are no corner handles for non-uniform scaling, skew or perspective. | Non-uniform scaling and perspective need draggable corner handles, which are planned. The engine already accepts `quad` corners. |
| Selections | Rectangle, ellipse, lasso (freehand), magic wand, all/none/invert. Quick-select, select-subject and other AI selections are not exposed. | Upstream AI features are optional or partial (G15). |
| Adjustments/filters | A curated subset of the engine's adjustment and filter commands is available on the phone, in the Adjust panel. The engine has many more. | Each needs a parameter UI. They can be added without engine changes. |
| History | Linear undo/redo, and undo-to-a-point (repeated `edit.undo`). | Upstream has no "jump to history state" command. |
| Pen/stylus | Pressure from Android `MotionEvent` (S Pen, USI) is passed to strokes. Tilt and barrel buttons are ignored. | |
| GPU | Rendering is CPU only, so there is no GPU requirement or GPU crash risk. | The wgpu path is part of the desktop UI, which this port does not use. |
| armeabi-v7a | Built, but **not tested on a device**. Large documents are refused earlier because of the 32-bit address space. | |
| Memory limits | Documents beyond the device budget are **refused with a message**, never opened partially. The budget is ¼ of RAM in low-memory mode and ½ of RAM normally. PSDs over the PSD budget offer a "try anyway" confirmation. | The alternative is a crash, which is never acceptable. |
| Release signing | Without the repository secrets (`GRAPHIX_KEYSTORE_B64`, …), CI signs release APKs with a throwaway key generated per run. A later build cannot update an installed one, so you must uninstall first. | Add the four secrets to keep one release key. |
| Play Store | Not published. | |
