# LED Matrix (SPOTLED compatible)

An open source Android app for Bluetooth LED matrix displays, such as LED hats, that use the SPOTLED app.
Tested on a 32x16 hat; the matrix size is read from the device, so other sizes should work.
The original app is no longer available on the Play Store and does not install on recent phones.

**Status: work in progress.** Nothing to download yet.

## What it does
- Scrolling text in red, green, blue, cyan, magenta or white, with speed and brightness.
- Images and GIFs, cropped and converted to the size of the display.
- Display lock: keeps the display connected so nobody nearby can change it.

## Why
The hat still works, the app that drives it does not. This project is an independent app that
talks to the hat over Bluetooth, written from scratch.

## Android only
Releases will be published as APK files in this repository.
New to installing an APK? Follow the [step by step guide with screenshots](docs/install.md).

## Disclaimer
This is an independent project, not affiliated with or endorsed by the maker of the hat or of the
original app. "SPOTLED" is only used to describe compatibility.

## License
GPL-3.0. See [LICENSE](LICENSE).

Part of [App Revival](https://github.com/app-revival): apps rebuilt for devices their makers left behind.
Need an app revived, or a feature the original never had? [Request it here](https://github.com/app-revival/.github/issues/new?template=request-an-app.yml).
