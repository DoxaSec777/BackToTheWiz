# BackToTheWiz

*Back to 2012: the Galaxy S3 look, on your current phone.*

A recreation of the Samsung Galaxy S3 user interface (TouchWiz on Android 4.3) for modern
Android phones. Developed and tested on a Pixel 9 Pro XL running GrapheneOS.
No root required; the system UI is not replaced.

## Features

- **Launcher**: S3 home screen, dock, app drawer, folders, widgets, page overview,
  wallpaper picker, S3 icon mapping (component → package → default-app role → app name).
- **S3 status bar**: system-wide overlay via an accessibility service (it reads no window
  content). Signal, network type with activity arrows, Wi-Fi, battery/charging levels,
  Bluetooth, silent/vibrate, alarm, notification icons. Silent notifications are hidden.
- **S3 notification panel** (optional, enable it in the launcher settings): quick toggles,
  brightness slider with Auto, notification list with swipe-to-dismiss, Clear and tap-to-open,
  grid view and an edit page to reorder toggles (minimum 5 active, 10 by default), as in 4.3.
- **S3 weather clock widget**: AccuWeather-style look, data from Open-Meteo (only the chosen city
  is sent).
- **Windy Weather**: animated live background inside the launcher (Rust palettes/perspective,
  Kotlin canvas renderer, about 30 fps, 15 fps in battery saver).
- **S3 Clock app** (separate APK): alarm, world clock, stopwatch, timer, desk clock.
- **`toggles` helper app** (targetSdk 28): lets the panel switch Wi-Fi and Bluetooth directly,
  which newer target SDKs no longer allow. Only apps signed with the same key may use it.

Kotlin for the Android UI, Rust for the core (layout profile, workspace model, weather parsing,
icon shadows, Windy geometry) via JNI.

## Graphics are not included

The S3 graphics, icons and fonts are **not** part of this repository. `tools/tw-assets` generates
them at build time from an S3 firmware (GT-I9300, Android 4.3) that you obtain yourself and
unpack/decode into `firmware-work/` (see `theme/assets.toml` for the expected paths).
Without these files the project does not build completely.

## Repository layout

- `core/twcore/`      Rust core (`cargo test`)
- `launcher/`         Android project (Gradle, compileSdk 37, minSdk 26): modules `app`, `clock`, `toggles`
- `tools/tw-assets/`  Rust tool that extracts and converts the firmware graphics
- `theme/`            Mapping of firmware files to app resources
- `docs/`             Technical notes (e.g. notification panel reference measurements)
- `build_all.sh`      Rust tests, cargo-ndk, Gradle build, optional install/screenshot
- `build_clock.sh`    Builds the clock app
- `*_test.sh`, `verify_*.py`  Emulator tests (Python scripts need Pillow); output goes to `backup/`

## Requirements

- Linux, Android SDK in `~/Android/Sdk` with NDK 29.0.14206865, JDK 21
- Rust with `cargo-ndk` and the targets `aarch64-linux-android` and `x86_64-linux-android`
- adb

## Build and install

    bash build_all.sh                                   # build and run tests
    bash build_all.sh --install                         # also install on emulator-5554
    bash build_all.sh --install --serial <adb-serial>   # install on a real device

Then on the device:

1. Choose the TouchWiz launcher as the default home app.
2. Enable the accessibility service "TouchWiz-Statusleiste" and notification access.
3. Optional: launcher settings → "S3-Benachrichtigungsfeld" to enable the S3 notification panel.

The app UI is German, like the original firmware this was built from.

## Emulator

AVD with `system-images;android-37.0;default;x86_64`, device `pixel_9_pro_xl`, serial `emulator-5554`.
Notification panel tests: `panel_test.sh setup|notif|open|shot NAME|dump|close`.
On a real device: `PIXEL_SERIAL=<adb-serial> bash pixel_panel.sh save|restore|state|...`
(`save`/`restore` snapshot Wi-Fi, Bluetooth, ringer, Do Not Disturb, rotation and brightness).

## Limitations

- Status bar and notification panel are overlays, not a replacement of the system UI.
  Over other apps the system takes the pull-down gesture; the panel then opens anyway and closes
  the system shade. A two-finger pull opens the system shade on purpose.
- VPN, hotspot, NFC and location do not have their own status icons yet.
- Ringer/Do Not Disturb and brightness need the corresponding Android permissions.
- Code comments are mostly in German.

## Disclaimer

Unofficial fan project, not affiliated with or endorsed by Samsung. "Samsung", "Galaxy" and
"TouchWiz" are trademarks of Samsung Electronics.
