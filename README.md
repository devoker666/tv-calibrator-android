# TV Calibrator for Android

An independent, non-commercial Android port of [TV Calibrator by Slidebean](https://github.com/slidebean/tv-calibrator).

Calibrate your TV's picture with your phone. The phone's camera is the meter, and the test patterns are videos you play on the TV. You make every change with the TV's own remote; the app tells you which control to move and by how much.

This port is not made by, endorsed by or affiliated with Slidebean. It has its own name and icon, and leaves out the parts of the iPhone app that belong to Slidebean's channel (video notifications, newsletter and social links, branding).

## What's here

| Folder | What it is |
|---|---|
| `calibration-kit/` | The engine, pure Kotlin (no Android). A file-for-file port of upstream's `CalibrationKit`, checked against upstream's own test fixtures. |
| `app/` | The Android app: Kotlin, Jetpack Compose, Camera2 RAW capture. |
| `upstream/` | Not in this repo. A clone of the iPhone app for reference (`git clone https://github.com/slidebean/tv-calibrator upstream`). |

Everything the iPhone app does for calibration is ported: the guided steps (Set up → Before → Bright end → Dark end → Check → Colours → After), the 10/20-point fine-tune with its point finder, the live meter, the demo screen, results and export, menu paths for 11 TV brands, and Lab mode.

## Status

- The engine passes upstream's own test fixtures (21 tests).
- The whole app has been run end to end on an emulator with the demo screen: every guided step, the point finder and fine-tune, results, sharing and export.
- **The real camera path has not been run on a physical phone yet.** On the emulator it got as far as opening the camera, showing the viewfinder, delivering RAW frames at the requested exposures and (correctly) rejecting a darkness measurement that wasn't dark. An accepted darkness measurement, test readings and measuring a real TV are untested.
- Lab mode pairing and profile import are written from the protocol and file formats, and untested against a real Mac.

## Accuracy: read this first

The iPhone app turns raw camera numbers into real colour with a matrix **measured per phone model against a professional colorimeter**. No such profiles exist for Android phones yet.

Until a phone has one, this app builds an **approximate profile** from the colour matrices the phone publishes about its own sensor (the same data it writes into DNG files), and a brightness scale from the exposure equation. In practice:

- White balance, gamma and colour errors are judged relative to the TV's own white, and are usable, though less exact than a trained profile. Treat differences under about 3 dE as noise.
- Absolute brightness (cd/m²) is a rough estimate. HDR tone-curve (PQ) tracking depends on it, so read HDR brightness results with caution.
- The app labels the profile "approximate" wherever it shows results.

**Without a colorimeter:** Settings › Camera profile › "Make a profile with a reference display" uses a laptop with a factory-calibrated screen (a MacBook on its built-in "Color LCD" profile, say) as the reference. The phone serves a web page of sRGB patches to the laptop's browser, reads each one, and fits its own matrix. This is better than the sensor-based guess for white balance on LED and QLED TVs, still roughly 3 dE at best, and weaker on OLED. Brightness comes from the nits figure you enter (about 500 for a MacBook Air at maximum). This feature is not in upstream, and the patch run itself has not been tried on a real phone yet.

To get a real profile for your phone you need a colorimeter and a Mac: run upstream's Mac lab tool (`upstream/mac-lab`), pair the phone in **Settings › About › Lab mode**, train, export the profile and import it in **Settings › Camera profile**. The lab protocol is the same one the iPhone app speaks. This path is implemented from the protocol but hasn't been tried against a real Mac yet.

## Phone requirements

- Android 8.0 or later.
- A back camera that supports RAW capture with manual exposure (Camera2 `RAW` and `MANUAL_SENSOR`). Most mid-range and flagship phones do; the app says so plainly if yours doesn't. The demo screen works on any phone.

## Pattern videos

The patterns are videos played on the TV (YouTube for SDR and HDR10, files on a USB stick for HDR10+ and Dolby Vision). Upstream hasn't published most of them yet, so the links the app ships with are mostly empty. You can:

- generate them yourself with `upstream/tools/make_pattern_videos.py` and `make_hdr_training.py` (Python, numpy, Pillow, ffmpeg), then play them from USB or upload them somewhere, and
- paste your own links in **Settings › Pattern videos**, which then appear on each step's "play this video" card.

## Building

```
git clone https://github.com/slidebean/tv-calibrator upstream   # optional, reference only
./gradlew :calibration-kit:test      # the engine against upstream's fixtures
./gradlew :app:assembleDebug         # app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17 and the Android SDK (platform 36). Optional: `-Ptvcal.server=https://your.host/` points the app at a copy of upstream's `server/` folder for profile and link updates; without it the app is fully offline.

## Licence and credit

The code is a derivative of TV Calibrator by Slidebean and is released under the same licence, [CC BY-NC 4.0](LICENSE): free to use, change and share for non-commercial purposes, with credit. The success chime (`app/src/main/res/raw/success.wav`) and the TV-brand menu texts come from upstream unchanged.

"Slidebean", its logo and the iPhone app's icon are Slidebean's trademarks and are not used here.
