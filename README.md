# Circle Select

An Android app in the spirit of Circle to Search that works on any phone, de-Googled ones included. Open it over any screen, then:

1. **Select text:** long-press a word and drag, tap a word, or scribble along a line. Copy, select all, share or Search.
2. **Copy an image:** circle anything, then Copy image puts exactly the framed area on the clipboard as a PNG.
3. **Remove the background:** circle it (or just tap the object), then Remove background and Copy cutout gives a transparent PNG. The object is found with a light scan, its edge is traced in colour, and it lifts off the screen.
4. **Search:** selected text or a circled image opens the engine's results in a sheet over the screen. Drag it up for full screen or open it in the browser; Back closes the sheet.

A thin blue-violet ring follows the screen's own rounded corners while Circle Select is open (Android 12 and newer report the corner radius; older phones get 28 dp). It stays still when the system's Remove animations setting is on.

Everything else runs on the phone. The network is used for the one-time model downloads and for Search, which sends only the text or the circled area (the cutout on white when it's shown), only when you tap Search, and only to the engine picked in settings:

- **Text:** DuckDuckGo (default), Google, Brave Search, Startpage, or a custom address with `%s`.
- **Image:** Bing Visual Search (default), Google Lens (in the browser, no Google app needed), Yandex Images or TinEye. The first image search asks before sending, until you tick Don't ask again. The image goes through the engine's own upload form, as JPEG with its longest side at most 1600 px.

## Opening it

- **Quick Settings tile** or the **accessibility button**, once the Circle Select accessibility service is on. The service only takes a screenshot when you ask; it reads no window content.
- **Hold the power or home button**, with Circle Select as the default digital assistant ("Use screenshot" on).

## How it works

| Step | What runs |
| --- | --- |
| Capture | `AccessibilityService.takeScreenshot`, or the assistant session's screenshot |
| Text | PP-OCRv4 detection + recognition (ONNX Runtime, CPU). Words get their own boxes from the recognizer's time steps |
| Cutout | MobileSAM: the circled area (plus a margin) is encoded at 1024 px and the frame is the box prompt; a tap is a point prompt on the whole screen. The mask is cleaned (specks, holes), upscaled with the logits and softened by a pixel |
| Clipboard | PNG in the app cache, shared through a FileProvider |

The engine is the plain-JVM `:core` module, so it is unit-tested on a desktop JVM; CI also runs the real models on synthetic screenshots. The Android app is `:app` (Kotlin, Jetpack Compose).

## Models

Downloaded on first use into app storage and checked by size and SHA-256:

- **Text recognition**, about 15 MB: PP-OCRv4 (PaddleOCR, Apache-2.0) as ONNX from the RapidOCR 1.4.4 wheel on PyPI (Apache-2.0).
- **Background removal**, about 45 MB: MobileSAM (Apache-2.0) as ONNX from huggingface.co/Acly/MobileSAM (MIT).

## Building

CI builds a debug APK and a release APK through the flake (artifact `circle-select-apk`). Both are signed with the test key in `app/signing/`, the same for every build, so a newer APK installs over an older one; the version code is the commit count. Replace the key with a private one before publishing the app anywhere.

On NixOS (or anywhere with Nix and flakes): `nix run .#apk` builds both APKs with the Android SDK and JDK from `flake.nix`, and prints where they are. `nix run .#install` builds the release APK and installs it on a phone connected over adb. `nix develop` gives a shell with the same tools, adb included, for running `./gradlew` yourself.

Elsewhere, with the Android SDK installed: `./gradlew :app:assembleDebug`. Engine tests with the real models: `MODELS_DIR=/some/folder ./gradlew :core:test`.

Android 11 (API 30) or newer.
