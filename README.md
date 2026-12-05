<p align="center"><img src="docs/android/icon.png" width="128" alt="PhotoStudio icon"></p>

# PhotoStudio

**Professional photo and graphic design editor for Android.**
© 2026 Alireza. Designed and developed by Alireza.

PhotoStudio is a native Android app (Kotlin + Jetpack Compose) built on the open-source
[PhotoCraft](https://github.com/storytold/photocraft) Rust image engine, used unmodified through a JNI bridge.
It offers layers, brushes, gradients, patterns, text (including Persian), selections and transforms,
and opens and saves PSD/PNG/JPEG/TIFF and project files. It works fully offline and asks for no permissions.
The UI is in English and Persian (فارسی).

> Status: **alpha**. See [docs/android/TEST_REPORT.md](docs/android/TEST_REPORT.md) for what has been verified on Android
> and [docs/android/KNOWN_LIMITATIONS.md](docs/android/KNOWN_LIMITATIONS.md) for what has not.

- Install / build: [docs/android/INSTALL.md](docs/android/INSTALL.md)
- Architecture and feasibility: [docs/android/FEASIBILITY.md](docs/android/FEASIBILITY.md)
- APKs: the *Android preview* pre-release on the Releases page (built by GitHub Actions from this source)

## Credits and licences

- PhotoStudio app, Android UI, JNI bridge, icon: © 2026 Alireza.
- Image engine: PhotoCraft, Copyright (c) 2026 ArtCraft Team and the PhotoCraft contributors, MIT OR Apache-2.0
  ([licenses/](licenses/)). PhotoStudio is an independent project and is **not affiliated with or endorsed by** PhotoCraft or the ArtCraft Team.
- Vazirmatn font: SIL Open Font License 1.1. Further third-party notices are in the app (Settings › About › Licences)
  and in [NOTICE](NOTICE).
