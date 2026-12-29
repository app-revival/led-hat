# LED Matrix (SPOTLED compatible)

An open source Android app for Bluetooth LED matrix displays, such as LED hats, that use the SPOTLED app.
Tested on a 32x16 hat; the matrix size is read from the device, so other sizes should work.
The original app is no longer available on the Play Store and does not install on recent phones.

**[Download the latest version](https://github.com/app-revival/led-hat/releases/latest)** (Android 8 or later)

<p>
  <img src="docs/images/hat.jpg" alt="LED hat scrolling the word HELLO in magenta" height="420">
  <img src="docs/images/app.png" alt="LED Matrix app connected to the hat" height="420">
</p>

## What it does
- Scrolling text in red, green, blue, cyan, magenta or white, with speed and brightness.
- Images and GIFs, cropped and converted to the size of the display.
- Display lock: keeps the display connected so nobody nearby can change it.

## Why
The hat still works, the app that drives it does not. This project is an independent app that
talks to the hat over Bluetooth, written from scratch.

## Android only
The app is an APK file on the [Releases page](https://github.com/app-revival/led-hat/releases).
New to installing an APK? Follow the [step by step guide with screenshots](docs/install.md).

## Disclaimer
This is an independent project, not affiliated with or endorsed by the maker of the hat or of the
original app. "SPOTLED" is only used to describe compatibility.

## License
GPL-3.0. See [LICENSE](LICENSE).

Part of [App Revival](https://github.com/app-revival): apps rebuilt for devices their makers left behind.
Need an app revived, or a feature the original never had? [Request it here](https://github.com/app-revival/.github/issues/new?template=request-an-app.yml).
