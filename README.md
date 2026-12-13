# K18 watch revival

Custom firmware and an Android companion app for the "K18" retro smartwatch
(advertises as `KW18`, Telink TLSR82xx). The original vendor app (AdorHealth) and its server are dead.

Documentation lives in the Obsidian vault: `..\HenriqueNotas\K18\` (start at *K18 Overview*).

## Layout

| Path | What |
|---|---|
| `tools/k18tool/` | PC test console that talks to the watch over Bluetooth |
| `tools/sync_wiki.py` | publishes the Obsidian notes to the GitHub wiki |
| `firmware/` | custom firmware (not started yet) |
| `android/` | RetroWatch Android app (Kotlin, Jetpack Compose). `protocol/` is a plain Kotlin module with the watch protocol and its tests |
| `backup/` | stock flash dumps, once we have them |

Not in git (see `.gitignore`): Ghidra, jadx, the vendor APK and its decompiled sources.

## PC test tool

```powershell
python -m venv .venv
.venv\Scripts\pip install -r tools\requirements.txt
cd tools
..\.venv\Scripts\python -m k18tool            # scans for the watch
..\.venv\Scripts\python -m k18tool A5:48:E3:96:D5:3F
```

Disconnect any phone from the watch first: it accepts only one connection.

## Android app

Needs JDK 17+ and the Android SDK (platform 36). From `android/`:

```powershell
.\gradlew :protocol:test        # protocol unit tests, no Android SDK needed
.\gradlew :app:assembleDebug    # builds app/build/outputs/apk/debug/app-debug.apk
```

## Credits
- App icon: [Casio icons created by juicy_fish - Flaticon](https://www.flaticon.com/free-icons/casio). The drawing is used, recoloured on the app's own background, under the [Flaticon licence](https://www.flaticon.com/legal), which requires this credit. It is not covered by anything else in this repository.
