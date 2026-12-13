# Test emulators as real phones

`jabook_auto.py` starts a test emulator (always `emulator-5556`, so it never collides with another
running emulator) configured from a phone profile in `profiles/`.

```bash
make auto-emu                               # default: Galaxy S23 FE, Android 16
make auto-emu DEVICE=minimal                # lightest: Android 11 (minSdk), 2 GB, 720x1600
make auto-emu DEVICE=android-auto           # signed-in Android 15 phone for Android Auto / DHU
make auto-emu DEVICE=xiaomi-13t-pro
make auto-emu DEVICE=galaxy-a57             # Android 16, mid-range Samsung
make auto-emu DEVICE=galaxy-s25-ultra       # Android 17
make auto-emu DEVICE=pixel-9-pro-xl         # Android 17, stock Pixel
make auto-emu DEVICE=galaxy-s20-fe          # Android 13
make auto-emu DEVICE=galaxy-s23-fe WIPE=1   # factory reset
make auto-emu-list
EMU_SERIAL=emulator-5556 make emu-update    # install the dev build onto it
```

| Profile | Phone | OS | Screen (px @ dpi) | AVD |
|---|---|---|---|---|
| `minimal` | budget phone, lightest on the Mac (2 GB, 2 cores, 60 Hz, no cameras) | Android 11 (API 30, minSdk) | 720×1600 @ 320 | `jabook-a11` |
| `android-auto` | Pixel 7 class, signed in to Google, real Android Auto | Android 15 (API 35) | 1080×2400 @ 420 | `jabook-auto` |
| `galaxy-s23-fe` (default) | SM-S711B/DS, Exynos 2200, 8/128 GB | One UI 8 / Android 16 (API 36) | 1080×2340 @ 450, 120 Hz | `jabook-a16` |
| `galaxy-a57` | SM-A576B/DS, Exynos 1680, 8/12 GB | One UI 8.5 / Android 16 (API 36) | 1080×2340 @ 450, 120 Hz | `jabook-a16` |
| `xiaomi-13t-pro` | 23078PND5G, Dimensity 9200+ | HyperOS 3 / Android 16 (API 36) | 1220×2712 @ 440, 144 Hz panel | `jabook-a16` |
| `galaxy-s25-ultra` | SM-S938B/DS, Snapdragon 8 Elite | One UI 9 / Android 17 (API 37) | 1080×2340 @ 450 (FHD+ default of a 1440×3120 panel) | `jabook-a17` |
| `pixel-9-pro-xl` | GR83Y/GZC4K, Tensor G4, 16 GB | Android 17 (API 37) | 1008×2244 @ 390 (High resolution default of a 1344×2992 panel), 120 Hz | `jabook-a17` |
| `galaxy-s20-fe` | SM-G780G/DSM, Snapdragon 865, 6/128 GB | One UI 5.1 / Android 13 (API 33) | 1080×2400 @ 450, 120 Hz | `jabook-a13` |

- **Android Auto runs only on `jabook-auto`** (Android 15, signed in): cars rarely meet the newest
  Android. The Android 13/16/17 AVDs are plain app testing without a Google account.
- **One AVD per Android version.** Phones on the same Android share an AVD; switching between them
  keeps installed apps, only screen/RAM/sensors change. Moving an AVD to another image wipes it.
- **Typing from the Mac.** Hardware keyboard is on and the on-screen one is hidden after boot.
  Russian: add Русский in Gboard (Settings → System → Keyboard → Gboard → Languages); the physical
  keyboard layout then follows it. Keep macOS on ABC and switch inside Android with **Ctrl+Space**.
- **Not emulated:** NFC, fingerprint hardware (use Extended controls → Fingerprint), One UI /
  HyperOS skins (stock Android UI), 144 Hz (emulator caps at 120).
- **RAM is capped** (3 GB, `minimal` 2 GB) to spare the Mac; the real value is in each profile header.
- **Host GPU** (`hw.gpu.mode=host`): the Mac's GPU draws the screen; software rendering kept a CPU core busy.
  Cameras are off (the app never uses them).
- **Densities are estimates** (One UI FHD+ = 384 dp wide → 450 dpi; HyperOS 1.5K = 440 dpi).
  On a real phone check with `adb shell wm size; adb shell wm density` and update the profile.

A profile is `key=value`: `avd.*` keys drive the launcher (`avd.name`, `avd.image`, `avd.cutout`,
`avd.title`); every other key goes verbatim into the AVD `config.ini`.
