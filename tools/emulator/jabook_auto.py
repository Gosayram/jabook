#!/usr/bin/env python3
"""Start a test emulator configured as a real phone (android-auto = the signed-in jabook-auto AVD).

    python3 tools/emulator/jabook_auto.py [PROFILE] [--wipe]     (default: galaxy-s23-fe)
    python3 tools/emulator/jabook_auto.py --list
    make auto-emu DEVICE=xiaomi-13t-pro

A profile (tools/emulator/profiles/<name>.ini) holds `key=value` lines:
  avd.*   — launcher settings: avd.name, avd.image (sdkmanager package), avd.cutout
            (display cutout overlay: hole|corner|none), avd.title
  others  — written verbatim into the AVD's config.ini (hw.lcd.width, hw.ramSize, ...)

One AVD per Android version (avd.name), so screen/RAM changes between phones on the same
Android keep the Google login; switching an existing AVD to another system image wipes it.
Always serial emulator-5556 so it never collides with another running emulator.
"""

import argparse
import os
import pathlib
import subprocess
import sys
import time

SDK = pathlib.Path(os.environ.get("ANDROID_HOME", pathlib.Path.home() / "Library/Android/sdk"))
AVD_HOME = pathlib.Path(os.environ.get("ANDROID_AVD_HOME", pathlib.Path.home() / ".android/avd"))
PROFILES = pathlib.Path(__file__).resolve().parent / "profiles"
DEFAULT_PROFILE = "galaxy-s23-fe"
PORT = 5556
SERIAL = f"emulator-{PORT}"
LOG = pathlib.Path("/tmp/jabook-auto-emulator.log")
CUTOUT_OVERLAYS = {
    "hole": "com.android.internal.display.cutout.emulation.hole",
    "corner": "com.android.internal.display.cutout.emulation.corner",
}


def adb(*args, check=False):
    return subprocess.run(["adb", "-s", SERIAL, *args], capture_output=True, text=True, check=check).stdout.strip()


def load_profile(name):
    path = PROFILES / f"{name}.ini"
    if not path.is_file():
        sys.exit(f"Unknown profile '{name}'. Available: {', '.join(list_profiles())}")
    meta, hw = {}, {}
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        key, _, value = line.partition("=")
        (meta if key.startswith("avd.") else hw)[key.strip()] = value.strip()
    for required in ("avd.name", "avd.image"):
        if required not in meta:
            sys.exit(f"{path}: missing {required}")
    return meta, hw


def list_profiles():
    return sorted(p.stem for p in PROFILES.glob("*.ini"))


def image_dir(package):
    # "system-images;android-36;google_apis_playstore;arm64-v8a" -> system-images/android-36/.../arm64-v8a/
    return "/".join(package.split(";")) + "/"


def ensure_image(package):
    if not (SDK / image_dir(package)).is_dir():
        print(f"Installing {package} ...")
        subprocess.run([SDK / "cmdline-tools/latest/bin/sdkmanager", package], stdin=subprocess.DEVNULL, check=True)


def ensure_avd(name, package):
    """Creates the AVD if missing; returns True if its data must be wiped (new image)."""
    config = AVD_HOME / f"{name}.avd/config.ini"
    if not config.is_file():
        print(f"Creating AVD {name} ({package}) ...")
        subprocess.run(
            [SDK / "cmdline-tools/latest/bin/avdmanager", "create", "avd", "-n", name, "-k", package, "-d", "pixel_7"],
            input="no\n", text=True, check=True, capture_output=True,
        )
        return False
    current = next((l.split("=", 1)[1] for l in config.read_text().splitlines() if l.startswith("image.sysdir.1=")), "")
    if current.strip() != image_dir(package):
        print(f"AVD {name} moves from {current.strip()} to {image_dir(package)}: user data is wiped (sign in again).")
        set_config(config, {"image.sysdir.1": image_dir(package)})
        return True
    return False


def set_config(config, values):
    lines = config.read_text().splitlines()
    seen = set()
    for i, line in enumerate(lines):
        key = line.split("=", 1)[0].strip()
        if key in values:
            lines[i] = f"{key}={values[key]}"
            seen.add(key)
    lines += [f"{k}={v}" for k, v in values.items() if k not in seen]
    config.write_text("\n".join(lines) + "\n")


def stop_running():
    if SERIAL in subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout:
        print(f"Stopping {SERIAL} ...")
        adb("emu", "kill")
        while SERIAL in subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout:
            time.sleep(1)


def boot(name, wipe):
    cmd = [str(SDK / "emulator/emulator"), "-avd", name, "-port", str(PORT), "-no-boot-anim"]
    if wipe:
        cmd.append("-wipe-data")
    with LOG.open("w") as log:
        subprocess.Popen(cmd, stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
    print(f"Booting {name} on {SERIAL} (log: {LOG}) ...")
    subprocess.run(["adb", "-s", SERIAL, "wait-for-device"], check=True)
    while adb("shell", "getprop", "sys.boot_completed") != "1":
        time.sleep(2)


def after_boot(meta):
    # Type with the Mac keyboard: no on-screen keyboard while a hardware one is attached.
    adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
    overlay = CUTOUT_OVERLAYS.get(meta.get("avd.cutout", "none"))
    if overlay:
        adb("shell", "cmd", "overlay", "enable-exclusive", "--category", overlay)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("profile", nargs="?", default=DEFAULT_PROFILE)
    parser.add_argument("--wipe", action="store_true", help="factory-reset the AVD data")
    parser.add_argument("--list", action="store_true")
    args = parser.parse_args()

    if args.list:
        for name in list_profiles():
            meta, hw = load_profile(name)
            size = f"{hw.get('hw.lcd.width')}x{hw.get('hw.lcd.height')} @{hw.get('hw.lcd.density')}dpi"
            print(f"{name:20} {meta.get('avd.title', '')}  [{size}, AVD {meta['avd.name']}]")
        return

    meta, hw = load_profile(args.profile)
    ensure_image(meta["avd.image"])
    stop_running()
    wipe = ensure_avd(meta["avd.name"], meta["avd.image"]) or args.wipe
    set_config(AVD_HOME / f"{meta['avd.name']}.avd/config.ini", hw)
    boot(meta["avd.name"], wipe)
    after_boot(meta)
    print(f"✅ {meta.get('avd.title', args.profile)} ready on {SERIAL}")


if __name__ == "__main__":
    main()
